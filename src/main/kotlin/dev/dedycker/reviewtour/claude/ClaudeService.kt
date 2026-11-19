package dev.dedycker.reviewtour.claude

import com.intellij.notification.NotificationGroupManager
import com.intellij.notification.NotificationType
import com.intellij.openapi.application.EDT
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.service
import com.intellij.openapi.diagnostic.thisLogger
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.Messages
import com.intellij.platform.ide.progress.withBackgroundProgress
import dev.dedycker.reviewtour.ReviewTourBundle.message
import dev.dedycker.reviewtour.ReviewTourService
import dev.dedycker.reviewtour.ScopeLabels
import dev.dedycker.reviewtour.core.IgnorePatterns
import dev.dedycker.reviewtour.core.Question
import dev.dedycker.reviewtour.core.ReviewItem
import dev.dedycker.reviewtour.core.ReviewSession
import dev.dedycker.reviewtour.core.TextLines
import dev.dedycker.reviewtour.git.GitDiffService
import dev.dedycker.reviewtour.git.GitExcludeService
import dev.dedycker.reviewtour.git.GitRunner
import dev.dedycker.reviewtour.git.ScopeRequest
import dev.dedycker.reviewtour.git.ScopeResolutionException
import dev.dedycker.reviewtour.git.ScopeResolver
import dev.dedycker.reviewtour.git.SnapshotService
import dev.dedycker.reviewtour.settings.ReviewTourSettings
import dev.dedycker.reviewtour.storage.LoadResult
import dev.dedycker.reviewtour.storage.TourFileWatcher
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.nio.file.Files
import java.nio.file.Path
import java.time.Instant
import java.time.temporal.ChronoUnit
import kotlin.io.path.getLastModifiedTime

/**
 * The three headless Claude runs (technical analysis §4.2, §9): generate a tour, ask a question about a
 * step, send remarks and review the fixes. One run at a time; its progress and errors are shown in the
 * tool window. Reacts only to files Claude writes; never parses free text to find code.
 */
@Service(Service.Level.PROJECT)
class ClaudeService(private val project: Project, private val cs: CoroutineScope) {

    enum class Kind { GENERATE, ASK, REMARKS }

    data class Running(val kind: Kind, val progress: String, val job: Job)

    /** A failed run with what the user can do about it. */
    data class RunError(val message: String, val sessionId: String?, val retry: (() -> Unit)?)

    /** The Start screen's scope form, kept across re-renders. */
    class GenerateForm {
        var choice: ScopeChoice = ScopeChoice.UNCOMMITTED
        var commit: String = "HEAD"
        var rangeFirst: String = ""
        var rangeLast: String = "HEAD"
        var baseBranch: String = "main"
        var includeUncommitted: Boolean = false
    }

    enum class ScopeChoice { UNCOMMITTED, STAGED, COMMIT, RANGE, BRANCH }

    @Volatile var running: Running? = null
        private set

    @Volatile var lastError: RunError? = null
        private set

    /** The last finished operation: how long it took and what it cost (shown until dismissed or the next run). */
    data class Finished(val kind: Kind, val stats: RunStats, val succeeded: Boolean)

    @Volatile var lastFinished: Finished? = null
        private set

    fun dismissFinished() {
        lastFinished = null
        service.publish()
    }

    val form = GenerateForm()

    private val service get() = ReviewTourService.getInstance(project)
    private val settings get() = ReviewTourSettings.getInstance()

    /** The claude executable, or `null` when it can't be found (blocking file checks). */
    fun claudePath(): Path? = ClaudeLocator().locate(settings.state.claudePath)

    /** Whether runs can start: claude found and at least [ClaudeVersion.MINIMUM]. */
    sealed interface ClaudeStatus {
        data class Ready(val path: Path) : ClaudeStatus
        data object NotFound : ClaudeStatus
        data class TooOld(val found: ClaudeVersion) : ClaudeStatus

