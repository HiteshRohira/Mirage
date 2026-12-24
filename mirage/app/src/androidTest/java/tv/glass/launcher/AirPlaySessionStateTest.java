package tv.glass.launcher;

import static androidx.test.platform.app.InstrumentationRegistry.getInstrumentation;
import static org.junit.Assert.*;
import android.content.Context;
import android.content.ContextWrapper;
import android.content.Intent;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import io.github.jqssun.airplay.service.AirPlayService;
import java.lang.reflect.Method;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

/** Session state for the callback orders UxPlay really produces. The service
 *  is driven directly, without a server, sender or network. */
@RunWith(AndroidJUnit4.class)
public class AirPlaySessionStateTest {
    private final AtomicInteger playerOpened = new AtomicInteger();
    private AirPlayService service;

    @Before public void create() throws Exception {
        Context recording = new ContextWrapper(getInstrumentation().getTargetContext()) {
            @Override public void startActivity(Intent intent) {
                if (AirPlayService.ACTION_SHOW_PLAYER.equals(intent.getAction())) playerOpened.incrementAndGet();
            }
        };
        Method attach = ContextWrapper.class.getDeclaredMethod("attachBaseContext", Context.class);
        attach.setAccessible(true);
        Exception[] failure = new Exception[1];
        getInstrumentation().runOnMainSync(() -> {
            try { service = new AirPlayService(); attach.invoke(service, recording); }
            catch (Exception e) { failure[0] = e; }
        });
        if (failure[0] != null) throw failure[0];
    }

    private int opened() {
        getInstrumentation().waitForIdleSync();
        return playerOpened.get();
    }

    /** conn_destroy reports the connection gone, then joins the mirror thread,
     *  whose last act is to report that mirroring stopped. */
    @Test public void phoneVanishingWhileMirroringLeavesNoSession() {
        service.onConnectionInit();
        service.onMirrorRunning(true);
        service.onVideoSize(1280, 720, 1280, 720);
        assertEquals("mirroring", service.sessionKind());
        service.onConnectionDestroy();
        service.onMirrorRunning(false);
        assertEquals("idle", service.sessionKind());
        assertFalse(service.getAudioOnly().getValue());
    }

    @Test public void soundMayContinueAfterMirroringStopsWhileConnected() {
        service.onConnectionInit();
        service.onMirrorRunning(true);
        service.onVideoSize(1280, 720, 1280, 720);
        service.onAudioFormat(8, 480, true);
        service.onMirrorRunning(false);
        assertEquals("audio", service.sessionKind());
        service.onConnectionDestroy();
        assertEquals("idle", service.sessionKind());
    }

    /** Back out of music, then mirror from the same (still connected) phone. */
    @Test public void mirroringOpensThePlayerAfterMusicWasDismissed() {
        service.onConnectionInit();
        service.onAudioFormat(8, 480, false);
        assertEquals(1, opened());
        service.onAudioFormat(8, 480, false);
        assertEquals("music does not reopen a dismissed player", 1, opened());
        service.onMirrorRunning(true);
        assertEquals("mirroring needs the screen", 2, opened());
    }

    /** A second device takes over before the first connection is gone, so the
     *  connection count never returns to zero. */
    @Test public void takeoverByAnotherDeviceOpensThePlayer() {
        service.onConnectionInit();
        service.onMirrorRunning(true);
        service.onVideoSize(1280, 720, 1280, 720);
        assertEquals(1, opened());
        service.onConnectionInit();
        service.onConnectionDestroy();
        service.onMirrorRunning(false);
        service.onMirrorRunning(true);
        assertEquals(2, opened());
    }
}
