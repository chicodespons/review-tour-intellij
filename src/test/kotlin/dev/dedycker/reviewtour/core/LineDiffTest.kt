package dev.dedycker.reviewtour.core

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.TimeUnit
import kotlin.random.Random

class LineDiffTest {

    private fun lines(vararg l: String) = l.toList()
    private val base = (1..10).map { "line$it" }

    @Test
    fun `replace insert and delete use git numbering`() {
        assertEquals(
            listOf(Hunk("F", 3, 1, 3, 2)),
            LineDiff.hunks("F", base, base.toMutableList().apply { this[2] = "new3a"; add(3, "new3b") }),
        )
        // Insertion after line 4: old side count 0 starts at line 4.
        assertEquals(listOf(Hunk("F", 4, 0, 5, 1)), LineDiff.hunks("F", base, base.toMutableList().apply { add(4, "inserted") }))
        // Deletion of line 7: new side count 0 starts at line 6.
        assertEquals(listOf(Hunk("F", 7, 1, 6, 0)), LineDiff.hunks("F", base, base.filter { it != "line7" }))
        assertEquals(emptyList<Hunk>(), LineDiff.hunks("F", base, base))
    }

    @Test
    fun `separate edits give separate hunks`() {
        val after = base.toMutableList().apply { this[1] = "x2"; this[8] = "x9" }
        assertEquals(listOf(Hunk("F", 2, 1, 2, 1), Hunk("F", 9, 1, 9, 1)), LineDiff.hunks("F", base, after))
    }

    @Test
    fun `new and emptied files`() {
        assertEquals(listOf(Hunk("F", 0, 0, 1, 2)), LineDiff.hunks("F", emptyList(), lines("a", "b")))
        assertEquals(listOf(Hunk("F", 1, 2, 0, 0)), LineDiff.hunks("F", lines("a", "b"), emptyList()))
    }

    @Test
    fun `unified diff with context`() {
        val after = base.toMutableList().apply { this[4] = "changed5" }
        assertEquals(
            """
            --- a/src/F.kt
            +++ b/src/F.kt
            @@ -2,7 +2,7 @@
             line2
             line3
             line4
            -line5
            +changed5
             line6
             line7
             line8

            """.trimIndent(),
            LineDiff.unified("src/F.kt", base, after),
        )
        assertEquals("", LineDiff.unified("F", base, base))
    }

    @Test
    fun `close edits share one hunk, distant ones do not`() {
        val long = (1..40).map { "l$it" }
        val close = long.toMutableList().apply { this[9] = "a"; this[14] = "b" }
        assertEquals(1, LineDiff.unified("F", long, close).lines().count { it.startsWith("@@") })
        val distant = long.toMutableList().apply { this[2] = "a"; this[30] = "b" }
        assertEquals(2, LineDiff.unified("F", long, distant).lines().count { it.startsWith("@@") })
    }

    /** Random edits: the unified diff must apply with real `git apply` and give the edited file. */
    @Test
    fun `random edits apply with git`(@TempDir dir: Path) {
        val random = Random(42)
        repeat(25) { round ->
            val before = (1..random.nextInt(0, 40)).map { "v${random.nextInt(8)}" }
            val after = before.toMutableList()
            repeat(random.nextInt(1, 6)) {
                when (random.nextInt(3)) {
                    0 -> if (after.isNotEmpty()) after.removeAt(random.nextInt(after.size))
                    1 -> after.add(random.nextInt(after.size + 1), "n${random.nextInt(8)}")
                    else -> if (after.isNotEmpty()) after[random.nextInt(after.size)] = "c${random.nextInt(8)}"
                }
            }
            val file = dir.resolve("f$round.txt")
            Files.writeString(file, before.joinToString("") { "$it\n" })
            val patch = LineDiff.unified("f$round.txt", before, after)
            if (patch.isEmpty()) {
                assertEquals(before, after)
                return@repeat
            }
            val patchFile = dir.resolve("p$round.diff").also { Files.writeString(it, patch) }
            val process = ProcessBuilder("git", "apply", "--unidiff-zero", patchFile.fileName.toString())
                .directory(dir.toFile()).redirectErrorStream(true).start()
            val output = process.inputStream.bufferedReader().readText()
            process.waitFor(30, TimeUnit.SECONDS)
            assertEquals(0, process.exitValue(), "round $round: $output\n$patch")
            assertEquals(after, TextLines.split(Files.readString(file)), "round $round")
        }
    }
}
