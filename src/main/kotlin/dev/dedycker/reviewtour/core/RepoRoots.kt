package dev.dedycker.reviewtour.core

/**
 * Compares repository roots as written in tours (`git rev-parse --show-toplevel` from Bash, PowerShell or
 * a Unix shell): `/` separators, no trailing slash, `/c/x` = `C:/x`, case-insensitive on Windows.
 */
object RepoRoots {

    fun normalize(root: String, windows: Boolean): String {
        var path = root.trim().replace('\\', '/').trimEnd('/')
        if (windows) {
            // Git Bash form /c/dev/x → c:/dev/x
            Regex("^/([a-zA-Z])(/|$)").find(path)?.let { path = "${it.groupValues[1]}:/" + path.substring(it.value.length) }
            path = path.trimEnd('/').lowercase()
        }
        return path
    }

    fun same(a: String, b: String, windows: Boolean): Boolean = normalize(a, windows) == normalize(b, windows)
}