        /** Why runs are disabled, or `null` when they aren't. */
        val problem: String?
            get() = when (this) {
                is Ready -> null
                NotFound -> message("claude.error.notFound")
                is TooOld -> message("claude.error.tooOld", found.toString(), ClaudeVersion.MINIMUM.toString())
            }
    }

    @Volatile private var checkedVersion: Pair<Path, ClaudeVersion?>? = null

    /**
     * Finds claude and checks `claude --version` once per executable (blocking). An unreadable version
     * doesn't block runs; only a version known to be too old does.
     */
    fun claudeStatus(): ClaudeStatus {
        val path = claudePath() ?: return ClaudeStatus.NotFound
        val version = checkedVersion?.takeIf { it.first == path }?.second
            ?: ClaudeCliRunner.version(path).also { checkedVersion = path to it }
        return if (version != null && version < ClaudeVersion.MINIMUM) ClaudeStatus.TooOld(version) else ClaudeStatus.Ready(path)
    }

    fun dismissError() {
        lastError = null
        service.publish()
    }

    fun cancel() {
        running?.job?.cancel()
    }

    // ---- generate ----------------------------------------------------------------------------------

    fun generate(request: ScopeRequest) {
        launchRun(Kind.GENERATE, message("claude.progress.generate"), retry = { generate(request) }) { runner, git ->
            val (argument, hunks) = withContext(Dispatchers.IO) {
                val resolver = ScopeResolver(git)
                resolveArgument(resolver, request) to checkHasChanges(resolver, git, request)
            }
            val limit = settings.state.warnAboveHunks
            if (limit in 1 until hunks && !confirmLargeChange(hunks)) throw Abort()
            withContext(Dispatchers.IO) { installSkill(git) }
            val started = Instant.now()
            val result = runner.run(ClaudeCliRunner.GENERATE_ARGS, Prompts.reviewTourCommand(argument), ::onEvent)
            if (result.failed) throw RunFailure(result)
            openGeneratedTour(runner, result, started)
        }
    }

    /** *Regenerate tour* for an invalid tour: send the errors back to the generating session, else start over. */
    fun regenerate(failure: LoadResult.Failed) {
        val tour = (runCatching { service.repository.readTour(failure.file) }.getOrNull() as? dev.dedycker.reviewtour.core.DecodeResult.Ok)?.value
        val sessionId = tour?.generator?.sessionId
        if (sessionId == null) {
            generate(ScopeRequest.Uncommitted)
            return
        }
        launchRun(Kind.GENERATE, message("claude.progress.generate"), retry = { regenerate(failure) }) { runner, _ ->
            val started = Instant.now()
            val result = runner.run(
                ClaudeCliRunner.continueArgs(sessionId, ClaudeCliRunner.TOUR_TOOLS),
                Prompts.fixTourPrompt(relative(failure.file), failure.details.ifEmpty { listOf(failure.message) }),
                ::onEvent,
            )
            if (result.failed) throw RunFailure(result)
            openGeneratedTour(runner, result, started, retryInvalid = false)
        }
    }

    private suspend fun openGeneratedTour(runner: ClaudeCliRunner, result: ClaudeRunResult, started: Instant, retryInvalid: Boolean = true) {
        val file = withContext(Dispatchers.IO) { findTour(result.result?.result, started) }
            ?: throw RunFailure(result, noTourMessage(result))
        service.refreshFiles(file)
        val opened = withContext(Dispatchers.EDT) { service.openAndAwait(file) }
        if (retryInvalid && opened is LoadResult.Failed && opened.reason == LoadResult.Reason.INVALID && result.sessionId != null) {
            // Technical analysis §11: send the validation errors back to Claude once, automatically.
            setProgress(message("claude.progress.fixingTour"))
            val again = runner.run(
                ClaudeCliRunner.continueArgs(result.sessionId, ClaudeCliRunner.TOUR_TOOLS),
                Prompts.fixTourPrompt(relative(opened.file), opened.details.ifEmpty { listOf(opened.message) }),
                ::onEvent,
            )
            if (again.failed) throw RunFailure(again)
            openGeneratedTour(runner, again, started, retryInvalid = false)
        }
    }

