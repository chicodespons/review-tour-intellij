package dev.dedycker.reviewtour.editor

import com.intellij.openapi.editor.markup.HighlighterTargetArea
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import dev.dedycker.reviewtour.core.CoverageCalculator
import dev.dedycker.reviewtour.core.Flow
import dev.dedycker.reviewtour.core.Hunk
import dev.dedycker.reviewtour.core.IgnorePatterns
import dev.dedycker.reviewtour.core.ReviewSession
import dev.dedycker.reviewtour.core.ReviewState
import dev.dedycker.reviewtour.core.TestTours
import dev.dedycker.reviewtour.core.TestTours.change
import dev.dedycker.reviewtour.core.TestTours.context

class DecorationTest : BasePlatformTestCase() {

    private val before = (1..20).map { "old$it" }

    private fun session(vararg hunks: Hunk): ReviewSession {
        val tour = TestTours.pizzaTour().copy(
            flows = listOf(Flow("f", "Flow", steps = listOf(context("s1", "A.kt", 1, 3), change("s2", "A.kt", 5, 12)))),
        )
        val coverage = CoverageCalculator(IgnorePatterns.NONE).calculate(tour.steps, hunks.toList())
        return ReviewSession(tour, ReviewState(tourId = tour.id), coverage)
    }

    fun testContextStepGetsNeutralHighlightAndNoGhosts() {
        val decoration = DecorationPlanner.plan(session(), { before }, ghostLines = true)!!

        assertEquals("A.kt", decoration.file)
        assertEquals(1, decoration.markerLine)
        assertEquals("▶ Step 1/2 · Step s1 (context)", decoration.markerText)
        assertEquals(listOf(LineHighlight(1, 3, LineKind.CONTEXT)), decoration.highlights)
        assertEquals(emptyList<GhostLines>(), decoration.ghosts)
    }

    fun testChangeStepHighlightsHunksAndShowsRemovedLines() {
        val added = Hunk("A.kt", 4, 0, 5, 2)
        val modified = Hunk("A.kt", 7, 2, 8, 1)
        val deleted = Hunk("A.kt", 12, 3, 10, 0)
        val s = session(added, modified, deleted)
        s.next()

        val decoration = DecorationPlanner.plan(s, { before }, ghostLines = true)!!

        assertEquals("▶ Step 2/2 · Step s2 (change)", decoration.markerText)
        assertEquals(listOf(LineHighlight(5, 6, LineKind.ADDED), LineHighlight(8, 8, LineKind.MODIFIED)), decoration.highlights)
        assertEquals(listOf(GhostLines(8, listOf("old7", "old8")), GhostLines(11, listOf("old12", "old13", "old14"))), decoration.ghosts)
        assertEquals(emptyList<GhostLines>(), DecorationPlanner.plan(s, { before }, ghostLines = false)!!.ghosts)
    }

    fun testUncoveredHunk() {
        val s = session(Hunk("B.kt", 3, 1, 3, 1))
        s.goTo(2)
        val decoration = DecorationPlanner.plan(s, { before }, ghostLines = true)!!
        assertEquals("B.kt", decoration.file)
        assertEquals(listOf(LineHighlight(3, 3, LineKind.MODIFIED)), decoration.highlights)
        assertEquals(listOf(GhostLines(3, listOf("old3"))), decoration.ghosts)
    }

    fun testDecoratorAddsAndRemovesHighlightsAndInlays() {
        myFixture.configureByText("A.kt", (1..10).joinToString("\n") { "line$it" })
        val editor = myFixture.editor
        val decorator = TourEditorDecorator.getInstance(project)
        val decoration = Decoration(
            file = "A.kt", markerLine = 2, markerText = "▶ Step 1/1",
            highlights = listOf(LineHighlight(2, 4, LineKind.ADDED), LineHighlight(9, 30, LineKind.CONTEXT)),
            ghosts = listOf(GhostLines(3, listOf("removed")), GhostLines(11, listOf("removed at end"))),
        )

        decorator.decorate(editor, decoration)

        val highlighters = editor.markupModel.allHighlighters.filter { it.targetArea == HighlighterTargetArea.LINES_IN_RANGE }
        assertEquals(2, highlighters.size)
        assertEquals(listOf(1, 8), highlighters.map { editor.document.getLineNumber(it.startOffset) }.sorted())
        assertEquals(listOf(3, 9), highlighters.map { editor.document.getLineNumber(it.endOffset) }.sorted())
        assertEquals(3, editor.inlayModel.getBlockElementsInRange(0, editor.document.textLength).size)

        decorator.clear()
        assertEquals(0, editor.markupModel.allHighlighters.count { it.targetArea == HighlighterTargetArea.LINES_IN_RANGE })
        assertEquals(0, editor.inlayModel.getBlockElementsInRange(0, editor.document.textLength).size)
    }

    fun testDecoratingAgainReplacesThePreviousDecorations() {
        myFixture.configureByText("A.kt", "a\nb\nc\n")
        val decorator = TourEditorDecorator.getInstance(project)
        val decoration = Decoration("A.kt", 1, "m", listOf(LineHighlight(1, 1, LineKind.ADDED)), emptyList())

        decorator.decorate(myFixture.editor, decoration)
        decorator.decorate(myFixture.editor, decoration)

        assertEquals(1, myFixture.editor.inlayModel.getBlockElementsInRange(0, myFixture.editor.document.textLength).size)
        decorator.clear()
    }
}
