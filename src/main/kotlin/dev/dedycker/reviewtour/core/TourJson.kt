package dev.dedycker.reviewtour.core

import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json

/** Result of decoding a tour or state file. */
sealed interface DecodeResult<out T> {
    data class Ok<T>(val value: T) : DecodeResult<T>

    /**
     * @param path JSON path of the offending field (e.g. `$.flows[0].steps[1]`), when known.
     * @param line 1-based line in the input, when known.
     */
    data class Error(val message: String, val path: String?, val line: Int?) : DecodeResult<Nothing>
}

/** JSON (de)serialization of tour and review-state files. */
object TourJson {
    val json: Json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        prettyPrint = true
    }

    fun decodeTour(text: String): DecodeResult<Tour> = decode(Tour.serializer(), text)

    fun decodeState(text: String): DecodeResult<ReviewState> = decode(ReviewState.serializer(), text)

    fun encodeTour(tour: Tour): String = json.encodeToString(Tour.serializer(), tour)

    fun encodeState(state: ReviewState): String = json.encodeToString(ReviewState.serializer(), state)

    private val PATH = Regex("""at path:? (\$\S*)""")
    private val OFFSET = Regex("""at offset (\d+)""")

    private fun <T> decode(serializer: KSerializer<T>, text: String): DecodeResult<T> {
        val normalized = TextLines.normalizeLineEndings(text)
        return try {
            DecodeResult.Ok(json.decodeFromString(serializer, normalized))
        } catch (e: SerializationException) {
            toError(e, normalized)
        } catch (e: IllegalArgumentException) {
            toError(e, normalized)
        }
    }

    private fun toError(e: Exception, text: String): DecodeResult.Error {
        val raw = e.message ?: e.javaClass.simpleName
        val path = PATH.find(raw)?.groupValues?.get(1)?.trimEnd('.', ',')
        val line = OFFSET.find(raw)?.groupValues?.get(1)?.toIntOrNull()
            ?.coerceIn(0, text.length)
            ?.let { offset -> text.substring(0, offset).count { it == '\n' } + 1 }
            ?: path?.let { JsonPathLocator.lineOf(text, it) }
        return DecodeResult.Error(raw.lineSequence().first().trim(), path, line)
    }
}
