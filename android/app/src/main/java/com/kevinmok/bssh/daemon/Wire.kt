package com.kevinmok.bssh.daemon

import java.util.Base64
import java.util.Locale

/** One row of `session.list`, matching `bssh.registry.Info`. */
data class SessionInfo(
    val id: String,
    val pid: Long,
    val program: String,
    val cwd: String,
    val rows: Int,
    val cols: Int,
    val alive: Boolean,
)

/** One daemon-to-client event line. Events carry no request id. */
sealed interface ServerEvent {
    data class Output(val session: String, val seq: Long, val data: ByteArray) : ServerEvent

    data class Replay(val session: String, val fromSeq: Long, val dropped: Long) : ServerEvent

    data class Exited(val session: String, val code: Int?, val signal: Int?) : ServerEvent
}

/** The wire names of the signals a client may send. */
enum class WireSignal(val wireName: String) {
    INT("INT"),
    TERM("TERM"),
    HUP("HUP"),
    QUIT("QUIT"),
    KILL("KILL"),
}

/** One decoded successful or failed response line. */
data class Response(
    val id: Long,
    val ok: Boolean,
    val session: String? = null,
    val pid: Long? = null,
    val applied: Long? = null,
    val sessions: List<SessionInfo>? = null,
    val error: String? = null,
    val message: String? = null,
)

// --- Requests -------------------------------------------------------------

fun requestNew(
    program: String? = null,
    args: List<String> = emptyList(),
    cwd: String? = null,
    rows: Int = 24,
    cols: Int = 80,
    env: Map<String, String> = emptyMap(),
    id: Long = 1L,
): String = requestLine(id, "session.new") {
    append(",\"program\":").append(jsonString(program ?: ""))
    append(",\"args\":").append(jsonArray(args))
    append(",\"cwd\":").append(jsonString(cwd ?: ""))
    append(",\"env\":").append(jsonObject(env))
    append(",\"rows\":").append(rows)
    append(",\"cols\":").append(cols)
}

fun requestInput(session: String, client: String, seq: Long, data: ByteArray, id: Long = 1L): String =
    requestLine(id, "session.input") {
        append(",\"session\":").append(jsonString(session))
        append(",\"client\":").append(jsonString(client))
        append(",\"seq\":").append(seq)
        append(",\"data\":").append(jsonString(encodeBase64(data)))
    }

fun requestResize(session: String, rows: Int, cols: Int, id: Long = 1L): String =
    requestLine(id, "session.resize") {
        append(",\"session\":").append(jsonString(session))
        append(",\"rows\":").append(rows)
        append(",\"cols\":").append(cols)
    }

fun requestSignal(session: String, signal: WireSignal, id: Long = 1L): String =
    requestLine(id, "session.signal") {
        append(",\"session\":").append(jsonString(session))
        append(",\"signal\":").append(jsonString(signal.wireName))
    }

fun requestList(id: Long = 1L): String = requestLine(id, "session.list") {}

fun requestAttach(session: String, client: String, since: Long, id: Long = 1L): String =
    requestLine(id, "session.attach") {
        append(",\"session\":").append(jsonString(session))
        append(",\"client\":").append(jsonString(client))
        append(",\"since\":").append(since)
    }

fun requestDetach(session: String, id: Long = 1L): String =
    requestLine(id, "session.detach") {
        append(",\"session\":").append(jsonString(session))
    }

fun requestClose(session: String, kill: Boolean, id: Long = 1L): String =
    requestLine(id, "session.close") {
        append(",\"session\":").append(jsonString(session))
        append(",\"kill\":").append(kill)
    }

fun requestShutdown(id: Long = 1L): String = requestLine(id, "server.shutdown") {}

// --- Responses and events -------------------------------------------------

/** Decode one response line. Throws `IllegalArgumentException` when malformed. */
fun parseResponse(line: String): Response {
    val fields = JsonReader(line).readDocument().objectOrFail("response")
    val sessions = when (val value = fields["sessions"]) {
        null, JsonValue.Null -> null
        is JsonValue.Arr -> value.values.map { sessionInfo(it) }
        else -> throw IllegalArgumentException("sessions must be an array")
    }
    return Response(
        id = fields.requiredLong("id"),
        ok = fields.requiredBoolean("ok"),
        session = fields.stringOrNull("session"),
        pid = fields.longOrNull("pid"),
        applied = fields.longOrNull("applied"),
        sessions = sessions,
        error = fields.stringOrNull("error"),
        message = fields.stringOrNull("message"),
    )
}

