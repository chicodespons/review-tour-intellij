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
            ClaudeEvent.Result("success", false, ".review-tours/x.json (9 steps)", "abc", emptyList(), costUsd = 0.4),
            StreamJsonParser.parseLine(
                """{"type":"result","subtype":"success","is_error":false,"result":".review-tours/x.json (9 steps)","session_id":"abc","total_cost_usd":0.4,"usage":{}}""",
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

    /** Shape of a real Claude Code 2.1.328 result (trimmed). */
    @Test
    fun `cost and models from a real result`() {
        val result = StreamJsonParser.parseResult(
            """{"type":"result","subtype":"success","is_error":false,"duration_api_ms":603,"result":"ok","session_id":"90ac",
               "total_cost_usd":0.004914000000000001,"usage":{"input_tokens":2,"output_tokens":4},
               "modelUsage":{"claude-haiku-5-5":{"inputTokens":2,"outputTokens":4,"costUSD":0.004914,"costBasis":"list"}},
               "permission_denials":[]}""",
        )!!
        assertEquals(0.004914, result.costUsd!!, 1e-6)
        assertEquals(listOf("claude-haiku-5-5"), result.models)
    }

    @Test
    fun `odd cost and model fields are ignored`() {
        val result = StreamJsonParser.parseResult(
            """{"type":"result","is_error":false,"result":"ok","total_cost_usd":"n/a","modelUsage":[1]}""",
        )!!
        assertNull(result.costUsd)
        assertEquals(emptyList<String>(), result.models)
    }
}
