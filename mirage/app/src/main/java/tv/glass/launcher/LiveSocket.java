package tv.glass.launcher;

import java.io.ByteArrayOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Base64;

/** The little of WebSocket (RFC 6455) the phone remote needs: short text
 *  messages, one frame each. Anything else ends the connection. */
final class LiveSocket {
    private static final int TEXT = 1, CLOSE = 8, PING = 9, PONG = 10;
    private static final int MAX_MESSAGE = 2048;

    private final InputStream in;
    private final OutputStream out;

    LiveSocket(InputStream in, OutputStream out) { this.in = in; this.out = out; }

    /** The Sec-WebSocket-Accept value that answers a browser's key. */
    static String accept(String key) {
        try {
            byte[] hash = MessageDigest.getInstance("SHA-1").digest(
                    (key + "258EAFA5-E914-47DA-95CA-C5AB0DC85B11").getBytes(StandardCharsets.US_ASCII));
            return Base64.getEncoder().encodeToString(hash);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    /** The next message, or null once the phone has closed. */
    String read() throws IOException {
        while (true) {
            int first = in.read();
            if (first < 0) return null;
            int second = next(), size = second & 0x7f, type = first & 0x0f;
            // Whole, unextended and masked, as every browser sends them.
            if ((first & 0xf0) != 0x80 || (second & 0x80) == 0) throw new IOException("Unsupported frame");
            if (size == 126) size = next() << 8 | next();
            else if (size == 127) size = Integer.MAX_VALUE;
            if (size > (type == TEXT ? MAX_MESSAGE : 125)) throw new IOException("Message too long");
            byte[] mask = fill(new byte[4]), data = fill(new byte[size]);
            for (int i = 0; i < size; i++) data[i] ^= mask[i & 3];
            switch (type) {
                case TEXT: return new String(data, StandardCharsets.UTF_8);
                case PING: write(PONG, data); break;
                case PONG: break;
                case CLOSE: write(CLOSE, new byte[0]); return null;
                default: throw new IOException("Unsupported frame");
            }
        }
    }

    void write(String message) throws IOException { write(TEXT, message.getBytes(StandardCharsets.UTF_8)); }

    private void write(int type, byte[] data) throws IOException {
        ByteArrayOutputStream frame = new ByteArrayOutputStream(data.length + 4);
        frame.write(0x80 | type);
        if (data.length < 126) frame.write(data.length);
        else if (data.length < 65536) { frame.write(126); frame.write(data.length >> 8); frame.write(data.length); }
        else throw new IOException("Message too long");
        frame.write(data, 0, data.length);
        out.write(frame.toByteArray());   // one write, one packet
        out.flush();
    }

    private int next() throws IOException {
        int b = in.read();
        if (b < 0) throw new EOFException();
        return b;
    }

    private byte[] fill(byte[] data) throws IOException {
        for (int at = 0; at < data.length; ) {
            int n = in.read(data, at, data.length - at);
            if (n < 0) throw new EOFException();
            at += n;
        }
        return data;
    }
}
