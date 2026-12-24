package tv.glass.launcher;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import org.junit.Test;

public class LiveSocketTest {
    private final ByteArrayOutputStream sent = new ByteArrayOutputStream();

    /** One frame as a browser sends it. */
    private static byte[] frame(int first, byte[] data) {
        ByteArrayOutputStream f = new ByteArrayOutputStream();
        f.write(first);
        if (data.length < 126) f.write(0x80 | data.length);
        else { f.write(0x80 | 126); f.write(data.length >> 8); f.write(data.length); }
        byte[] mask = {1, (byte) 200, 3, 77};
        f.write(mask, 0, 4);
        for (int i = 0; i < data.length; i++) f.write(data[i] ^ mask[i & 3]);
        return f.toByteArray();
    }
    private static byte[] text(String s) { return frame(0x81, s.getBytes(StandardCharsets.UTF_8)); }
    private LiveSocket reading(byte[]... frames) {
        ByteArrayOutputStream all = new ByteArrayOutputStream();
        for (byte[] f : frames) all.write(f, 0, f.length);
        return new LiveSocket(new ByteArrayInputStream(all.toByteArray()), sent);
    }

    @Test public void answersTheBrowsersKey() {
        assertEquals("s3pPLMBiTxaQ9kYGzzhZRbK+xOo=", LiveSocket.accept("dGhlIHNhbXBsZSBub25jZQ=="));   // RFC 6455
    }

    @Test public void readsMessagesInOrderUntilClosed() throws Exception {
        String longer = new String(new char[700]).replace("\0", "é");
        LiveSocket s = reading(text("{\"key\":\"up\"}"), text(longer), frame(0x89, new byte[] {9, 8}), text("b"), frame(0x88, new byte[0]));
        assertEquals("{\"key\":\"up\"}", s.read());
        assertEquals(longer, s.read());
        assertEquals("b", s.read());
        assertArrayEquals("ping answered", new byte[] {(byte) 0x8a, 2, 9, 8}, sent.toByteArray());
        assertNull(s.read());
        assertNull("connection gone", reading().read());
    }

    @Test public void refusesAnythingElse() {
        byte[] unmasked = {(byte) 0x81, 1, 'a'};
        assertThrows(IOException.class, () -> reading(unmasked).read());
        assertThrows("fragment", IOException.class, () -> reading(frame(0x01, new byte[1])).read());
        assertThrows("compressed", IOException.class, () -> reading(frame(0xc1, new byte[1])).read());
        assertThrows("binary", IOException.class, () -> reading(frame(0x82, new byte[1])).read());
        assertThrows("too long", IOException.class, () -> reading(frame(0x81, new byte[2049])).read());
        assertThrows("far too long", IOException.class, () -> reading(new byte[] {(byte) 0x81, (byte) 0xff, 127, 0, 0, 0, 0, 0, 0, 0}).read());
        byte[] whole = text("hello");
        for (int n = 1; n < whole.length; n++) {
            byte[] cut = Arrays.copyOf(whole, n);
            assertThrows("cut at " + n, EOFException.class, () -> reading(cut).read());
        }
    }

    @Test public void writesWholeFrames() throws Exception {
        LiveSocket s = reading();
        s.write("ok");
        assertArrayEquals(new byte[] {(byte) 0x81, 2, 'o', 'k'}, sent.toByteArray());
        sent.reset();
        s.write(new String(new char[300]).replace('\0', 'x'));
        byte[] b = sent.toByteArray();
        assertEquals(304, b.length);
        assertEquals(126, b[1]);
        assertEquals(300, (b[2] & 0xff) << 8 | b[3] & 0xff);
    }

    @Test public void thePageCarriesItsOwnStyleAndScript() throws Exception {
        java.io.File dir = new java.io.File("src/main/assets/remote");
        String[] f = new String[3];
        int i = 0;
        for (String n : new String[] {"index.html", "style.css", "app.js"})
            f[i++] = new String(java.nio.file.Files.readAllBytes(new java.io.File(dir, n).toPath()), StandardCharsets.UTF_8);
        GlassRemoteServer.Page page = new GlassRemoteServer.Page(f[0], f[1], f[2]);
        assertEquals(-1, page.html.indexOf("href=\"/style.css\""));
        assertEquals(-1, page.html.indexOf("src=\"/app.js\""));
        assertEquals("one place for the status", 2, page.html.split(java.util.regex.Pattern.quote(GlassRemoteServer.BOOT), -1).length);
        assertEquals(page.html.indexOf("<script>") + 8, page.html.indexOf(f[2]));
        // Phones keep the page and compare this to know when the TV has a newer one.
        assertEquals(12, page.id.length());
        assertEquals(page.id, new GlassRemoteServer.Page(f[0], f[1], f[2]).id);
        assertNotEquals(page.id, new GlassRemoteServer.Page(f[0], f[1], f[2] + " ").id);
    }
}