    // ---- ask ---------------------------------------------------------------------------------------

    fun ask(stepId: String, question: String) {
        val session = service.session ?: return
        val loaded = service.loaded ?: return
        val step = session.tour.step(stepId) ?: return
        val index = session.addQuestion(stepId, Question(question.trim()))
        launchRun(Kind.ASK, message("claude.progress.ask"), retry = null) { runner, git ->
            val range = session.currentRange(step)
            val diff = withContext(Dispatchers.IO) {
                val diffs = GitDiffService(git)
                val hunks = session.hunksOf(step)
                if (hunks.isEmpty()) null
                else Prompts.diffText(
                    step.file, hunks,
                    diffs.content(loaded.revisions.before, hunks.first().oldFile)?.let(TextLines::split).orEmpty(),
                    diffs.content(loaded.revisions.after, step.file)?.let(TextLines::split).orEmpty(),
                )
            }
            val prompt = Prompts.askPrompt(step, range, diff, question)
            val generation = session.state.generationSessionId
            var result = runner.run(ClaudeCliRunner.askArgs(generation), prompt, ::onEvent)
            if (result.failed && !result.cancelled && generation != null) {
                // Session missing or expired: fall back to a new session with the step context.
                result = runner.run(ClaudeCliRunner.askArgs(null), prompt, ::onEvent)
            }
            val answer = if (result.failed) "⚠ " + result.errorMessage() else result.result?.result.orEmpty().trim()
            withContext(Dispatchers.EDT) {
                if (service.session === session) session.answerQuestion(stepId, index, answer, result.sessionId)
            }
        }
    }

    // ---- send remarks ------------------------------------------------------------------------------

    /** [ownEditsDiff]: the reviewer's own edits during the review as a unified diff (sent along, FR-17). */
    fun sendRemarks(ownEditsDiff: String?) {
        val session = service.session ?: return
        val tour = session.tour
        val remarks = session.unsentRemarks()
        if (remarks.isEmpty()) return
        val numbers = session.items.filterIsInstance<ReviewItem.StepItem>().associate { it.step.id to it.number }
        val contexts = remarks.map { (step, remark) -> Prompts.RemarkContext(numbers.getValue(step.id), step, session.currentRange(step), remark) }

        launchRun(Kind.REMARKS, message("claude.progress.remarks"), retry = { sendRemarks(ownEditsDiff) }) { runner, git ->
            withContext(Dispatchers.EDT) { service.flush() }
            setProgress(message("claude.progress.snapshot"))
            val snapshot = withContext(Dispatchers.IO) { SnapshotService(git).createSnapshot("Review Tour snapshot before fixes for ${tour.id}") }

            setProgress(message("claude.progress.remarks"))
            val fix = runner.run(
                ClaudeCliRunner.remarksArgs(session.state.generationSessionId, settings.buildCommandList),
                Prompts.remarksPrompt(contexts, ownEditsDiff),
                ::onEvent,
            )
            if (fix.failed) throw RunFailure(fix)
            val sentAt = Instant.now().truncatedTo(ChronoUnit.SECONDS).toString()
            withContext(Dispatchers.EDT) { if (service.session === session) session.markRemarksSent(sentAt, null) }
            fix.result?.result?.takeIf { it.isNotBlank() }?.let(::notifyReply)

            setProgress(message("claude.progress.fixTour"))
            val started = Instant.now()
            val fixSession = fix.sessionId ?: throw RunFailure(fix, message("claude.error.noSession"))
            val tourRun = runner.run(
                ClaudeCliRunner.continueArgs(fixSession, ClaudeCliRunner.TOUR_TOOLS),
                Prompts.reviewTourCommand(Prompts.ScopeArgument.Snapshot(snapshot, tour.id)),
                ::onEvent,
            )
            if (tourRun.failed) throw RunFailure(tourRun)
            val file = withContext(Dispatchers.IO) { findTour(tourRun.result?.result, started) }
                ?: throw RunFailure(tourRun, noTourMessage(tourRun))
            val fixTourId = file.fileName.toString().removeSuffix(".json")
            withContext(Dispatchers.EDT) { if (service.session === session) session.markRemarksSent(sentAt, fixTourId) }
            service.refreshFiles(file)
            withContext(Dispatchers.EDT) { service.openAndAwait(file) }
        }
    }

