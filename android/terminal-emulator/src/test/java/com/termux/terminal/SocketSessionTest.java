package com.termux.terminal;

import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/**
 * JVM tests for the socket-backed {@link TerminalSession} shim. No device, no JNI and no local PTY
 * is involved: the sink stands in for the daemon connection.
 */
public class SocketSessionTest {

    private static final class RecordingSink implements TerminalSession.Sink {
        final List<byte[]> inputs = new ArrayList<>();
        int resizeColumns = -1;
        int resizeRows = -1;

        @Override
        public void sendInput(byte[] bytes) {
            inputs.add(bytes.clone());
        }

        @Override
        public void sendResize(int columns, int rows) {
            resizeColumns = columns;
            resizeRows = rows;
        }
    }

    private static TerminalSession newSession() {
        return new TerminalSession(80, 24, 8, 16, null);
    }

    @Test
    public void writeReachesTheSinkByteForByte() {
        TerminalSession session = newSession();
        RecordingSink sink = new RecordingSink();
        session.setSink(sink);

        byte[] payload = {0x00, 0x1b, 0x7f, (byte) 0xff};
        session.write(payload, 0, payload.length);

        assertEquals(1, sink.inputs.size());
        assertArrayEquals(payload, sink.inputs.get(0));
    }

    @Test
    public void writeCodePointPrependsTheEscapeByte() {
        TerminalSession session = newSession();
        RecordingSink sink = new RecordingSink();
        session.setSink(sink);

        session.writeCodePoint(true, 'A');

        assertEquals(1, sink.inputs.size());
        assertArrayEquals(new byte[]{27, 65}, sink.inputs.get(0));
    }

    @Test
    public void writeCodePointEncodesUtf8() {
        TerminalSession session = newSession();
        RecordingSink sink = new RecordingSink();
        session.setSink(sink);

        session.writeCodePoint(false, 0x00e9);

        assertEquals(1, sink.inputs.size());
        assertArrayEquals(new byte[]{(byte) 0xc3, (byte) 0xa9}, sink.inputs.get(0));
    }

    @Test
    public void updateSizeForwardsAndResizesTheEmulator() {
        TerminalSession session = newSession();
        RecordingSink sink = new RecordingSink();
        session.setSink(sink);

        session.updateSize(40, 12, 10, 20);

        assertEquals(40, sink.resizeColumns);
        assertEquals(12, sink.resizeRows);
        assertEquals(40, session.getEmulator().mColumns);
        assertEquals(12, session.getEmulator().mRows);
    }

    @Test
    public void feedAppendsToTheEmulator() {
        TerminalSession session = newSession();

        byte[] output = "hi".getBytes(StandardCharsets.UTF_8);
        session.feed(output, output.length);

        assertTrue(session.getEmulator().getScreen().getTranscriptText().contains("hi"));
    }

    @Test
    public void inputBeforeTheSinkIsDropped() {
        TerminalSession session = newSession();
        session.write(new byte[]{'x'}, 0, 1);
        session.writeCodePoint(false, 'y');

        RecordingSink sink = new RecordingSink();
        session.setSink(sink);
        session.write(new byte[]{'z'}, 0, 1);

        assertEquals(1, sink.inputs.size());
        assertArrayEquals(new byte[]{'z'}, sink.inputs.get(0));
    }

}
