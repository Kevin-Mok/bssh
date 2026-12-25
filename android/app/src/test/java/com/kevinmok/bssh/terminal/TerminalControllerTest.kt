package com.kevinmok.bssh.terminal

import com.kevinmok.bssh.daemon.ServerEvent
import com.termux.terminal.TerminalSession
import java.util.concurrent.Executor
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Stands in for the daemon: records every call the controller makes. */
private class FakeOps : TerminalOps {
    val created = ArrayList<Pair<Int, Int>>()
    val inputs = ArrayList<Pair<Long, ByteArray>>()
    val resizes = ArrayList<Pair<Int, Int>>()
    var attachSince = -1L
    var attachClient: String? = null
    var onEvent: ((ServerEvent) -> Unit)? = null
    var onEnd: ((Throwable?) -> Unit)? = null
    var closed = false

    override fun newSession(rows: Int, cols: Int): String {
        created.add(rows to cols)
        return "s1"
    }

    override fun attach(
        session: String,
        client: String,
        since: Long,
        onEvent: (ServerEvent) -> Unit,
        onEnd: (Throwable?) -> Unit,
    ) {
        attachSince = since
        attachClient = client
        this.onEvent = onEvent
        this.onEnd = onEnd
    }

    override fun sendInput(session: String, client: String, seq: Long, bytes: ByteArray): Long {
        inputs.add(seq to bytes)
        return seq
    }

    override fun resize(session: String, rows: Int, cols: Int) {
        resizes.add(rows to cols)
    }

    override fun close() {
        closed = true
        onEnd?.invoke(null)
    }
}

/** Records the sessions the controller redraws; no view is ever created. */
private class FakeScreen : Screen {
    val redraws = ArrayList<TerminalSession>()

    override fun redraw(session: TerminalSession) {
        redraws.add(session)
    }
}

class TerminalControllerTest {

    private val directExecutor = Executor { command -> command.run() }

    private fun controller(
        ops: FakeOps = FakeOps(),
        screen: FakeScreen = FakeScreen(),
        onEnd: (Throwable?) -> Unit = {},
    ): TerminalController = TerminalController(ops, screen, inputExecutor = directExecutor, onEnd = onEnd)

    @Test
    fun connectReturnsSessionIdAndRequestsItsSize() {
        val ops = FakeOps()
        val subject = controller(ops)

        assertEquals("s1", subject.connect(rows = 30, cols = 100))
        assertEquals(listOf(30 to 100), ops.created)
        assertTrue(subject.connected)
        assertNotNull(subject.session)
        assertEquals(0L, ops.attachSince)
        assertTrue(ops.attachClient!!.length == 17 && ops.attachClient!!.startsWith("a"))
    }

    @Test
    fun outputFeedsTheSessionAndRedrawsTheScreen() {
        val ops = FakeOps()
        val screen = FakeScreen()
        val subject = controller(ops, screen)
        subject.connect()

        ops.onEvent!!.invoke(ServerEvent.Output("s1", 1, "hello".toByteArray()))

        assertEquals(1, screen.redraws.size)
        assertTrue(subject.session!!.emulator.screen.transcriptText.contains("hello"))
    }

    @Test
    fun replayRedrawsWithoutFeedingBytes() {
        val ops = FakeOps()
        val screen = FakeScreen()
        val subject = controller(ops, screen)
        subject.connect()

        ops.onEvent!!.invoke(ServerEvent.Replay("s1", 0, 0))

        assertEquals(1, screen.redraws.size)
        assertEquals("", subject.session!!.emulator.screen.transcriptText.trim())
    }

    @Test
    fun resizeForwardsRowsAndColumns() {
        val ops = FakeOps()
        val subject = controller(ops)
        subject.connect()

        subject.resize(cols = 120, rows = 40)

        assertEquals(listOf(40 to 120), ops.resizes)
    }

    @Test
    fun keystrokesSendInputWithIncreasingSeq() {
        val ops = FakeOps()
        val subject = controller(ops)
        subject.connect()
        val session = subject.session!!

        session.write("ls\r".toByteArray(), 0, 3)
        session.write("pwd\r".toByteArray(), 0, 4)

        assertEquals(listOf(1L, 2L), ops.inputs.map { it.first })
        assertArrayEquals("ls\r".toByteArray(), ops.inputs[0].second)
        assertArrayEquals("pwd\r".toByteArray(), ops.inputs[1].second)
    }

    @Test
    fun emulatorResizeForwardsColumnsAndRows() {
        val ops = FakeOps()
        val subject = controller(ops)
        subject.connect()

        subject.session!!.updateSize(120, 40, 8, 16)

        assertEquals(listOf(40 to 120), ops.resizes)
    }

    @Test
    fun disconnectClosesTheClientAndEndsTheAttach() {
        val ops = FakeOps()
        val ends = ArrayList<Throwable?>()
        val subject = controller(ops, onEnd = { ends.add(it) })
        subject.connect()

        subject.disconnect()

        assertTrue(ops.closed)
        assertFalse(subject.connected)
        assertEquals(1, ends.size)
    }

    @Test
    fun attachFailureMarksTheSessionDisconnected() {
        val ops = FakeOps()
        val ends = ArrayList<Throwable?>()
        val subject = controller(ops, onEnd = { ends.add(it) })
        subject.connect()

        ops.onEnd!!.invoke(IllegalStateException("socket lost"))

        assertFalse(subject.connected)
        assertEquals("socket lost", ends.single()!!.message)
    }
}
