package tv.glass.launcher;

import static androidx.test.platform.app.InstrumentationRegistry.getInstrumentation;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertTrue;

import androidx.test.ext.junit.runners.AndroidJUnit4;

import io.github.jqssun.airplay.bridge.NativeBridge;
import io.github.jqssun.airplay.bridge.RaopCallbackHandler;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.io.File;
import java.io.InputStream;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/** Casts videos to the real native receiver over loopback, the way senders do. */
@RunWith(AndroidJUnit4.class)
public class AirPlayVideoRequestTest {
    private static final String SESSION_1 = "11111111-1111-4111-8111-111111111111";
    private static final String SESSION_2 = "22222222-2222-4222-8222-222222222222";
    private final NativeBridge bridge = NativeBridge.INSTANCE;
    private final List<String> played = new CopyOnWriteArrayList<>();
    private File identity;
    private long handle;
    private int port;

    @Before public void start() throws Exception {
        identity = new File(getInstrumentation().getTargetContext().getCacheDir(), "video-qa-" + System.nanoTime() + ".pem");
        RaopCallbackHandler callbacks = new NativeBridgeSmokeTest.Callbacks() {
            @Override public void onVideoPlay(String location, float start) {
                played.add(location);
                // ready to play: the receiver answers /play once it knows
                bridge.nativeUpdatePlaybackInfo(handle, 0, 60, 1, true, false);
            }
        };
        handle = bridge.nativeInit(callbacks, new byte[] {2, 0, 0, 0, 0, 1}, "Mirage QA", identity.getAbsolutePath(), true, false);
        assertNotEquals(0, handle);
        bridge.nativeSetHlsEnabled(handle, true);
        try (ServerSocket reserve = new ServerSocket(0)) { port = reserve.getLocalPort(); }
        assertEquals(port, bridge.nativeStart(handle, port));
    }

    @After public void stop() {
        bridge.nativeStop(handle);
        bridge.nativeDestroy(handle);
        identity.delete(); // only this test's key
    }

    @Test public void secondVideoOfASessionIsNotTheFirstAgain() throws Exception {
        try (Socket phone = dial()) {
            assertEquals(200, play(phone, SESSION_1, "http://192.0.2.1/first.mp4"));
            assertEquals(200, play(phone, SESSION_1, "http://192.0.2.1/second.mp4"));
        }
        assertEquals(java.util.Arrays.asList("http://192.0.2.1/first.mp4", "http://192.0.2.1/second.mp4"), played);
    }

    @Test public void newSenderReplacesTheReverseChannelOfOneThatVanished() throws Exception {
        try (Socket vanished = dial(); Socket phone = dial()) {
            assertEquals(101, reverse(vanished, SESSION_1));
            assertEquals(101, reverse(phone, SESSION_2));
            vanished.setSoTimeout(5000);
            assertEquals("the old channel is closed", -1, vanished.getInputStream().read());
        }
    }

    @Test public void oneSenderCannotOpenTwoReverseChannels() throws Exception {
        try (Socket first = dial(); Socket second = dial()) {
            assertEquals(101, reverse(first, SESSION_1));
            assertEquals(200, reverse(second, SESSION_1));
        }
    }

    private Socket dial() throws Exception {
        Socket socket = new Socket("127.0.0.1", port);
        socket.setSoTimeout(15000);
        return socket;
    }

    private static int reverse(Socket socket, String session) throws Exception {
        return request(socket, "POST /reverse HTTP/1.1\r\nUpgrade: PTTH/1.0\r\nConnection: Upgrade\r\n"
                + "X-Apple-Purpose: event\r\nX-Apple-Session-ID: " + session + "\r\nContent-Length: 0\r\n\r\n");
    }

    private static int play(Socket socket, String session, String url) throws Exception {
        String body = "Content-Location: " + url + "\nStart-Position: 0\n";
        return request(socket, "POST /play HTTP/1.1\r\nX-Apple-Session-ID: " + session
                + "\r\nContent-Type: text/parameters\r\nContent-Length: " + body.length() + "\r\n\r\n" + body);
    }

    private static int request(Socket socket, String text) throws Exception {
        socket.getOutputStream().write(text.getBytes(StandardCharsets.US_ASCII));
        InputStream in = socket.getInputStream();
        StringBuilder head = new StringBuilder();
        while (head.indexOf("\r\n\r\n") < 0) {
            int b = in.read();
            assertTrue("answer to " + text.split("\r\n")[0] + ": " + head, b >= 0);
            head.append((char) b);
        }
        return Integer.parseInt(head.toString().split(" ")[1]);
    }
}