/** Decode one event line, or null when the line is not an event. */
fun parseEvent(line: String): ServerEvent? {
    val fields = JsonReader(line).readDocument().objectOrFail("event")
    return when (fields.stringOrNull("type")) {
        "output" -> ServerEvent.Output(
            session = fields.requiredString("session"),
            seq = fields.requiredLong("seq"),
            data = decodeBase64(fields.requiredString("data")),
        )
        "replay" -> ServerEvent.Replay(
            session = fields.requiredString("session"),
            fromSeq = fields.requiredLong("from_seq"),
            dropped = fields.requiredLong("dropped"),
        )
        "exited" -> ServerEvent.Exited(
            session = fields.requiredString("session"),
            code = fields.longOrNull("code")?.toInt(),
            signal = fields.longOrNull("signal")?.toInt(),
        )
        else -> null
    }
}

private fun sessionInfo(value: JsonValue): SessionInfo {
    val fields = value.objectOrFail("session")
    return SessionInfo(
        id = fields.requiredString("id"),
        pid = fields.requiredLong("pid"),
        program = fields.requiredString("program"),
        cwd = fields.requiredString("cwd"),
        rows = fields.requiredLong("rows").toInt(),
        cols = fields.requiredLong("cols").toInt(),
        alive = fields.requiredBoolean("alive"),
    )
}

// --- Writer ---------------------------------------------------------------

private inline fun requestLine(id: Long, type: String, body: StringBuilder.() -> Unit): String {
    val line = StringBuilder()
    line.append("{\"id\":").append(id)
    line.append(",\"type\":").append(jsonString(type))
    line.body()
    line.append('}')
    return line.toString()
}

private fun jsonArray(values: List<String>): String =
    values.joinToString(prefix = "[", postfix = "]", separator = ",") { jsonString(it) }

private fun jsonObject(values: Map<String, String>): String =
    values.entries.joinToString(prefix = "{", postfix = "}", separator = ",") {
        "${jsonString(it.key)}:${jsonString(it.value)}"
    }

private fun jsonString(value: String): String {
    val out = StringBuilder(value.length + 2)
    out.append('"')
    for (c in value) {
        when {
            c == '"' -> out.append("\\\"")
            c == '\\' -> out.append("\\\\")
            c == '\n' -> out.append("\\n")
            c == '\r' -> out.append("\\r")
            c == '\t' -> out.append("\\t")
            c < ' ' -> out.append(String.format(Locale.ROOT, "\\u%04x", c.code))
            else -> out.append(c)
        }
    }
    out.append('"')
    return out.toString()
}

private fun encodeBase64(data: ByteArray): String =
    Base64.getEncoder().encodeToString(data)

private fun decodeBase64(text: String): ByteArray = Base64.getDecoder().decode(text)

// --- Minimal JSON reader for the fixed protocol schema --------------------

private sealed interface JsonValue {
    data class Obj(val values: Map<String, JsonValue>) : JsonValue
    data class Arr(val values: List<JsonValue>) : JsonValue
    data class Str(val value: String) : JsonValue
    data class Num(val text: String) : JsonValue
    data class Bool(val value: Boolean) : JsonValue
    data object Null : JsonValue
}

private class JsonReader(private val text: String) {
    private var index = 0

    fun readDocument(): JsonValue {
        val value = readValue()
        skipWhitespace()
        if (index != text.length) throw malformed()
        return value
    }

    private fun readValue(): JsonValue {
        skipWhitespace()
        if (index >= text.length) throw malformed()
        return when (text[index]) {
            '{' -> readObject()
            '[' -> readArray()
            '"' -> JsonValue.Str(readString())
            't' -> {
                expectWord("true")
                JsonValue.Bool(true)
            }
            'f' -> {
                expectWord("false")
                JsonValue.Bool(false)
            }
            'n' -> {
                expectWord("null")
                JsonValue.Null
            }
            else -> readNumber()
        }
    }

