package com.kevinmok.bssh.daemon

import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.Closeable
import java.io.IOException
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.InetAddress
import java.net.ServerSocket
import java.nio.charset.StandardCharsets
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A socket stub that speaks the real line protocol. Each entry in `script` is
 * one accepted connection: the first request line is recorded, then every
 * response line for that connection is written and the socket is closed.
 */
private class StubServer(private val script: List<List<String>>) : Closeable {
    private val server = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
    val port: Int get() = server.localPort
    val requests = CopyOnWriteArrayList<String>()
    private val failure = AtomicReference<Throwable?>()

    private val thread = Thread {
        try {
            for (lines in script) {
                server.accept().use { socket ->
                    socket.soTimeout = 5_000
                    val reader = BufferedReader(
                        InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8),
                    )
                    requests.add(reader.readLine() ?: return@use)
                    val writer = BufferedWriter(
                        OutputStreamWriter(socket.getOutputStream(), StandardCharsets.UTF_8),
                    )
                    for (line in lines) {
                        writer.write(line)
                        writer.write("\n")
                    }
                    writer.flush()
                }
            }
        } catch (t: Throwable) {
            if (!server.isClosed) failure.set(t)
        }
    }.also {
        it.isDaemon = true
        it.start()
    }

    override fun close() {
        server.close()
        thread.join(5_000)
        failure.get()?.let { throw AssertionError("stub server failed", it) }
    }
}

class DaemonClientTest {

    @Test
    fun newSessionReturnsTheId() {
        StubServer(
            listOf(listOf("{\"id\":1,\"ok\":true,\"session\":\"s1\",\"pid\":4242}")),
        ).use { stub ->
            assertEquals(
                "s1",
                DaemonClient("127.0.0.1", stub.port).newSession(program = "/bin/sh"),
            )
            assertEquals(
                "{\"id\":1,\"type\":\"session.new\",\"program\":\"/bin/sh\",\"args\":[]," +
                    "\"cwd\":\"\",\"env\":{},\"rows\":24,\"cols\":80}",
                stub.requests[0],
            )
        }
    }

    @Test
    fun newSessionForwardsEveryArgument() {
        StubServer(
            listOf(listOf("{\"id\":1,\"ok\":true,\"session\":\"s1\",\"pid\":9}")),
        ).use { stub ->
            DaemonClient("127.0.0.1", stub.port).newSession(
                program = "/usr/bin/fish",
                args = listOf("-l"),
                cwd = "/tmp",
                rows = 33,
                cols = 100,
                env = mapOf("BSSH_T" to "x"),
            )
            assertEquals(
                "{\"id\":1,\"type\":\"session.new\",\"program\":\"/usr/bin/fish\"," +
                    "\"args\":[\"-l\"],\"cwd\":\"/tmp\",\"env\":{\"BSSH_T\":\"x\"}," +
                    "\"rows\":33,\"cols\":100}",
                stub.requests[0],
            )
        }
    }

    @Test
    fun listParsesEverySession() {
        StubServer(
            listOf(
                listOf(
                    "{\"id\":1,\"ok\":true,\"sessions\":[" +
                        "{\"id\":\"s1\",\"pid\":4242,\"program\":\"/usr/bin/fish\"," +
                        "\"cwd\":\"/home/kevin\",\"rows\":24,\"cols\":80,\"alive\":true}," +
                        "{\"id\":\"s2\",\"pid\":7,\"program\":\"/bin/bash\"," +
                        "\"cwd\":\"/tmp\",\"rows\":33,\"cols\":100,\"alive\":false}]}",
                ),
            ),
        ).use { stub ->
            val sessions = DaemonClient("127.0.0.1", stub.port).list()
            assertEquals(2, sessions.size)
            assertEquals(SessionInfo("s1", 4242L, "/usr/bin/fish", "/home/kevin", 24, 80, true), sessions[0])
            assertEquals(SessionInfo("s2", 7L, "/bin/bash", "/tmp", 33, 100, false), sessions[1])
            assertEquals("{\"id\":1,\"type\":\"session.list\"}", stub.requests[0])
        }
    }

