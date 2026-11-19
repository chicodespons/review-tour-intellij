package dev.dedycker.reviewtour.core

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource

class IgnorePatternsTest {

    @ParameterizedTest(name = "{0} ignored={1}")
    @CsvSource(
        "yarn.lock, true",
        "web/Cargo.lock, true",
        "package-lock.json, true",
        "frontend/package-lock.json, true",
        "build/libs/app.jar, true",
        "dist/index.js, true",
        "assets/app.min.js, true",
        "assets/app.min.css, true",
        "src/build/Builder.kt, false", // build/** is anchored at the root
        "src/main/kotlin/Lock.kt, false",
        "lockfile.txt, false",
        "distribution/x.txt, false",
    )
    fun `default patterns`(path: String, ignored: Boolean) {
        assertEquals(ignored, IgnorePatterns.DEFAULT.matches(path))
    }

    @ParameterizedTest(name = "{0} vs {1} = {2}")
    @CsvSource(
        "out/, out/a.txt, true",
        "out/, module/out/a.txt, true",
        "out/, outside/a.txt, false",
        "/gen/, gen/A.kt, true",
        "/gen/, src/gen/A.kt, false",
        "src/**/generated/*.kt, src/main/generated/A.kt, true",
        "src/**/generated/*.kt, src/generated/A.kt, true",
        "src/**/generated/*.kt, src/generated/sub/A.kt, false",
        "*.g?, a/b.gz, true",
        "*.g?, a/b.gzz, false",
        "a+b.txt, dir/a+b.txt, true",
    )
    fun `custom patterns`(pattern: String, path: String, ignored: Boolean) {
        assertEquals(ignored, IgnorePatterns(listOf(pattern)).matches(path))
    }

    @ParameterizedTest(name = "{0} ignored={1}")
    @CsvSource(
        ".claude/review-tours/2026-11-18T1402-a.json, true",
        "services/orders/.claude/review-tours/x.state.json, true",
        ".claude/skills/review-tour/SKILL.md, true",
        ".claude/skills/other/SKILL.md, false",
        ".claude/settings.json, false",
    )
    fun `plugin files`(path: String, ignored: Boolean) {
        assertEquals(ignored, (IgnorePatterns.NONE + IgnorePatterns.PLUGIN_FILES).matches(path))
    }

    @Test
    fun `windows separators are normalised`() {
        assertEquals(true, IgnorePatterns.DEFAULT.matches("build\\libs\\app.jar"))
    }

    @Test
    fun `blank and comment lines are ignored`() {
        assertEquals(false, IgnorePatterns(listOf("", "  ", "# *.kt")).matches("A.kt"))
    }
}
