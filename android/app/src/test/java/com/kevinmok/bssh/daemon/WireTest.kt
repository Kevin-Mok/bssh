package com.kevinmok.bssh.daemon

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The frames are fixed by the phase 1 wire contract, so these tests compare
 * full lines rather than pieces. Any change in field order or shape is a
 * protocol change and must show up here.
 */
class WireTest {

    @Test
    fun requestNewEncodesEveryField() {
        val line = requestNew(
            program = "/usr/bin/fish",
            args = listOf("-l"),
            cwd = "/home/kevin",
            rows = 24,
            cols = 80,
            env = mapOf("A" to "b"),
        )
        assertEquals(
            "{\"id\":1,\"type\":\"session.new\",\"program\":\"/usr/bin/fish\"," +
                "\"args\":[\"-l\"],\"cwd\":\"/home/kevin\",\"env\":{\"A\":\"b\"}," +
                "\"rows\":24,\"cols\":80}",
            line,
        )
    }

    @Test
    fun requestNewDefaultsToEmptyValues() {
        assertEquals(
            "{\"id\":1,\"type\":\"session.new\",\"program\":\"\",\"args\":[]," +
                "\"cwd\":\"\",\"env\":{},\"rows\":24,\"cols\":80}",
            requestNew(),
        )
    }

    @Test
    fun requestInputUsesStandardBase64() {
        val line = requestInput(
            session = "s1",
            client = "c1",
            seq = 1,
            data = byteArrayOf(0x00, 0x0a, 0x1b, 0xff.toByte()),
        )
        assertEquals(
            "{\"id\":1,\"type\":\"session.input\",\"session\":\"s1\",\"client\":\"c1\"," +
                "\"seq\":1,\"data\":\"AAob/w==\"}",
            line,
        )
    }

    @Test
    fun requestListIsExact() {
        assertEquals("{\"id\":1,\"type\":\"session.list\"}", requestList())
    }

    @Test
    fun requestResizeIsExact() {
        assertEquals(
            "{\"id\":1,\"type\":\"session.resize\",\"session\":\"s1\",\"rows\":33,\"cols\":100}",
            requestResize("s1", 33, 100),
        )
    }

    @Test
    fun requestSignalCarriesTheWireName() {
        assertEquals(
            "{\"id\":1,\"type\":\"session.signal\",\"session\":\"s1\",\"signal\":\"INT\"}",
            requestSignal("s1", WireSignal.INT),
        )
        assertEquals(
            "{\"id\":1,\"type\":\"session.signal\",\"session\":\"s1\",\"signal\":\"KILL\"}",
            requestSignal("s1", WireSignal.KILL),
        )
    }

    @Test
    fun requestAttachIsExact() {
        assertEquals(
            "{\"id\":1,\"type\":\"session.attach\",\"session\":\"s1\",\"client\":\"c1\",\"since\":0}",
            requestAttach("s1", "c1", 0),
        )
    }

    @Test
    fun requestDetachIsExact() {
        assertEquals(
            "{\"id\":1,\"type\":\"session.detach\",\"session\":\"s1\"}",
            requestDetach("s1"),
        )
    }

    @Test
    fun requestCloseIsExact() {
        assertEquals(
            "{\"id\":1,\"type\":\"session.close\",\"session\":\"s1\",\"kill\":false}",
            requestClose("s1", kill = false),
        )
        assertEquals(
            "{\"id\":1,\"type\":\"session.close\",\"session\":\"s1\",\"kill\":true}",
            requestClose("s1", kill = true),
        )
    }

    @Test
    fun requestShutdownIsExact() {
        assertEquals("{\"id\":1,\"type\":\"server.shutdown\"}", requestShutdown())
    }

    @Test
    fun requestEscapesStringsAndKeepsUtf8() {
        val line = requestNew(program = "/tmp/a\"b\\c\td\ne", cwd = "/tmp/é")
        assertTrue(line.contains("\"program\":\"/tmp/a\\\"b\\\\c\\td\\ne\""))
        assertTrue(line.contains("\"cwd\":\"/tmp/é\""))
    }

