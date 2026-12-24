package tv.glass.launcher;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Every button the phone page can show is one the TV will press. */
public class RemoteButtonsTest {
    @Test public void everyPhoneButton_isAcceptedByTheServerAndTheInjector() throws Exception {
        String js = new String(Files.readAllBytes(new File("src/main/assets/remote/app.js").toPath()), StandardCharsets.UTF_8);
        String table = js.substring(js.indexOf("const BUTTONS={"), js.indexOf("const DEFAULT_LAYOUT"));
        Matcher m = Pattern.compile("^  (\\w+):\\[", Pattern.MULTILINE).matcher(table);
        int count = 0;
        while (m.find()) {
            Integer code = GlassRemoteServer.KEYS.get(m.group(1));
            assertNotNull("the server knows " + m.group(1), code);
            assertTrue("the injector allows " + m.group(1), code == GlassRemoteServer.CONTROL_CENTER || KeyInjector.allowedKey(code));
            count++;
        }
        assertEquals(12, count);
    }
}
