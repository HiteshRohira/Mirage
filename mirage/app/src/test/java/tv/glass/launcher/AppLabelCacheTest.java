package tv.glass.launcher;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public class AppLabelCacheTest {
    private static final String ENV = "build/1 en-US";
    @Rule public final TemporaryFolder folder = new TemporaryFolder();
    private File dir;

    @Before public void setUp() { dir = folder.getRoot(); }

    private static String name(AppLabelCache c, String pkg, String apk) { return c.get(pkg, "Main", apk, 0, 1, 2); }
    private static AppLabelCache.Entry entry(String apk, String label) { return new AppLabelCache.Entry("Main", apk, 0, 1, 2, label); }

    private AppLabelCache saved() {
        AppLabelCache c = new AppLabelCache(dir);
        c.begin(ENV);
        c.put("a", entry("/a1", "Ünïcode 電視"));
        c.put("b", entry("/b1", ""));
        c.end();
        return c;
    }

    @Test public void namesSurviveARestart() {
        saved();
        AppLabelCache next = new AppLabelCache(dir);
        next.begin(ENV);
        assertEquals("Ünïcode 電視", name(next, "a", "/a1"));
        assertEquals("", name(next, "b", "/b1"));
        assertNull(name(next, "c", "/c1"));
    }

    @Test public void anythingThatDecidesTheNameInvalidatesIt() {
        AppLabelCache c = saved();
        c.begin(ENV);
        assertNull("updated app", name(c, "a", "/a2"));
        assertNull("other activity", c.get("a", "Other", "/a1", 0, 1, 2));
        assertNull(c.get("a", "Main", "/a1", 9, 1, 2));
        assertNull(c.get("a", "Main", "/a1", 0, 9, 2));
        assertNull(c.get("a", "Main", "/a1", 0, 1, 9));
        c.begin("build/1 de-DE");
        assertNull("other language", name(c, "a", "/a1"));
        AppLabelCache updated = new AppLabelCache(dir);
        updated.begin("build/2 en-US");
        assertNull("system update", name(updated, "a", "/a1"));
    }

    @Test public void uninstalledAppsAreForgotten() {
        AppLabelCache c = saved();
        c.begin(ENV);
        name(c, "a", "/a1");
        c.end();
        AppLabelCache next = new AppLabelCache(dir);
        next.begin(ENV);
        assertNull(name(next, "b", "/b1"));
        assertEquals("Ünïcode 電視", name(next, "a", "/a1"));
    }

    @Test public void damagedFilesAreIgnored() throws Exception {
        saved();
        File file = new File(dir, AppLabelCache.FILE_NAME);
        byte[] good = Files.readAllBytes(file.toPath());
        for (int length = 0; length < good.length; length++) {
            Files.write(file.toPath(), java.util.Arrays.copyOf(good, length));
            AppLabelCache c = new AppLabelCache(dir);
            c.begin(ENV);
            assertNull("cut at " + length, name(c, "a", "/a1"));
        }
        Files.write(file.toPath(), new String(good, StandardCharsets.UTF_8).replace("\n2\n", "\n-5\n").getBytes(StandardCharsets.UTF_8));
        AppLabelCache c = new AppLabelCache(dir);
        c.begin(ENV);
        assertNull(name(c, "a", "/a1"));
    }

    @Test public void aNameWithALineBreakIsNotStored() {
        AppLabelCache c = saved();
        c.begin(ENV);
        name(c, "a", "/a1");
        c.put("b", entry("/b1", "two\nlines"));
        c.end();
        AppLabelCache next = new AppLabelCache(dir);
        next.begin(ENV);
        assertNull(name(next, "b", "/b1"));
        assertEquals("Ünïcode 電視", name(next, "a", "/a1"));
        assertFalse(new File(dir, AppLabelCache.FILE_NAME + ".tmp").exists());
    }
}
