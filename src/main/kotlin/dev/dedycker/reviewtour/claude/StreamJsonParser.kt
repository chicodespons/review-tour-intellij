package dev.dedycker.reviewtour.claude

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** What the plugin takes from Claude Code's `--output-format stream-json` / `json` output. */
sealed interface ClaudeEvent {
    data class Init(val sessionId: String?) : ClaudeEvent

    /** Best-effort progress text ("Read", "Grep", a short assistant line); never relied on. */
    data class Progress(val text: String) : ClaudeEvent

    data class Result(
        val subtype: String?,
        val isError: Boolean,
        val result: String?,
        val sessionId: String?,
        /** Names of tools that were denied, from `permission_denials`. */
        val permissionDenials: List<String>,
    ) : ClaudeEvent
}

/**
 * Parses one line of stream-json. Reads only `type`, `subtype`, `result`, `session_id`, `is_error` and
 * `permission_denials` (technical analysis §11), plus best-effort progress; unknown fields and
 * unparseable lines are ignored.
 */
object StreamJsonParser {
    private val json = Json { ignoreUnknownKeys = true }

    fun parseLine(line: String): ClaudeEvent? {
        val obj = runCatching { json.parseToJsonElement(line.trim()) as? JsonObject }.getOrNull() ?: return null
        return when (obj.string("type")) {
            "system" -> if (obj.string("subtype") == "init") ClaudeEvent.Init(obj.string("session_id")) else null
            "result" -> result(obj)
            "assistant" -> progress(obj)
            else -> null
        }
    }

    /** Parses the single object of `--output-format json`. */
    fun parseResult(text: String): ClaudeEvent.Result? =
        runCatching { json.parseToJsonElement(text.trim()) as? JsonObject }.getOrNull()?.let(::result)

    private fun result(obj: JsonObject) = ClaudeEvent.Result(
        subtype = obj.string("subtype"),
        isError = (obj["is_error"]?.let { runCatching { it.jsonPrimitive.booleanOrNull }.getOrNull() }) ?: false,
        result = obj.string("result"),
        sessionId = obj.string("session_id"),
        permissionDenials = (obj["permission_denials"] as? JsonArray).orEmpty().mapNotNull { denial ->
            (denial as? JsonObject)?.string("tool_name") ?: runCatching { denial.jsonPrimitive.contentOrNull }.getOrNull()
        },
    )

    private fun progress(obj: JsonObject): ClaudeEvent.Progress? = runCatching {
        val content = obj["message"]?.jsonObject?.get("content") as? JsonArray ?: return null
        content.asSequence().mapNotNull { it as? JsonObject }.firstNotNullOfOrNull { part ->
            when (part.string("type")) {
                "tool_use" -> part.string("name")
                "text" -> part.string("text")?.lineSequence()?.firstOrNull { it.isNotBlank() }?.take(120)
                else -> null
            }
        }?.let(ClaudeEvent::Progress)
    }.getOrNull()

    private fun JsonObject.string(key: String): String? =
        (this[key] as? JsonElement)?.let { runCatching { it.jsonPrimitive.contentOrNull }.getOrNull() }
}
