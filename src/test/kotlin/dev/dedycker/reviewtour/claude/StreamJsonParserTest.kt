package dev.dedycker.reviewtour.claude

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class StreamJsonParserTest {

    @Test
    fun `init, progress and result events`() {
        assertEquals(
            ClaudeEvent.Init("abc"),
            StreamJsonParser.parseLine("""{"type":"system","subtype":"init","session_id":"abc","tools":["Read"],"model":"x"}"""),
        )
        assertEquals(
            ClaudeEvent.Progress("Grep"),
            StreamJsonParser.parseLine("""{"type":"assistant","message":{"content":[{"type":"tool_use","name":"Grep","input":{"pattern":"x"}}]}}"""),
        )
        assertEquals(
            ClaudeEvent.Progress("Reading the changed files."),
            StreamJsonParser.parseLine("""{"type":"assistant","message":{"content":[{"type":"text","text":"\nReading the changed files.\nMore"}]}}"""),
        )
        assertEquals(
            ClaudeEvent.Result("success", false, ".claude/review-tours/x.json (9 steps)", "abc", emptyList()),
            StreamJsonParser.parseLine(
                """{"type":"result","subtype":"success","is_error":false,"result":".claude/review-tours/x.json (9 steps)","session_id":"abc","total_cost_usd":0.4,"usage":{}}""",
            ),
        )
    }

    @Test
    fun `permission denials and errors`() {
        val result = StreamJsonParser.parseLine(
            """{"type":"result","subtype":"error_during_execution","is_error":true,"session_id":"s","permission_denials":[{"tool_name":"Bash","tool_use_id":"t","tool_input":{}},{"tool_name":"Edit"}]}""",
        ) as ClaudeEvent.Result
        assertEquals(true, result.isError)
        assertEquals(listOf("Bash", "Edit"), result.permissionDenials)
        assertNull(result.result)
    }

    @Test
    fun `unknown, broken and irrelevant lines are ignored`() {
        assertNull(StreamJsonParser.parseLine("not json"))
        assertNull(StreamJsonParser.parseLine(""))
        assertNull(StreamJsonParser.parseLine("""{"type":"user","message":{}}"""))
        assertNull(StreamJsonParser.parseLine("""{"type":"system","subtype":"compact_boundary"}"""))
        assertNull(StreamJsonParser.parseLine("""[1,2]"""))
        assertNull(StreamJsonParser.parseLine("""{"type":"assistant","message":"weird"}"""))
    }

    @Test
    fun `single json output`() {
        assertEquals(
            ClaudeEvent.Result("success", false, "Because …", "s2", emptyList()),
            StreamJsonParser.parseResult("""{"type":"result","subtype":"success","is_error":false,"result":"Because …","session_id":"s2"}"""),
        )
    }
}