    @Test
    fun parseResponseReadsNewSession() {
        val response = parseResponse("{\"id\":1,\"ok\":true,\"session\":\"s1\",\"pid\":4242}")
        assertEquals(1L, response.id)
        assertTrue(response.ok)
        assertEquals("s1", response.session)
        assertEquals(4242L, response.pid)
        assertNull(response.sessions)
        assertNull(response.error)
    }

    @Test
    fun parseResponseReadsSessionList() {
        val response = parseResponse(
            "{\"id\":5,\"ok\":true,\"sessions\":[" +
                "{\"id\":\"s1\",\"pid\":4242,\"program\":\"/usr/bin/fish\"," +
                "\"cwd\":\"/home/kevin\",\"rows\":24,\"cols\":80,\"alive\":true}," +
                "{\"id\":\"s2\",\"pid\":7,\"program\":\"/bin/bash\"," +
                "\"cwd\":\"/tmp\",\"rows\":33,\"cols\":100,\"alive\":false}]}",
        )
        val sessions = response.sessions!!
        assertEquals(2, sessions.size)
        assertEquals(SessionInfo("s1", 4242L, "/usr/bin/fish", "/home/kevin", 24, 80, true), sessions[0])
        assertEquals(SessionInfo("s2", 7L, "/bin/bash", "/tmp", 33, 100, false), sessions[1])
    }

    @Test
    fun parseResponseReadsAppliedCount() {
        val response = parseResponse("{\"id\":2,\"ok\":true,\"applied\":3}")
        assertEquals(3L, response.applied)
    }

    @Test
    fun parseResponseReadsError() {
        val response = parseResponse(
            "{\"id\":7,\"ok\":false,\"error\":\"unknown_session\",\"message\":\"no session s9\"}",
        )
        assertFalse(response.ok)
        assertEquals("unknown_session", response.error)
        assertEquals("no session s9", response.message)
    }

    @Test(expected = IllegalArgumentException::class)
    fun parseResponseRequiresId() {
        parseResponse("{\"ok\":true}")
    }

    @Test(expected = IllegalArgumentException::class)
    fun parseResponseRequiresOk() {
        parseResponse("{\"id\":1}")
    }

    @Test
    fun parseEventReadsOutput() {
        val event = parseEvent("{\"type\":\"output\",\"session\":\"s1\",\"seq\":13,\"data\":\"aGVsbG8=\"}")
        assertTrue(event is ServerEvent.Output)
        val output = event as ServerEvent.Output
        assertEquals("s1", output.session)
        assertEquals(13L, output.seq)
        assertEquals("hello", String(output.data, Charsets.UTF_8))
    }

    @Test
    fun parseEventReadsReplay() {
        val event = parseEvent("{\"type\":\"replay\",\"session\":\"s1\",\"from_seq\":12,\"dropped\":3}")
        assertTrue(event is ServerEvent.Replay)
        val replay = event as ServerEvent.Replay
        assertEquals("s1", replay.session)
        assertEquals(12L, replay.fromSeq)
        assertEquals(3L, replay.dropped)
    }

    @Test
    fun parseEventReadsExited() {
        val event = parseEvent("{\"type\":\"exited\",\"session\":\"s1\",\"code\":0,\"signal\":null}")
        assertTrue(event is ServerEvent.Exited)
        val exited = event as ServerEvent.Exited
        assertEquals("s1", exited.session)
        assertEquals(0, exited.code)
        assertNull(exited.signal)
    }

    @Test
    fun parseEventReadsSignaledExit() {
        val event = parseEvent("{\"type\":\"exited\",\"session\":\"s1\",\"code\":null,\"signal\":15}")
        val exited = event as ServerEvent.Exited
        assertNull(exited.code)
        assertEquals(15, exited.signal)
    }

    @Test
    fun parseEventReturnsNullForAResponseLine() {
        assertNull(parseEvent("{\"id\":1,\"ok\":true}"))
        assertNull(parseEvent("{\"type\":\"unknown\"}"))
    }

    @Test
    fun parseEventRejectsWrongFieldTypes() {
        try {
            parseEvent("{\"type\":\"output\",\"session\":\"s1\",\"seq\":13,\"data\":7}")
            throw AssertionError("expected IllegalArgumentException")
        } catch (_: IllegalArgumentException) {
            // expected
        }
    }
}
