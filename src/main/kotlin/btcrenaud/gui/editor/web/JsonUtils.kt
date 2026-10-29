package btcrenaud.gui.editor.web

import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.google.gson.JsonSyntaxException
import com.google.gson.stream.JsonReader
import com.google.gson.stream.JsonToken
import java.io.IOException
import java.io.StringReader

/**
 * Escapes a string for safe inclusion in a JSON string value: backslashes, double quotes and every ASCII control
 * character. Shared by the dispatcher, the session hub and the entry bridge.
 */
internal fun String.escapeJson(): String =
    replace("\\", "\\\\")
        .replace("\"", "\\\"")
        .replace("\n", "\\n")
        .replace("\r", "\\r")
        .replace("\t", "\\t")
        .replace(Regex("[\\x00-\\x08\\x0B\\x0C\\x0E-\\x1F]")) { match -> "\\u%04x".format(match.value[0].code) }

/** JSON that nests deeper than [BoundedJson.MAX_DEPTH]; refused before any tree is built. */
internal class JsonTooDeepException : IllegalArgumentException("JSON nests deeper than ${BoundedJson.MAX_DEPTH} levels")

/**
 * Parses what a client sent. Gson's tree builder recurses once per nesting level, so `[` repeated 100 000 times
 * overflows the stack of the thread that parses it: the depth is therefore counted first, in a stream
 * ([JsonReader] keeps its own stack on the heap), and the tree is only built for a document that fits.
 */
internal object BoundedJson {
    const val MAX_DEPTH = 64

    /** @throws JsonTooDeepException deeper than [MAX_DEPTH]; @throws JsonSyntaxException not one well-formed JSON value. */
    fun parse(text: String): JsonElement {
        checkDepth(text)
        return JsonParser.parseString(text)
    }

    /** @throws JsonSyntaxException when the document is valid JSON but not an object. */
    fun parseObject(text: String): JsonObject =
        parse(text).takeIf { it.isJsonObject }?.asJsonObject ?: throw JsonSyntaxException("not a JSON object")

    private fun checkDepth(text: String) {
        val reader = JsonReader(StringReader(text)) // strict: also refuses a second top-level value
        var depth = 0
        try {
            while (true) {
                when (reader.peek()) {
                    JsonToken.BEGIN_OBJECT -> { reader.beginObject(); if (++depth > MAX_DEPTH) throw JsonTooDeepException() }
                    JsonToken.BEGIN_ARRAY -> { reader.beginArray(); if (++depth > MAX_DEPTH) throw JsonTooDeepException() }
                    JsonToken.END_OBJECT -> { reader.endObject(); depth-- }
                    JsonToken.END_ARRAY -> { reader.endArray(); depth-- }
                    JsonToken.NAME -> reader.nextName()
                    JsonToken.STRING, JsonToken.NUMBER -> reader.nextString()
                    JsonToken.BOOLEAN -> reader.nextBoolean()
                    JsonToken.NULL -> reader.nextNull()
                    JsonToken.END_DOCUMENT -> return
                }
            }
        } catch (failure: IOException) {
            throw JsonSyntaxException(failure)
        } catch (failure: IllegalStateException) {
            throw JsonSyntaxException(failure)
        }
    }
}
