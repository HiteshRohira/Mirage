package tv.glass.launcher;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.net.InetAddress;
import org.junit.Test;

public class PhoneRemotePathsTest {
    private static final String PORT = ":" + GlassRemoteServer.PORT;

    @Test public void hostMustBeOneOfTheTvsAddresses() throws Exception {
        InetAddress local = InetAddress.getByName("192.0.2.7");
        assertTrue(GlassRemoteServer.allowedHost("192.0.2.7" + PORT, local));
        assertTrue(GlassRemoteServer.allowedHost("localhost" + PORT, local));
        assertTrue(GlassRemoteServer.allowedHost("[::1]" + PORT, local));
        assertFalse("another machine", GlassRemoteServer.allowedHost("192.0.2.8" + PORT, local));
        assertFalse("wrong port", GlassRemoteServer.allowedHost("192.0.2.7:80", local));
        assertFalse("no port", GlassRemoteServer.allowedHost("192.0.2.7", local));
        assertFalse("a name that points here", GlassRemoteServer.allowedHost("evil.example" + PORT, local));
        assertFalse(GlassRemoteServer.allowedHost("192.0.2.7.evil.example" + PORT, local));
        assertFalse(GlassRemoteServer.allowedHost("", local));
        assertFalse("unbound", GlassRemoteServer.allowedHost("0.0.0.0" + PORT, InetAddress.getByName("0.0.0.0")));
        assertFalse(GlassRemoteServer.allowedHost("192.0.2.7" + PORT, null));
    }

    @Test public void injectorRunsOnlyItsThreeActions() {
        assertArrayEquals(new String[] {"activity", "start", "-n",
                "tv.mirage.launcher/tv.glass.launcher.ControlCenterActivity", "-f", "0x30000000"},
                KeyInjector.systemCommand("c tv.mirage.launcher"));
        assertArrayEquals(new String[] {"input_method", "ime", "enable", "a.b/.C$D"}, KeyInjector.systemCommand("e a.b/.C$D"));
        assertArrayEquals(new String[] {"input_method", "ime", "set", "a.b/.C"}, KeyInjector.systemCommand("s a.b/.C"));
        for (String no : new String[] {"", "c", "c ", "c x", "c a.b/c.D", "c a.b -W", "c a.b;id", "s a.b", "s a.b/c d",
                "s --user 0", "x a.b", "k 4", "q", "cc a.b", "e a.b/.C\nq"})
            assertNull(no, KeyInjector.systemCommand(no));
    }

    @Test public void onlyAnUntouchedOldEnoughFileIsReused() {
        FileStamp a = new FileStamp(1, 2, 3, 10_000, 5);
        assertTrue(a.same(new FileStamp(1, 2, 3, 10_000, 5)));
        assertFalse(a.same(null));
        assertFalse(a.same(new FileStamp(1, 9, 3, 10_000, 5)));
        assertFalse(a.same(new FileStamp(1, 2, 9, 10_000, 5)));
        assertFalse(a.same(new FileStamp(1, 2, 3, 10_001, 5)));
        assertFalse(a.same(new FileStamp(1, 2, 3, 10_000, 6)));
        assertFalse(a.settled(10_000 + FileStamp.SETTLE_MS));
        assertTrue(a.settled(10_001 + FileStamp.SETTLE_MS));
        assertFalse("clock behind the file", a.settled(0));
    }
}
