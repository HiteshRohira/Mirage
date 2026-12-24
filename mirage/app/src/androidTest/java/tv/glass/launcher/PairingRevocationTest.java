package tv.glass.launcher;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.content.Context;
import android.content.ContextWrapper;
import android.util.AtomicFile;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import org.junit.Test;
import org.junit.runner.RunWith;

/** A remembered pairing must never outlive the file, whoever changes it. */
@RunWith(AndroidJUnit4.class)
public class PairingRevocationTest {
    @Test public void anotherProcessRevokesAtOnce() throws Exception {
        Context app = InstrumentationRegistry.getInstrumentation().getTargetContext();
        File dir = new File(app.getCacheDir(), "pairing-test-" + System.nanoTime());
        assertTrue(dir.mkdirs());
        Context context = new ContextWrapper(app) {
            @Override public File getNoBackupFilesDir() { return dir; }
        };
        String token = GlassRemoteAccess.update(context, b -> b.pair(GlassRemoteAccess.RANDOM, 1));
        File file = new File(dir, "phone-remote-access.json");
        assertTrue(file.setLastModified(System.currentTimeMillis() - 60_000));
        for (int i = 0; i < 3; i++) assertTrue(GlassRemoteAccess.load(context).isDevice(token));

        // What a caller does to its copy stays there.
        GlassRemoteAccess.load(context).devices.clear();
        assertTrue(GlassRemoteAccess.load(context).isDevice(token));

        // Written the way the other process writes it, unseen by this one.
        AtomicFile other = new AtomicFile(file);
        FileOutputStream out = other.startWrite();
        out.write("{\"revision\":9,\"pin\":\"123456\",\"devices\":[],\"installs\":[]}".getBytes(StandardCharsets.UTF_8));
        other.finishWrite(out);
        assertFalse(GlassRemoteAccess.load(context).isDevice(token));
    }
}