    private fun notifyReply(reply: String) {
        NotificationGroupManager.getInstance().getNotificationGroup(TourFileWatcher.NOTIFICATION_GROUP)
            .createNotification(message("claude.reply.title"), reply.replace("\n", "<br>"), NotificationType.INFORMATION)
            .notify(project)
    }

    // ---- running -----------------------------------------------------------------------------------

    private class Abort : Exception()

    private class RunFailure(val result: ClaudeRunResult?, override val message: String = result?.errorMessage() ?: "") : Exception(message)

    private fun launchRun(kind: Kind, title: String, retry: (() -> Unit)?, block: suspend (ClaudeCliRunner, GitRunner) -> Unit) {
        if (running != null) return
        lastError = null
        lastFinished = null
        val collector = RunStats.Collector()
        val startedAt = System.currentTimeMillis()
        var succeeded = false
        val job = cs.launch(Dispatchers.EDT, start = kotlinx.coroutines.CoroutineStart.LAZY) {
            var sessionId: String? = null
            try {
                val (status, git) = withContext(Dispatchers.IO) { claudeStatus() to service.git() }
                status.problem?.let { throw RunFailure(null, it) }
                val claude = (status as ClaudeStatus.Ready).path
                if (git == null) throw RunFailure(null, message("error.noGit"))
                TourFileWatcher.suppress(project, true)
                val runner = ClaudeCliRunner(claude, service.projectRoot, extraArgs = extraArgs()) { collector.add(it.result) }
                withBackgroundProgress(project, title) {
                    block(runner, git)
                }
                succeeded = true
            } catch (e: Abort) {
                // The user declined (e.g. the large-change warning); nothing to report.
            } catch (e: CancellationException) {
                throw e
            } catch (e: RunFailure) {
                sessionId = e.result?.sessionId
                lastError = RunError(e.message, sessionId, retry)
            } catch (e: ScopeResolutionException) {
                lastError = RunError(e.message ?: "", null, null)
            } catch (e: Exception) {
                thisLogger().warn("Claude run failed", e)
                lastError = RunError(e.message ?: e.javaClass.simpleName, null, retry)
            } finally {
                TourFileWatcher.suppress(project, false)
                if (collector.runs > 0) lastFinished = Finished(kind, collector.stats(System.currentTimeMillis() - startedAt), succeeded)
                running = null
                service.publish()
            }
        }
        running = Running(kind, title, job)
        service.publish()
        job.start()
    }

    /** Arguments for every run from the settings: `--bare`, `--model`. */
    private fun extraArgs(): List<String> = buildList {
        if (settings.state.useBare) add("--bare")
        settings.state.model?.trim()?.takeIf { it.isNotEmpty() }?.let { add("--model"); add(it) }
    }

    private suspend fun setProgress(text: String) {
        val current = running ?: return
        running = current.copy(progress = text)
        withContext(Dispatchers.EDT) { service.publish() }
    }

    private fun onEvent(event: ClaudeEvent) {
        if (event is ClaudeEvent.Progress) {
            val current = running ?: return
            running = current.copy(progress = message("claude.progress.event", event.text))
            cs.launch(Dispatchers.EDT) { service.publish() }
        }
    }

    // ---- helpers -----------------------------------------------------------------------------------

