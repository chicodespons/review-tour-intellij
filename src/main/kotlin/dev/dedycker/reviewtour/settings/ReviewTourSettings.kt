package dev.dedycker.reviewtour.settings

import com.intellij.openapi.components.BaseState
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.SimplePersistentStateComponent
import com.intellij.openapi.components.State
import com.intellij.openapi.components.Storage
import com.intellij.openapi.components.service
import dev.dedycker.reviewtour.claude.SkillLocation
import dev.dedycker.reviewtour.core.IgnorePatterns

/** IDE-level settings (technical analysis §5, §8: settings live in the IDE, not in tour files). */
@Service(Service.Level.APP)
@State(name = "ReviewTourSettings", storages = [Storage("reviewTour.xml")])
class ReviewTourSettings : SimplePersistentStateComponent<ReviewTourSettings.Options>(Options()) {

    class Options : BaseState() {
        /** Path to the `claude` executable; empty = search PATH and common install locations. */
        var claudePath by string("")
        var skillLocation by enum(SkillLocation.PROJECT)

        /** Share tours through git (off = tours are added to .git/info/exclude). */
        var shareTours by property(false)
        var ignorePatterns by string(IgnorePatterns.DEFAULT_PATTERNS.joinToString("\n"))

        /** Build/test commands Claude may run when fixing remarks. */
        var buildCommands by string(DEFAULT_BUILD_COMMANDS.joinToString("\n"))
        /** Ask before generating a tour for more changed hunks than this (0 = never ask). */
        var warnAboveHunks by property(300)

        /** `--model` for the plugin's runs (alias such as `sonnet` or a full name); empty = Claude Code's default. */
        var model by string("")

        /** Run Claude with `--bare`: no project hooks, MCP servers or CLAUDE.md; needs ANTHROPIC_API_KEY. */
        var useBare by property(false)
        var deleteToursAfterDays by property(30)
        var showGhostLines by property(true)
        var preferSideBySide by property(false)
    }

    val ignore: IgnorePatterns get() = IgnorePatterns(lines(state.ignorePatterns))
    val buildCommandList: List<String> get() = lines(state.buildCommands)

    private fun lines(text: String?): List<String> = text.orEmpty().lines().map { it.trim() }.filter { it.isNotEmpty() }

    companion object {
        val DEFAULT_BUILD_COMMANDS = listOf("./gradlew *", "mvn *", "npm test*")

        fun getInstance(): ReviewTourSettings = service()
    }
}