    @Test
    fun listSendsTheDeviceToken() {
        StubServer(listOf(listOf("{\"id\":1,\"ok\":true,\"sessions\":[]}"))).use { stub ->
            DaemonClient("127.0.0.1", stub.port, token = "ab").list()
            assertEquals(
                "{\"token\":\"ab\",\"id\":1,\"type\":\"session.list\"}",
                stub.requests[0],
            )
        }
    }

    @Test
    fun attachSendsTheDeviceToken() {
        StubServer(listOf(listOf("{\"id\":1,\"ok\":true}"))).use { stub ->
            val ended = CountDownLatch(1)
            DaemonClient("127.0.0.1", stub.port, token = "ab").attach(
                session = "s1",
                client = "c1",
                since = 0,
                onEvent = {},
                onEnd = { ended.countDown() },
            )
            assertTrue(ended.await(5, TimeUnit.SECONDS))
            assertTrue(stub.requests[0].startsWith("{\"token\":\"ab\",\"id\":1,"))
        }
    }

    @Test
    fun daemonErrorBecomesDaemonException() {
        StubServer(
            listOf(
                listOf(
                    "{\"id\":1,\"ok\":false,\"error\":\"unknown_session\"," +
                        "\"message\":\"no session s9\"}",
                ),
            ),
        ).use { stub ->
            val client = DaemonClient("127.0.0.1", stub.port)
            try {
                client.sendInput("s9", "c1", 1, byteArrayOf(0x68))
                throw AssertionError("expected DaemonException")
            } catch (e: DaemonException) {
                assertEquals("unknown_session", e.code)
                assertEquals("no session s9", e.message)
            }
        }
    }

    @Test
    fun sendInputReturnsAppliedSeq() {
        StubServer(listOf(listOf("{\"id\":1,\"ok\":true,\"applied\":3}"))).use { stub ->
            val applied = DaemonClient("127.0.0.1", stub.port)
                .sendInput("s1", "c1", 2, byteArrayOf(0x68, 0x69))
            assertEquals(3L, applied)
            assertEquals(
                "{\"id\":1,\"type\":\"session.input\",\"session\":\"s1\",\"client\":\"c1\"," +
                    "\"seq\":2,\"data\":\"aGk=\"}",
                stub.requests[0],
            )
        }
    }

    @Test
    fun resizeAndCloseSendTheirFrames() {
        StubServer(
            listOf(
                listOf("{\"id\":1,\"ok\":true}"),
                listOf("{\"id\":1,\"ok\":true}"),
            ),
        ).use { stub ->
            val client = DaemonClient("127.0.0.1", stub.port)
            client.resize("s1", 33, 100)
            client.closeSession("s1", kill = true)
            assertEquals(
                "{\"id\":1,\"type\":\"session.resize\",\"session\":\"s1\",\"rows\":33,\"cols\":100}",
                stub.requests[0],
            )
            assertEquals(
                "{\"id\":1,\"type\":\"session.close\",\"session\":\"s1\",\"kill\":true}",
                stub.requests[1],
            )
        }
    }

    @Test
    fun signalSendsItsFrame() {
        StubServer(listOf(listOf("{\"id\":1,\"ok\":true}"))).use { stub ->
            DaemonClient("127.0.0.1", stub.port).signal("s1", WireSignal.TERM)
            assertEquals(
                "{\"id\":1,\"type\":\"session.signal\",\"session\":\"s1\",\"signal\":\"TERM\"}",
                stub.requests[0],
            )
        }
    }

    @Test
    fun shutdownSendsItsFrame() {
        StubServer(listOf(listOf("{\"id\":1,\"ok\":true}"))).use { stub ->
            DaemonClient("127.0.0.1", stub.port).shutdown()
            assertEquals("{\"id\":1,\"type\":\"server.shutdown\"}", stub.requests[0])
        }
    }