    private fun resolveArgument(resolver: ScopeResolver, request: ScopeRequest): Prompts.ScopeArgument {
        fun sha(rev: String) = resolver.resolveCommit(rev.trim()) ?: throw ScopeResolutionException(message("claude.error.badRevision", rev))
        return when (request) {
            ScopeRequest.Uncommitted -> Prompts.ScopeArgument.Uncommitted
            ScopeRequest.Staged -> Prompts.ScopeArgument.Staged
            is ScopeRequest.Commit -> Prompts.ScopeArgument.Commit(sha(request.rev))
            is ScopeRequest.Range -> {
                resolver.resolve(request) // validates order
                Prompts.ScopeArgument.Range(sha(request.first), sha(request.last))
            }
            is ScopeRequest.Branch -> {
                sha(request.baseBranch)
                Prompts.ScopeArgument.Branch(request.baseBranch.trim(), request.includeUncommitted)
            }
            is ScopeRequest.Snapshot -> Prompts.ScopeArgument.Snapshot(sha(request.snapshotSha), request.parentTourId)
        }
    }

    /**
     * Refuses scopes with nothing to review before a (paid) Claude run: a base branch that already contains
     * HEAD, or a scope whose diff is empty once plugin files are left out.
     */
    private fun checkHasChanges(resolver: ScopeResolver, git: GitRunner, request: ScopeRequest): Int {
        val scope = resolver.resolve(request)
        if (request is ScopeRequest.Branch && !request.includeUncommitted && scope.base == scope.head) {
            throw ScopeResolutionException(message("claude.error.baseIsHead", request.baseBranch.trim()))
        }
        val pluginFiles = IgnorePatterns.NONE + IgnorePatterns.PLUGIN_FILES
        val diff = GitDiffService(git, resolver).diff(scope)
        val changed = diff.files.filterNot { pluginFiles.matches(it.path) }
        if (changed.isEmpty()) throw ScopeResolutionException(message("claude.error.noChanges", ScopeLabels.label(scope)))
        return diff.hunks.count { !pluginFiles.matches(it.file) }
    }

    /** Technical analysis §12: large branches make slow, expensive runs; ask first. */
    private suspend fun confirmLargeChange(hunks: Int): Boolean = withContext(Dispatchers.EDT) {
        Messages.showOkCancelDialog(
            project,
            message("claude.largeChange.message", hunks),
            message("claude.largeChange.title"),
            message("claude.largeChange.ok"),
            Messages.getCancelButton(),
            Messages.getWarningIcon(),
        ) == Messages.OK
    }

    /** "No tour was written" with Claude's own explanation (e.g. why there was nothing to review). */
    private fun noTourMessage(result: ClaudeRunResult): String {
        val reply = result.result?.result?.trim().orEmpty()
        return if (reply.isEmpty()) message("claude.error.noTour") else message("claude.error.noTourReply", reply)
    }

    private fun installSkill(git: GitRunner) {
        val options = settings.state
        val result = SkillInstaller(service.projectRoot, git.root, GitExcludeService.forRepository(git))
            .install(options.skillLocation, options.shareTours)
        service.refreshFiles(result.skillFile, result.schemaFile)
    }

    /** The tour Claude wrote: the path in its reply, else the newest tour file written since [started]. */
    private fun findTour(reply: String?, started: Instant): Path? {
        Prompts.tourPathFromReply(reply)?.let { relative ->
            val file = service.projectRoot.resolve(relative).normalize()
            if (Files.isRegularFile(file)) return file
        }
        val dir = service.repository.toursDir
        if (!Files.isDirectory(dir)) return null
        return Files.list(dir).use { files ->
            files.filter { service.repository.isTourFile(it) && it.getLastModifiedTime().toInstant() >= started.minusSeconds(2) }
                .max(compareBy { it.getLastModifiedTime() }).orElse(null)
        }
    }

    private fun relative(file: Path): String =
        runCatching { service.projectRoot.relativize(file).joinToString("/") }.getOrDefault(file.toString())

    companion object {
        fun getInstance(project: Project): ClaudeService = project.service()
    }
}
