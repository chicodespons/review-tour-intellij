package dev.dedycker.reviewtour.claude

import dev.dedycker.reviewtour.git.GitExcludeService
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption

/** Where the `review-tour` skill is installed (technical analysis §4.1). */
enum class SkillLocation {
    /** `<project>/.claude/skills/review-tour/SKILL.md` (default), excluded from git. */
    PROJECT,

    /** `~/.claude/skills/review-tour/SKILL.md`, for all projects. */
    USER,
}

enum class InstallAction {
    CREATED,
    UPDATED,
    UNCHANGED,

    /** The installed file has a newer skill version than the bundled one (older plugin); left alone. */
    KEPT_NEWER,
}

data class SkillInstallResult(
    val skillFile: Path,
    val skillAction: InstallAction,
    val schemaFile: Path,
    val schemaAction: InstallAction,
    /** Entries newly added to `.git/info/exclude`. */
    val excluded: List<String>,
)

/**
 * Installs the bundled `review-tour` skill and the tour JSON schema, and keeps them current:
 * - SKILL.md is written when missing or when the bundled skill version is newer than the installed one;
 *   a file with the same version is left as is, so local tweaks survive.
 * - `.claude/review-tours/schema.json` is owned by the plugin and rewritten whenever it differs.
 * - `.claude/review-tours/` (unless tours are shared) and the project-local skill folder are added to
 *   `.git/info/exclude`.
 *
 * @param projectRoot root of the IntelliJ project (where Claude Code runs)
 * @param gitRoot root of the git repository containing [projectRoot]; `null` when not in git
 * @param exclude exclude file service for [gitRoot]
 */
class SkillInstaller(
    private val projectRoot: Path,
    private val gitRoot: Path?,
    private val exclude: GitExcludeService?,
    private val userHome: Path = Path.of(System.getProperty("user.home")),
    private val bundle: BundledSkillSource = BundledSkill,
) {

    fun install(location: SkillLocation = SkillLocation.PROJECT, shareTours: Boolean = false): SkillInstallResult {
        val skillDir = when (location) {
            SkillLocation.PROJECT -> projectRoot.resolve(PROJECT_SKILL_DIR)
            SkillLocation.USER -> userHome.resolve(".claude/skills/$SKILL_NAME")
        }
        val skillFile = skillDir.resolve("SKILL.md")
        val schemaFile = projectRoot.resolve(TOURS_DIR).resolve(SCHEMA_FILE)

        val skillAction = installSkill(skillFile)
        val schemaAction = writeIfDifferent(schemaFile, bundle.schema())

        val entries = buildList {
            if (!shareTours) add("$TOURS_DIR/")
            if (location == SkillLocation.PROJECT) add("$PROJECT_SKILL_DIR/")
        }
        val excluded = excludeEntries(entries)
        return SkillInstallResult(skillFile, skillAction, schemaFile, schemaAction, excluded)
    }

    private fun installSkill(file: Path): InstallAction {
        val bundled = bundle.skill()
        if (!Files.exists(file)) {
            write(file, bundled)
            return InstallAction.CREATED
        }
        val installedVersion = skillVersion(Files.readString(file)) ?: 0
        val bundledVersion = skillVersion(bundled) ?: 0
        return when {
            bundledVersion > installedVersion -> { write(file, bundled); InstallAction.UPDATED }
            bundledVersion < installedVersion -> InstallAction.KEPT_NEWER
            else -> InstallAction.UNCHANGED
        }
    }

    private fun writeIfDifferent(file: Path, content: String): InstallAction {
        if (!Files.exists(file)) {
            write(file, content)
            return InstallAction.CREATED
        }
        if (Files.readString(file) == content) return InstallAction.UNCHANGED
        write(file, content)
        return InstallAction.UPDATED
    }

    /** Entries are relative to [projectRoot]; the exclude file needs them relative to [gitRoot]. */
    private fun excludeEntries(entries: List<String>): List<String> {
        if (gitRoot == null || exclude == null || entries.isEmpty()) return emptyList()
        val project = projectRoot.toAbsolutePath().normalize()
        val repo = gitRoot.toAbsolutePath().normalize()
        if (!project.startsWith(repo)) return emptyList()
        val prefix = repo.relativize(project).joinToString("/") { it.toString() }.let { if (it.isEmpty()) "" else "$it/" }
        return exclude.ensureExcluded(entries.map { "/$prefix$it" })
    }

    /** Atomic write via temp file + rename, LF line endings as bundled. */
    private fun write(file: Path, content: String) {
        Files.createDirectories(file.parent)
        val temp = Files.createTempFile(file.parent, ".${file.fileName}", ".tmp")
        try {
            Files.writeString(temp, content)
            Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
        } finally {
            Files.deleteIfExists(temp)
        }
    }

    companion object {
        const val SKILL_NAME = "review-tour"
        const val PROJECT_SKILL_DIR = ".claude/skills/$SKILL_NAME"
        const val TOURS_DIR = ".claude/review-tours"
        const val SCHEMA_FILE = "schema.json"

        private val VERSION_MARKER = Regex("""<!--\s*review-tour-skill-version:\s*(\d+)\s*-->""")

        /** The `review-tour-skill-version` marker of a SKILL.md, or `null` when it has none. */
        fun skillVersion(skillMd: String): Int? = VERSION_MARKER.find(skillMd)?.groupValues?.get(1)?.toInt()
    }
}

/** Skill and schema shipped in the plugin jar (`src/main/resources`). */
interface BundledSkillSource {
    fun skill(): String
    fun schema(): String
}

object BundledSkill : BundledSkillSource {
    const val SKILL_RESOURCE = "/skill/review-tour/SKILL.md"
    const val SCHEMA_RESOURCE = "/schema/tour.schema.json"

    override fun skill(): String = resource(SKILL_RESOURCE)
    override fun schema(): String = resource(SCHEMA_RESOURCE)

    private fun resource(path: String): String =
        (BundledSkill::class.java.getResourceAsStream(path) ?: error("missing bundled resource $path"))
            .use { it.readBytes().toString(Charsets.UTF_8) }
            .replace("\r\n", "\n")
}
