package dev.dedycker.reviewtour.core

import java.io.File

/** Shared fixtures for core tests. */
object TestTours {
    fun testData(path: String): String = File("src/test/testData/$path").readText()

    fun pizzaTour(): Tour = (TourJson.decodeTour(testData("tours/pizza-order.json")) as DecodeResult.Ok).value

    fun change(id: String, file: String, start: Int, end: Int, anchor: String = "x") = Step(
        id = id, kind = StepKind.CHANGE, title = "Step $id", file = file,
        range = LineRange(start, end), anchor = anchor, what = "what", why = "why",
    )

    fun context(id: String, file: String, start: Int, end: Int, anchor: String = "x") = Step(
        id = id, kind = StepKind.CONTEXT, title = "Step $id", file = file,
        range = LineRange(start, end), anchor = anchor, explanation = "explanation",
    )

    /** Hunk on the after side; `count == 0` is a pure deletion after line [start]. */
    fun hunk(file: String, start: Int, count: Int) = Hunk(file, oldStart = start, oldCount = 1, newStart = start, newCount = count)
}
