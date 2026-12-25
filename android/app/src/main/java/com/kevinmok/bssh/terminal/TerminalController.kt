package com.kevinmok.bssh.terminal

import com.kevinmok.bssh.daemon.DaemonClient
import com.kevinmok.bssh.daemon.ServerEvent
import com.termux.terminal.TerminalSession
import java.security.SecureRandom
import java.util.Locale
import java.util.concurrent.Executor
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicLong

/**
 * The terminal surface that must repaint once new daemon output reached the
 * emulator. The activity implements this on its [TerminalView]; tests use a
 * fake so no Android class is touched.
 */
interface Screen {
    fun redraw(session: TerminalSession)
}

/**
 * The daemon calls one terminal session needs. [DaemonClientOps] adapts the
 * real [DaemonClient]; tests implement the interface with a fake.
 */
interface TerminalOps {
    fun newSession(rows: Int, cols: Int): String

    fun attach(
        session: String,
        client: String,
        since: Long,
        onEvent: (ServerEvent) -> Unit,
        onEnd: (Throwable?) -> Unit,
    )

    fun sendInput(session: String, client: String, seq: Long, bytes: ByteArray): Long

    fun resize(session: String, rows: Int, cols: Int)

    fun close()
}

/** Adapts the phase 2 [DaemonClient] to the terminal's smaller seam. */
class DaemonClientOps(private val client: DaemonClient) : TerminalOps {
    override fun newSession(rows: Int, cols: Int): String =
        client.newSession(rows = rows, cols = cols)

    override fun attach(
        session: String,
        client: String,
        since: Long,
        onEvent: (ServerEvent) -> Unit,
        onEnd: (Throwable?) -> Unit,
    ) = this.client.attach(session, client, since, onEvent, onEnd)

    override fun sendInput(session: String, client: String, seq: Long, bytes: ByteArray): Long =
        this.client.sendInput(session, client, seq, bytes)

    override fun resize(session: String, rows: Int, cols: Int) = client.resize(session, rows, cols)

    override fun close() = client.close()
}

/**
 * One live daemon session rendered by one [TerminalSession].
 *
 * The daemon attach runs on its own thread; every byte it delivers is fed to
 * the emulator on that same thread, then [Screen.redraw] runs there too. The
 * sink's input and resize calls leave the UI thread through [inputExecutor],
 * so no socket work runs on the UI thread.
 *
 * A real [DaemonClient] is accepted through the [DaemonClientOps] adapter; the
 * primary constructor takes the seam directly so JVM tests stay Android-free.
 */
class TerminalController(
    private val ops: TerminalOps,
    private val screen: Screen,
    private val createSession: (columns: Int, rows: Int) -> TerminalSession = { columns, rows ->
        TerminalSession(columns, rows, 1, 1, null)
    },
    private val inputExecutor: Executor = newInputExecutor(),
    private val onEnd: (Throwable?) -> Unit = {},
) {
    constructor(
        client: DaemonClient,
        screen: Screen,
        onEnd: (Throwable?) -> Unit = {},
    ) : this(
        DaemonClientOps(client),
        screen,
        inputExecutor = newInputExecutor(),
        onEnd = onEnd,
    )

    /** The live session, or null before [connect] and after [disconnect]. */
    @Volatile
    var session: TerminalSession? = null
        private set

    /** True between [connect] and the attach end or [disconnect]. */
    @Volatile
    var connected: Boolean = false
        private set

    @Volatile
    private var sessionId: String? = null

    private val clientId: String = newClientId()

    private val sequence = AtomicLong(0)

    /** Create the daemon session, build its terminal and start the attachment. */
    fun connect(rows: Int = 24, cols: Int = 80): String {
        check(sessionId == null) { "already connected" }
        val id = ops.newSession(rows, cols)
        val terminal = createSession(cols, rows)
        terminal.setSink(
            object : TerminalSession.Sink {
                override fun sendInput(bytes: ByteArray) {
                    val seq = sequence.incrementAndGet()
                    submit { ops.sendInput(id, clientId, seq, bytes) }
                }

                override fun sendResize(columns: Int, rows: Int) {
                    submit { ops.resize(id, rows, columns) }
                }
            },
        )
        session = terminal
        sessionId = id
        connected = true
        ops.attach(id, clientId, 0L, ::handleEvent, ::handleEnd)
        return id
    }

    /** Detach the socket and stop accepting input. The remote shell keeps running. */
    fun disconnect() {
        connected = false
        sessionId = null
        session = null
        ops.close()
        (inputExecutor as? ExecutorService)?.shutdown()
    }

    /** Forward new terminal dimensions to the daemon; rows first on the wire. */
    fun resize(cols: Int, rows: Int) {
        val id = sessionId ?: return
        submit { ops.resize(id, rows, cols) }
    }

    private fun handleEvent(event: ServerEvent) {
        val terminal = session ?: return
        when (event) {
            is ServerEvent.Output -> if (event.session == sessionId) {
                terminal.feed(event.data, event.data.size)
                screen.redraw(terminal)
            }
            is ServerEvent.Replay -> if (event.session == sessionId) screen.redraw(terminal)
            is ServerEvent.Exited -> Unit
        }
    }

    private fun handleEnd(error: Throwable?) {
        connected = false
        sessionId = null
        session = null
        onEnd(error)
    }

    private fun submit(action: () -> Unit) {
        try {
            inputExecutor.execute(action)
        } catch (_: java.util.concurrent.RejectedExecutionException) {
            // The controller is already disconnected; drop this keystroke.
        }
    }

    private fun newClientId(): String {
        val bytes = ByteArray(8)
        SecureRandom().nextBytes(bytes)
        return "a" + bytes.joinToString("") {
            String.format(Locale.ROOT, "%02x", it.toInt() and 0xff)
        }
    }
}

private fun newInputExecutor(): Executor =
    Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "bssh-input").apply { isDaemon = true }
    }
