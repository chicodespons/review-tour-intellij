package dev.dedycker.reviewtour.ui

import com.intellij.icons.AllIcons
import com.intellij.openapi.Disposable
import com.intellij.openapi.application.EDT
import com.intellij.openapi.options.ShowSettingsUtil
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.ComboBox
import com.intellij.openapi.util.Disposer
import com.intellij.ui.DocumentAdapter
import com.intellij.ui.SimpleListCellRenderer
import com.intellij.ui.components.JBCheckBox
import com.intellij.ui.components.JBLabel
import com.intellij.util.ui.UIUtil
import com.intellij.ui.dsl.builder.AlignX
import com.intellij.ui.dsl.builder.Panel
import com.intellij.ui.layout.ComponentPredicate
import dev.dedycker.reviewtour.ReviewTourBundle.message
import dev.dedycker.reviewtour.ReviewTourService
import dev.dedycker.reviewtour.claude.ClaudeService
import dev.dedycker.reviewtour.claude.ClaudeService.ScopeChoice
import dev.dedycker.reviewtour.git.ScopeRequest
import dev.dedycker.reviewtour.settings.ReviewTourConfigurable
import git4idea.commands.GitCommand
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.swing.JButton
import javax.swing.JComboBox
import javax.swing.JTextField
import javax.swing.event.DocumentEvent

/**
 * Scope selector and *Generate tour with Claude* (functional analysis §4). *One commit*, *Several commits*
 * and *Whole branch* get a picker with recent commits / local branches; the fields stay editable.
 */
class GeneratePanel(private val project: Project, parent: Disposable) {

