package dev.dedycker.reviewtour.git

import dev.dedycker.reviewtour.core.Hunk
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class UnifiedDiffParserTest {

    private fun parse(text: String) = UnifiedDiffParser.parse(text.trimIndent().lines())

    @Test
    fun `hunk counts default to 1 and content lines that look like headers are skipped`() {
        val diff = parse(
            """
            diff --git a/A.kt b/A.kt
            index 1111111..2222222 100644
            --- a/A.kt
            +++ b/A.kt
            @@ -3 +3 @@ fun a() {
            -    val x = 1
            +++ not a header
            @@ -10,0 +11,2 @@
            +--- also not a header
            +diff --git a/fake b/fake
            \ No newline at end of file
            """,
        )
        assertEquals(listOf(FileChange("A.kt", "A.kt", ChangeStatus.MODIFIED)), diff.files)
        assertEquals(listOf(Hunk("A.kt", 3, 1, 3, 1), Hunk("A.kt", 10, 0, 11, 2)), diff.hunks)
    }

    @Test
    fun `new, deleted and renamed files`() {
        val diff = parse(
            """
            diff --git a/New.kt b/New.kt
            new file mode 100644
            index 0000000..1111111
            --- /dev/null
            +++ b/New.kt
            @@ -0,0 +1,2 @@
            +a
            +b
            diff --git a/Gone.kt b/Gone.kt
            deleted file mode 100644
            index 1111111..0000000
            --- a/Gone.kt
            +++ /dev/null
            @@ -1 +0,0 @@
            -a
            diff --git a/old/X.kt b/new/X.kt
            similarity index 100%
            rename from old/X.kt
            rename to new/X.kt
            """,
        )
        assertEquals(
            listOf(
                FileChange("New.kt", null, ChangeStatus.ADDED),
                FileChange("Gone.kt", "Gone.kt", ChangeStatus.DELETED),
                FileChange("new/X.kt", "old/X.kt", ChangeStatus.RENAMED),
            ),
            diff.files,
        )
        assertEquals(listOf(Hunk("New.kt", 0, 0, 1, 2), Hunk("Gone.kt", 1, 1, 0, 0)), diff.hunks)
    }

    @Test
    fun `binary files and quoted paths`() {
        val diff = parse(
            """
            diff --git a/img.png b/img.png
            new file mode 100644
            index 0000000..1111111
            Binary files /dev/null and b/img.png differ
            diff --git "a/dir/\303\234ber \"q\".kt" "b/dir/\303\234ber \"q\".kt"
            index 1111111..2222222 100644
            --- "a/dir/\303\234ber \"q\".kt"
            +++ "b/dir/\303\234ber \"q\".kt"
            @@ -1 +1 @@
            -a
            +b
            diff --git a/script.sh b/script.sh
            old mode 100644
            new mode 100755
            """,
        )
        assertEquals(
            listOf(
                FileChange("img.png", null, ChangeStatus.ADDED, binary = true),
                FileChange("dir/Über \"q\".kt", "dir/Über \"q\".kt", ChangeStatus.MODIFIED),
                FileChange("script.sh", "script.sh", ChangeStatus.MODIFIED),
            ),
            diff.files,
        )
        assertEquals(listOf("img.png"), diff.binaryFiles)
        assertEquals(listOf(Hunk("dir/Über \"q\".kt", 1, 1, 1, 1)), diff.hunks)
    }

    @Test
    fun `header fallback for paths with spaces`() {
        val diff = parse(
            """
            diff --git a/my dir/a b.kt b/my dir/a b.kt
            old mode 100644
            new mode 100755
            """,
        )
        assertEquals(listOf(FileChange("my dir/a b.kt", "my dir/a b.kt", ChangeStatus.MODIFIED)), diff.files)
    }
}