    @Test
    fun attachSkipsTheAckAndStreamsEventsUntilExited() {
        StubServer(
            listOf(
                listOf(
                    "{\"id\":1,\"ok\":true}",
                    "{\"type\":\"replay\",\"session\":\"s1\",\"from_seq\":12,\"dropped\":3}",
                    "{\"type\":\"output\",\"session\":\"s1\",\"seq\":13,\"data\":\"aGVsbG8=\"}",
                    "{\"type\":\"exited\",\"session\":\"s1\",\"code\":0,\"signal\":null}",
                ),
            ),
        ).use { stub ->
            val events = CopyOnWriteArrayList<ServerEvent>()
            val ended = CountDownLatch(1)
            val endError = AtomicReference<Throwable?>()
            DaemonClient("127.0.0.1", stub.port).attach(
                session = "s1",
                client = "c1",
                since = 0,
                onEvent = { events.add(it) },
                onEnd = { error -> endError.set(error); ended.countDown() },
            )
            assertTrue(ended.await(5, TimeUnit.SECONDS))
            assertNull(endError.get())
            assertEquals(3, events.size)
            assertTrue(events[0] is ServerEvent.Replay)
            val output = events[1] as ServerEvent.Output
            assertEquals("hello", String(output.data, Charsets.UTF_8))
            assertEquals(13L, output.seq)
            assertTrue(events[2] is ServerEvent.Exited)
            assertEquals(
                "{\"id\":1,\"type\":\"session.attach\",\"session\":\"s1\",\"client\":\"c1\",\"since\":0}",
                stub.requests[0],
            )
        }
    }

    @Test
    fun attachReportsTheDaemonError() {
        StubServer(
            listOf(
                listOf(
                    "{\"id\":1,\"ok\":false,\"error\":\"unknown_session\"," +
                        "\"message\":\"no session s9\"}",
                ),
            ),
        ).use { stub ->
            val ended = CountDownLatch(1)
            val endError = AtomicReference<Throwable?>()
            DaemonClient("127.0.0.1", stub.port).attach(
                session = "s9",
                client = "c1",
                since = 0,
                onEvent = {},
                onEnd = { error -> endError.set(error); ended.countDown() },
            )
            assertTrue(ended.await(5, TimeUnit.SECONDS))
            val error = endError.get()
            assertTrue(error is DaemonException)
            assertEquals("unknown_session", (error as DaemonException).code)
        }
    }

    @Test
    fun attachEndsCleanlyOnEof() {
        StubServer(listOf(listOf("{\"id\":1,\"ok\":true}"))).use { stub ->
            val events = CopyOnWriteArrayList<ServerEvent>()
            val ended = CountDownLatch(1)
            val endError = AtomicReference<Throwable?>()
            DaemonClient("127.0.0.1", stub.port).attach(
                session = "s1",
                client = "c1",
                since = 0,
                onEvent = { events.add(it) },
                onEnd = { error -> endError.set(error); ended.countDown() },
            )
            assertTrue(ended.await(5, TimeUnit.SECONDS))
            assertNull(endError.get())
            assertEquals(0, events.size)
        }
    }

    @Test
    fun attachReportsMalformedEventLines() {
        StubServer(
            listOf(
                listOf(
                    "{\"id\":1,\"ok\":true}",
                    "{\"type\":\"output\",\"session\":\"s1\",\"seq\":13,\"data\":7}",
                ),
            ),
        ).use { stub ->
            val ended = CountDownLatch(1)
            val endError = AtomicReference<Throwable?>()
            DaemonClient("127.0.0.1", stub.port).attach(
                session = "s1",
                client = "c1",
                since = 0,
                onEvent = {},
                onEnd = { error -> endError.set(error); ended.countDown() },
            )
            assertTrue(ended.await(5, TimeUnit.SECONDS))
            assertTrue(endError.get() is IllegalArgumentException)
        }
    }

    @Test
    fun closeIsIdempotent() {
        val client = DaemonClient("127.0.0.1", 1)
        client.close()
        client.close()
    }

    @Test
    fun closedClientRefusesNewRequests() {
        val client = DaemonClient("127.0.0.1", 1)
        client.close()
        try {
            client.list()
            throw AssertionError("expected IOException")
        } catch (_: IOException) {
            // expected
        }
    }
}