    private val claude = ClaudeService.getInstance(project)
    private val form = claude.form
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.EDT)

    private val choice = ComboBox(ScopeChoice.entries.toTypedArray()).apply {
        item = form.choice
        renderer = SimpleListCellRenderer.create("") { label(it) }
        addActionListener { form.choice = item }
    }
    private val commit = editableCombo(form.commit) { form.commit = it }
    private val rangeFirst = editableCombo(form.rangeFirst) { form.rangeFirst = it }
    private val rangeLast = editableCombo(form.rangeLast) { form.rangeLast = it }
    private val baseBranch = editableCombo(form.baseBranch) { form.baseBranch = it }
    private val branchHint = JBLabel().apply {
        componentStyle = UIUtil.ComponentStyle.SMALL
        fontColor = UIUtil.FontColor.BRIGHTER
    }
    private var currentBranch: String? = null

    /** Claude Code missing or too old (functional analysis §9: disabled with a hint). */
    private val claudeProblem = JBLabel().apply {
        icon = AllIcons.General.Warning
        isVisible = false
    }
    private val includeUncommitted = JBCheckBox(message("generate.includeUncommitted"), form.includeUncommitted).apply {
        addActionListener { form.includeUncommitted = isSelected }
    }
    private val generateButton = JButton(message("generate.button")).apply {
        isEnabled = false
        addActionListener { generate() }
    }

    init {
        Disposer.register(parent) { scope.cancel() }
        scope.launch {
            val problem = withContext(Dispatchers.IO) { claude.claudeStatus().problem }
            generateButton.isEnabled = problem == null && claude.running == null
            generateButton.toolTipText = problem
            claudeProblem.text = problem.orEmpty()
            claudeProblem.isVisible = problem != null
            val (commits, branches) = withContext(Dispatchers.IO) { recentCommits() to branches() }
            fill(commit, commits)
            fill(rangeFirst, commits)
            fill(rangeLast, commits)
            fill(baseBranch, branches.candidates)
            // Pre-fill the repository's default branch unless the user already picked a usable one.
            if (rev(baseBranch) !in branches.candidates || rev(baseBranch) == branches.current) {
                branches.default?.let { baseBranch.editor.item = it; form.baseBranch = it }
            }
            currentBranch = branches.current
            updateBranchHint()
        }
        baseBranch.addActionListener { updateBranchHint() }
        (baseBranch.editor.editorComponent as? JTextField)?.document?.addDocumentListener(object : DocumentAdapter() {
            override fun textChanged(e: DocumentEvent) = updateBranchHint()
        })
    }

    /** Spells out what *compare with* means, e.g. "Everything committed on feature/x since it branched off main." */
    private fun updateBranchHint() {
        val base = rev(baseBranch)
        branchHint.text = when {
            base.isEmpty() -> ""
            base == currentBranch -> message("generate.branchHint.sameBranch", base)
            else -> message("generate.branchHint", currentBranch ?: "HEAD", base)
        }
    }

    fun build(panel: Panel) = with(panel) {
        row(message("generate.scope")) { cell(choice).align(AlignX.FILL) }
        row(message("generate.commit")) { cell(commit).align(AlignX.FILL) }.visibleIf(choiceIs(ScopeChoice.COMMIT))
        row(message("generate.rangeFirst")) { cell(rangeFirst).align(AlignX.FILL) }.visibleIf(choiceIs(ScopeChoice.RANGE))
        row(message("generate.rangeLast")) { cell(rangeLast).align(AlignX.FILL) }.visibleIf(choiceIs(ScopeChoice.RANGE))
        row(message("generate.baseBranch")) { cell(baseBranch).align(AlignX.FILL) }.visibleIf(choiceIs(ScopeChoice.BRANCH))
        row("") { cell(branchHint) }.visibleIf(choiceIs(ScopeChoice.BRANCH))
        row { cell(includeUncommitted) }.visibleIf(choiceIs(ScopeChoice.BRANCH))
        row { cell(generateButton).align(AlignX.FILL) }
        row { cell(claudeProblem).align(AlignX.FILL) }
        row { comment(message("start.slashHint")) }
        row {
            link(message("generate.settings")) { ShowSettingsUtil.getInstance().showSettingsDialog(project, ReviewTourConfigurable::class.java) }
        }
    }

    private fun generate() {
        val request = when (choice.item!!) {
            ScopeChoice.UNCOMMITTED -> ScopeRequest.Uncommitted
            ScopeChoice.STAGED -> ScopeRequest.Staged
            ScopeChoice.COMMIT -> ScopeRequest.Commit(rev(commit))
            ScopeChoice.RANGE -> ScopeRequest.Range(rev(rangeFirst), rev(rangeLast))
            ScopeChoice.BRANCH -> ScopeRequest.Branch(rev(baseBranch), includeUncommitted.isSelected)
        }
        claude.generate(request)
    }

    /** "abc1234 Fix the order" → "abc1234"; a plain revision or branch name stays as is. */
    private fun rev(combo: JComboBox<String>): String = (combo.editor.item?.toString() ?: "").trim().substringBefore(' ')

    private fun choiceIs(value: ScopeChoice) = object : ComponentPredicate() {
        override fun invoke() = choice.item == value
        override fun addListener(listener: (Boolean) -> Unit) = choice.addActionListener { listener(invoke()) }
    }

    private fun editableCombo(initial: String, onChange: (String) -> Unit) = ComboBox<String>().apply {
        isEditable = true
        editor.item = initial
        addActionListener { onChange(rev(this)) }
    }

    private fun fill(combo: JComboBox<String>, items: List<String>) {
        val current = combo.editor.item
        items.forEach(combo::addItem)
        combo.editor.item = current
    }

    private fun recentCommits(): List<String> = ReviewTourService.getInstance(project).git()
        ?.run(GitCommand.LOG, listOf("--format=%h %s", "-30"))?.takeIf { it.success }?.stdout.orEmpty()

    /** Base-branch candidates: local branches except the current one, plus the default branch. */
    private class Branches(val current: String?, val candidates: List<String>, val default: String?)

    private fun branches(): Branches {
        val git = ReviewTourService.getInstance(project).git() ?: return Branches(null, emptyList(), null)
        fun firstLine(command: GitCommand, vararg args: String) =
            git.run(command, args.toList()).takeIf { it.success }?.stdout?.firstOrNull()?.trim()?.takeIf { it.isNotEmpty() }

        val current = firstLine(GitCommand.REV_PARSE, "--abbrev-ref", "HEAD")?.takeIf { it != "HEAD" }
        val local = git.run(GitCommand.BRANCH, listOf("--format=%(refname:short)")).takeIf { it.success }?.stdout.orEmpty()
            .map { it.trim() }.filter { it.isNotEmpty() && it != current }
        // origin/HEAD → "origin/develop"; else the first of the usual names that exists locally.
        val remoteDefault = firstLine(GitCommand.REV_PARSE, "--abbrev-ref", "origin/HEAD")?.takeIf { it != "origin/HEAD" }
        val default = remoteDefault?.removePrefix("origin/")?.takeIf { it in local } ?: remoteDefault
            ?: listOf("main", "master", "develop").firstOrNull { it in local }
        val candidates = (listOfNotNull(default) + local).distinct()
        return Branches(current, candidates, default)
    }

    private fun label(choice: ScopeChoice?): String = when (choice) {
        ScopeChoice.UNCOMMITTED -> message("generate.choice.uncommitted")
        ScopeChoice.STAGED -> message("generate.choice.staged")
        ScopeChoice.COMMIT -> message("generate.choice.commit")
        ScopeChoice.RANGE -> message("generate.choice.range")
        ScopeChoice.BRANCH -> message("generate.choice.branch")
        null -> ""
    }
}