    private fun readObject(): JsonValue.Obj {
        index++ // {
        skipWhitespace()
        val values = LinkedHashMap<String, JsonValue>()
        if (peek() == '}') {
            index++
            return JsonValue.Obj(values)
        }
        while (true) {
            skipWhitespace()
            if (peek() != '"') throw malformed()
            val key = readString()
            skipWhitespace()
            if (peek() != ':') throw malformed()
            index++
            values[key] = readValue()
            skipWhitespace()
            when (peek()) {
                ',' -> index++
                '}' -> {
                    index++
                    return JsonValue.Obj(values)
                }
                else -> throw malformed()
            }
        }
    }

    private fun readArray(): JsonValue.Arr {
        index++ // [
        skipWhitespace()
        val values = ArrayList<JsonValue>()
        if (peek() == ']') {
            index++
            return JsonValue.Arr(values)
        }
        while (true) {
            values.add(readValue())
            skipWhitespace()
            when (peek()) {
                ',' -> index++
                ']' -> {
                    index++
                    return JsonValue.Arr(values)
                }
                else -> throw malformed()
            }
        }
    }

    private fun readString(): String {
        index++ // opening quote
        val out = StringBuilder()
        while (index < text.length) {
            when (val c = text[index]) {
                '"' -> {
                    index++
                    return out.toString()
                }
                '\\' -> {
                    index++
                    if (index >= text.length) throw malformed()
                    val escape = text[index]
                    index++
                    when (escape) {
                        '"' -> out.append('"')
                        '\\' -> out.append('\\')
                        '/' -> out.append('/')
                        'b' -> out.append('\b')
                        'f' -> out.append('\u000c')
                        'n' -> out.append('\n')
                        'r' -> out.append('\r')
                        't' -> out.append('\t')
                        'u' -> {
                            if (index + 4 > text.length) throw malformed()
                            val hex = text.substring(index, index + 4)
                            index += 4
                            out.append(hex.toIntOrNull(16)?.toChar() ?: throw malformed())
                        }
                        else -> throw malformed()
                    }
                }
                else -> {
                    out.append(c)
                    index++
                }
            }
        }
        throw malformed()
    }

    private fun readNumber(): JsonValue.Num {
        val start = index
        if (peek() == '-') index++
        if (index >= text.length || !text[index].isDigit()) throw malformed()
        while (index < text.length) {
            val c = text[index]
            if (c.isDigit() || c == '.' || c == 'e' || c == 'E' || c == '+' || c == '-') {
                index++
            } else {
                break
            }
        }
        return JsonValue.Num(text.substring(start, index))
    }

    private fun expectWord(word: String) {
        if (!text.startsWith(word, index)) throw malformed()
        index += word.length
    }

    private fun skipWhitespace() {
        while (index < text.length && text[index].isWhitespace()) index++
    }

    private fun peek(): Char? = if (index < text.length) text[index] else null

    private fun malformed(): IllegalArgumentException =
        IllegalArgumentException("malformed JSON at offset $index")
}

private fun JsonValue.objectOrFail(what: String): Map<String, JsonValue> =
    (this as? JsonValue.Obj)?.values
        ?: throw IllegalArgumentException("$what must be a JSON object")

private fun Map<String, JsonValue>.requiredString(key: String): String =
    stringOrNull(key) ?: throw IllegalArgumentException("missing string field $key")

private fun Map<String, JsonValue>.requiredLong(key: String): Long =
    longOrNull(key) ?: throw IllegalArgumentException("missing number field $key")

private fun Map<String, JsonValue>.requiredBoolean(key: String): Boolean =
    when (val value = this[key]) {
        is JsonValue.Bool -> value.value
        else -> throw IllegalArgumentException("missing boolean field $key")
    }

private fun Map<String, JsonValue>.stringOrNull(key: String): String? =
    when (val value = this[key]) {
        null, JsonValue.Null -> null
        is JsonValue.Str -> value.value
        else -> throw IllegalArgumentException("field $key must be a string")
    }

private fun Map<String, JsonValue>.longOrNull(key: String): Long? =
    when (val value = this[key]) {
        null, JsonValue.Null -> null
        is JsonValue.Num -> value.text.toLongOrNull()
            ?: throw IllegalArgumentException("field $key must be an integer")
        else -> throw IllegalArgumentException("field $key must be a number")
    }
