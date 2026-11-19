package dev.dedycker.reviewtour

import com.intellij.openapi.Disposable
import com.intellij.openapi.application.EDT
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.service
import com.intellij.openapi.diagnostic.thisLogger
import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.LocalFileSystem
import dev.dedycker.reviewtour.claude.SkillInstaller
import dev.dedycker.reviewtour.core.ReviewSession
import dev.dedycker.reviewtour.core.TourJson
import dev.dedycker.reviewtour.git.GitDiffService
import dev.dedycker.reviewtour.git.GitRunner
import dev.dedycker.reviewtour.git.ScopeResolver
import dev.dedycker.reviewtour.settings.ReviewTourSettings
import dev.dedycker.reviewtour.storage.LoadResult
import dev.dedycker.reviewtour.storage.LoadedTour
import dev.dedycker.reviewtour.storage.TourLoader
import dev.dedycker.reviewtour.storage.TourRepository
import dev.dedycker.reviewtour.storage.TourSummary
import git4idea.commands.GitCommand
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.nio.file.Path

/**
 * The project's review: which screen the tool window shows, the open [ReviewSession], loading and saving.
 * Wraps the pure core session (technical analysis §5 "ReviewSession": project service, publishes on
 * [ReviewTourListener.TOPIC]). Session access happens on the EDT; git and file work on [Dispatchers.IO].
 */
@Service(Service.Level.PROJECT)
class ReviewTourService(val project: Project, private val cs: CoroutineScope) : Disposable {

    sealed interface View {
        data object Start : View
        data class Loading(val file: Path) : View
        data class Failed(val failure: LoadResult.Failed) : View
        data class Review(val loaded: LoadedTour, val session: ReviewSession) : View
    }

    @Volatile
    var view: View = View.Start
        private set

    val session: ReviewSession? get() = (view as? View.Review)?.session
    val loaded: LoadedTour? get() = (view as? View.Review)?.loaded

    val projectRoot: Path = Path.of(requireNotNull(project.basePath) { "project without base path" })
    val repository = TourRepository(projectRoot.resolve(SkillInstaller.TOURS_DIR))

    /** Root of the git repository containing the project, or `null` (computed on first use, off the EDT). */
    val gitRoot: Path? by lazy {
        val out = GitRunner(project, projectRoot).run(GitCommand.REV_PARSE, listOf("--show-toplevel"))
        out.stdout.firstOrNull()?.trim()?.takeIf { out.success && it.isNotEmpty() }?.let { Path.of(it).toAbsolutePath().normalize() }
    }

    fun git(): GitRunner? = gitRoot?.let { GitRunner(project, it) }

    private var saveJob: Job? = null

    /** Tool-window state that must survive re-rendering (EDT only). */
    class UiState {
        /** Step id whose remark editor is open. */
        var remarkEditorFor: String? = null
        var remarkDraft: String = ""
        var questionFor: String? = null
        var questionDraft: String = ""
    }

    val ui = UiState()

    fun openRemarkEditor(stepId: String) {
        if (ui.remarkEditorFor != stepId) ui.remarkDraft = ""
        ui.remarkEditorFor = stepId
        publish()
    }

    fun openQuestionEditor(stepId: String) {
        if (ui.questionFor != stepId) ui.questionDraft = ""
        ui.questionFor = stepId
        publish()
    }

    // ---- opening and closing ---------------------------------------------------------------------

    fun openTour(file: Path) {
        val current = loaded
        if (current != null && current.file == file) {
            publish()
            return
        }
        cs.launch(Dispatchers.EDT) { openAndAwait(file) }
    }

    /** Opens [file] and returns how it went; the view shows the review or the error. Call on the EDT. */
    suspend fun openAndAwait(file: Path): LoadResult {
        saveNow()
        setView(View.Loading(file))
        val result = withContext(Dispatchers.IO) { load(file) }
        when (result) {
            is LoadResult.Failed -> setView(View.Failed(result))
            is LoadResult.Loaded -> {
                val session = ReviewSession(result.value.tour, result.value.state, result.value.coverage, result.value.missingFiles)
                session.addListener { onSessionChanged() }
                setView(View.Review(result.value, session))
                scheduleSave()
            }
        }
        return result
    }

    /** Writes the open review's state now (e.g. before Claude edits files). */
    fun flush() = saveNow()

    /** Re-reads the open tour (e.g. after the tour or the code changed outside the review). */
    fun reload() {
        val file = loaded?.file ?: (view as? View.Failed)?.failure?.file ?: return
        saveNow()
        view = View.Start
        openTour(file)
    }

    fun closeReview() {
        saveNow()
        setView(View.Start)
    }

    private fun load(file: Path): LoadResult {
        val git = git() ?: return LoadResult.Failed(file, LoadResult.Reason.GIT_ERROR, ReviewTourBundle.message("error.noGit"))
        val resolver = ScopeResolver(git)
        val loader = TourLoader(repository, resolver, GitDiffService(git, resolver), ReviewTourSettings.getInstance().ignore, git.root)
        return try {
            loader.load(file)
        } catch (e: Exception) {
            thisLogger().warn("Cannot open tour $file", e)
            LoadResult.Failed(file, LoadResult.Reason.GIT_ERROR, e.message ?: e.javaClass.simpleName)
        }
    }

    // ---- state changes -----------------------------------------------------------------------------

    private fun onSessionChanged() {
        scheduleSave()
        publish()
    }

    /** Writes the review state 1 s after the last change (technical analysis §8). */
    private fun scheduleSave() {
        val loaded = loaded ?: return
        val state = session?.state ?: return
        saveJob?.cancel()
        saveJob = cs.launch(Dispatchers.IO) {
            delay(1_000)
            writeState(loaded.file, state)
        }
    }

    private fun saveNow() {
        val loaded = loaded ?: return
        val state = session?.state ?: return
        saveJob?.cancel()
        writeState(loaded.file, state)
    }

    private fun writeState(file: Path, state: dev.dedycker.reviewtour.core.ReviewState) {
        runCatching { repository.writeState(file, state) }.onFailure { thisLogger().warn("Cannot save review state", it) }
    }

    private fun setView(newView: View) {
        view = newView
        publish()
    }

    fun publish() {
        if (project.isDisposed) return
        project.messageBus.syncPublisher(ReviewTourListener.TOPIC).stateChanged()
    }

    // ---- recent tours ------------------------------------------------------------------------------

    /** Recent tours (blocking file I/O; call off the EDT). */
    fun recentTours(): List<TourSummary> = repository.recentTours()

    /** Makes new or changed files under the project visible to the IDE (e.g. after Claude wrote them). */
    fun refreshFiles(vararg paths: Path) {
        LocalFileSystem.getInstance().refreshNioFiles(paths.toList(), true, false, null)
    }

    /** Short "uncommitted changes · 9 steps" style description. */
    fun describe(summary: TourSummary): String = ReviewTourBundle.message(
        "tour.description", ScopeLabels.label(summary.tour.scope), summary.totalSteps,
        if (summary.done) ReviewTourBundle.message("tour.done") else ReviewTourBundle.message("tour.progress", summary.reviewedSteps, summary.totalSteps),
    )

    override fun dispose() {
        saveNow()
    }

    companion object {
        fun getInstance(project: Project): ReviewTourService = project.service()

        /** For tests and debugging: the open session's state as JSON. */
        internal fun stateJson(service: ReviewTourService): String? = service.session?.state?.let(TourJson::encodeState)
    }
}
