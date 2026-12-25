package com.kevinmok.bssh.daemon

import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.Closeable
import java.io.IOException
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.InetSocketAddress
import java.net.Socket
import java.nio.charset.StandardCharsets
import kotlin.concurrent.thread

/** A `ok: false` line from the daemon, carrying its stable error code. */
class DaemonException(val code: String, message: String) : Exception(message)

/**
 * The phase 2 client. One request is one connection, exactly as the phase 1
 * daemon expects; `attach` keeps its connection open on a background thread
 * until the shell exits, the daemon closes it, or the client is closed.
 */
class DaemonClient(
    private val host: String,
    private val port: Int,
    private val token: String? = null,
) : Closeable {

    private val attachments = ArrayList<Socket>()

    @Volatile
    private var closed = false

    fun newSession(
        program: String? = null,
        args: List<String> = emptyList(),
        cwd: String? = null,
        rows: Int = 24,
        cols: Int = 80,
        env: Map<String, String> = emptyMap(),
    ): String {
        val response = exchange(requestNew(program, args, cwd, rows, cols, env))
        return response.session
            ?: throw IllegalStateException("session.new response has no session")
    }

    fun list(): List<SessionInfo> = exchange(requestList()).sessions ?: emptyList()

    fun sendInput(session: String, client: String, seq: Long, bytes: ByteArray): Long {
        val response = exchange(requestInput(session, client, seq, bytes))
        return response.applied
            ?: throw IllegalStateException("session.input response has no applied seq")
    }

    fun resize(session: String, rows: Int, cols: Int) {
        exchange(requestResize(session, rows, cols))
    }

    fun signal(session: String, signal: WireSignal) {
        exchange(requestSignal(session, signal))
    }

    fun closeSession(session: String, kill: Boolean) {
        exchange(requestClose(session, kill))
    }

    fun shutdown() {
        exchange(requestShutdown())
    }

    /**
     * Stream this session's events on one background thread. `onEvent` runs on
     * that thread; `onEnd` is called exactly once with null after a clean end
     * (the shell exited or the daemon closed the stream) or with the failure.
     */
    fun attach(
        session: String,
        client: String,
        since: Long,
        onEvent: (ServerEvent) -> Unit,
        onEnd: (Throwable?) -> Unit,
    ) {
        thread(name = "bssh-attach", isDaemon = true) {
            var socket: Socket? = null
            var notified = false
            val finish = { error: Throwable? ->
                if (!notified) {
                    notified = true
                    onEnd(error)
                }
            }
            try {
                val opened = openSocket()
                socket = opened
                register(opened)
                opened.soTimeout = 0
                val writer = BufferedWriter(
                    OutputStreamWriter(opened.getOutputStream(), StandardCharsets.UTF_8),
                )
                writer.write(authorized(requestAttach(session, client, since)))
                writer.write("\n")
                writer.flush()

                val reader = BufferedReader(
                    InputStreamReader(opened.getInputStream(), StandardCharsets.UTF_8),
                )
                val ackLine = reader.readLine()
                    ?: throw IOException("daemon closed the attach stream")
                val ack = parseOrIoError(ackLine, "attach response")
                checkOk(ack)
                while (true) {
                    val line = reader.readLine() ?: break
                    val event = parseEvent(line) ?: continue
                    onEvent(event)
                    if (event is ServerEvent.Exited) break
                }
                finish(null)
            } catch (t: Throwable) {
                finish(t)
            } finally {
                socket?.let {
                    unregister(it)
                    try {
                        it.close()
                    } catch (_: IOException) {
                        // already closed
                    }
                }
            }
        }
    }

    override fun close() {
        if (closed) return
        closed = true
        val sockets = synchronized(attachments) {
            attachments.toList().also { attachments.clear() }
        }
        for (socket in sockets) {
            try {
                socket.close()
            } catch (_: IOException) {
                // already closed
            }
        }
    }

    /** The request line with this device's token as its first field. */
    private fun authorized(request: String): String =
        if (token == null) request else "{\"token\":\"$token\"," + request.drop(1)

    private fun exchange(request: String): Response {
        val socket = openSocket()
        socket.use {
            it.soTimeout = READ_TIMEOUT_MS
            val writer = BufferedWriter(
                OutputStreamWriter(it.getOutputStream(), StandardCharsets.UTF_8),
            )
            writer.write(authorized(request))
            writer.write("\n")
            writer.flush()

            val reader = BufferedReader(
                InputStreamReader(it.getInputStream(), StandardCharsets.UTF_8),
            )
            val line = reader.readLine() ?: throw IOException("daemon closed the connection")
            return checkOk(parseOrIoError(line, "response"))
        }
    }

    private fun openSocket(): Socket {
        if (closed) throw IOException("client closed")
        val socket = Socket()
        try {
            socket.connect(InetSocketAddress(host, port), CONNECT_TIMEOUT_MS)
        } catch (t: Throwable) {
            socket.close()
            throw t
        }
        return socket
    }

    private fun register(socket: Socket) {
        synchronized(attachments) {
            if (closed) throw IOException("client closed")
            attachments.add(socket)
        }
    }

    private fun unregister(socket: Socket) {
        synchronized(attachments) {
            attachments.remove(socket)
        }
    }

    private fun parseOrIoError(line: String, what: String): Response =
        try {
            parseResponse(line)
        } catch (e: IllegalArgumentException) {
            throw IOException("malformed daemon $what", e)
        }

    private fun checkOk(response: Response): Response {
        if (!response.ok) {
            val code = response.error ?: throw IOException("daemon error response has no code")
            throw DaemonException(code, response.message ?: "")
        }
        return response
    }

    private companion object {
        const val CONNECT_TIMEOUT_MS = 5_000
        const val READ_TIMEOUT_MS = 10_000
    }
}
