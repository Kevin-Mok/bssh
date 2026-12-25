package com.termux.terminal;

/**
 * A terminal session backed by a remote socket instead of a local PTY.
 * <p>
 * The upstream class of the same name starts a local pseudoterminal through its companion helper
 * class and copies bytes between that process and the emulator. BSSH keeps the upstream class name
 * because {@link com.termux.view.TerminalView} is hard-wired to
 * {@code com.termux.terminal.TerminalSession}, but replaces the process with a {@link Sink}:
 * terminal input leaves through the sink, and daemon output enters through
 * {@link #feed(byte[], int)}.
 * <p>
 * All emulator state is touched on the thread that calls {@link #feed(byte[], int)}; the sink fields
 * are volatile because {@link #setSink(Sink)} runs on the UI thread after the socket attaches.
 */
public class TerminalSession extends TerminalOutput {

    /** The remote end of the session, wired by the app after the daemon attach succeeds. */
    public interface Sink {
        /** Terminal input for the remote shell. The app base64s these bytes into {@code session.input}. */
        void sendInput(byte[] bytes);

        /** New terminal dimensions, forwarded to {@code session.resize}. */
        void sendResize(int columns, int rows);
    }

    private final TerminalSessionClient mClient;

    private TerminalEmulator mEmulator;

    private volatile Sink mSink;

    /** Buffer to translate code points into UTF-8 before writing them to the sink. */
    private final byte[] mUtf8InputBuffer = new byte[5];

    /**
     * @param client the callback interface receiving emulator events; may be {@code null} in tests.
     */
    public TerminalSession(int columns, int rows, int cellWidthPixels, int cellHeightPixels, TerminalSessionClient client) {
        mClient = client;
        mEmulator = new TerminalEmulator(this, columns, rows, cellWidthPixels, cellHeightPixels, null, client);
    }

    /** Called on the UI thread once the daemon attachment is live. */
    public void setSink(Sink sink) {
        mSink = sink;
    }

    /** Feed daemon output bytes into the emulator and notify the client that the screen changed. */
    public void feed(byte[] bytes, int length) {
        if (mEmulator == null || bytes == null || length <= 0) return;
        mEmulator.append(bytes, length);
        notifyScreenUpdate();
    }

    public TerminalEmulator getEmulator() {
        return mEmulator;
    }

    /** Reset emulator state and notify the client that the screen changed. */
    public void reset() {
        if (mEmulator == null) return;
        mEmulator.reset();
        notifyScreenUpdate();
    }

    /** Notify the {@link TerminalSessionClient} that the screen changed. */
    public void notifyScreenUpdate() {
        if (mClient != null) mClient.onTextChanged(this);
    }

    /** Inform the emulator of the new size and tell the remote shell through the sink. */
    public void updateSize(int columns, int rows, int cellWidthPixels, int cellHeightPixels) {
        if (mEmulator != null) {
            mEmulator.resize(columns, rows, cellWidthPixels, cellHeightPixels);
        }
        Sink sink = mSink;
        if (sink != null) sink.sendResize(columns, rows);
    }

    /** Write data to the remote shell process. */
    @Override
    public void write(byte[] data, int offset, int count) {
        if (data == null || count <= 0) return;
        Sink sink = mSink;
        if (sink == null) return;
        byte[] input = new byte[count];
        System.arraycopy(data, offset, input, 0, count);
        sink.sendInput(input);
    }

    /** Write the Unicode code point to the terminal encoded in UTF-8. */
    public void writeCodePoint(boolean prependEscape, int codePoint) {
        if (codePoint > 1114111 || (codePoint >= 0xD800 && codePoint <= 0xDFFF)) {
            // 1114111 (= 2**16 + 1024**2 - 1) is the highest code point, [0xD800,0xDFFF] is the surrogate range.
            throw new IllegalArgumentException("Invalid code point: " + codePoint);
        }

        int bufferPosition = 0;
        if (prependEscape) mUtf8InputBuffer[bufferPosition++] = 27;

        if (codePoint <= /* 7 bits */0b1111111) {
            mUtf8InputBuffer[bufferPosition++] = (byte) codePoint;
        } else if (codePoint <= /* 11 bits */0b11111111111) {
            /* 110xxxxx leading byte with leading 5 bits */
            mUtf8InputBuffer[bufferPosition++] = (byte) (0b11000000 | (codePoint >> 6));
            /* 10xxxxxx continuation byte with following 6 bits */
            mUtf8InputBuffer[bufferPosition++] = (byte) (0b10000000 | (codePoint & 0b111111));
        } else if (codePoint <= /* 16 bits */0b1111111111111111) {
            /* 1110xxxx leading byte with leading 4 bits */
            mUtf8InputBuffer[bufferPosition++] = (byte) (0b11100000 | (codePoint >> 12));
            /* 10xxxxxx continuation byte with following 6 bits */
            mUtf8InputBuffer[bufferPosition++] = (byte) (0b10000000 | ((codePoint >> 6) & 0b111111));
            /* 10xxxxxx continuation byte with following 6 bits */
            mUtf8InputBuffer[bufferPosition++] = (byte) (0b10000000 | (codePoint & 0b111111));
        } else { /* We have checked codePoint <= 1114111 above, so we have max 21 bits = 0b111111111111111111111 */
            /* 11110xxx leading byte with leading 3 bits */
            mUtf8InputBuffer[bufferPosition++] = (byte) (0b11110000 | (codePoint >> 18));
            /* 10xxxxxx continuation byte with following 6 bits */
            mUtf8InputBuffer[bufferPosition++] = (byte) (0b10000000 | ((codePoint >> 12) & 0b111111));
            /* 10xxxxxx continuation byte with following 6 bits */
            mUtf8InputBuffer[bufferPosition++] = (byte) (0b10000000 | ((codePoint >> 6) & 0b111111));
            /* 10xxxxxx continuation byte with following 6 bits */
            mUtf8InputBuffer[bufferPosition++] = (byte) (0b10000000 | (codePoint & 0b111111));
        }
        write(mUtf8InputBuffer, 0, bufferPosition);
    }

    @Override
    public void titleChanged(String oldTitle, String newTitle) {
        if (mClient != null) mClient.onTitleChanged(this);
    }

    @Override
    public void onCopyTextToClipboard(String text) {
        if (mClient != null) mClient.onCopyTextToClipboard(this, text);
    }

    @Override
    public void onPasteTextFromClipboard() {
        if (mClient != null) mClient.onPasteTextFromClipboard(this);
    }

    @Override
    public void onBell() {
        if (mClient != null) mClient.onBell(this);
    }

    @Override
    public void onColorsChanged() {
        if (mClient != null) mClient.onColorsChanged(this);
    }

}
