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

/** What a client sent may reach the server log only through here: [MAX_LOGGED_CHARS] at most, no line break to forge a line. */
private const val MAX_LOGGED_CHARS = 200

/** Control and format characters (line breaks, ANSI escapes, bidirectional overrides): a forged log line needs one. */
private val UNLOGGABLE = Regex("[\\p{Cc}\\p{Cf}]")

/** Client text made safe for one log line: control and format characters removed, then cut to 200 characters. */
internal fun String.forLog(): String = replace(UNLOGGABLE, "").take(MAX_LOGGED_CHARS)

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

    /**
     * The nesting depth of a tree already built, counted as [parse] counts it (the root object or array is 1, a
     * primitive adds nothing). Iterative on purpose: a tree assembled by several patches can be deeper than any message,
     * and a recursive walk (Gson's own serializer included) is exactly what such a tree overflows.
     */
    fun depthOf(root: JsonElement): Int {
        var deepest = 0
        val pending = ArrayDeque<Pair<JsonElement, Int>>()
        pending.addLast(root to 1)
        while (pending.isNotEmpty()) {
            val (element, depth) = pending.removeLast()
            val children = when {
                element.isJsonObject -> element.asJsonObject.entrySet().map { it.value }
                element.isJsonArray -> element.asJsonArray.toList()
                else -> continue
            }
            if (depth > deepest) deepest = depth
            children.forEach { pending.addLast(it to depth + 1) }
        }
        return deepest
    }

    /** UTF-8 size of [root] serialized; only call it on a tree within [MAX_DEPTH] (serialization recurses). */
    fun serializedSize(root: JsonElement): Int = root.toString().toByteArray(Charsets.UTF_8).size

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
