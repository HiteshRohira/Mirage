package tv.glass.launcher;

import android.content.Context;
import android.content.pm.ActivityInfo;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.os.Build;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;

/**
 * App names from the last scan, kept across restarts.
 *
 * <p>{@code ResolveInfo.loadLabel} opens the app's APK to read one string. For
 * every app on the TV that is most of a launcher scan, and it holds the
 * resource lock the first frame also needs.
 *
 * <p>A name is reused only while everything that decides it is unchanged: the
 * activity, the APK (its path changes with every update), the label resource
 * ids, the language and the system build. Names that could not be loaded are
 * never stored, so those apps are asked again on every scan as before.
 *
 * <p>Used by one scan at a time, on the app executor.
 */
final class AppLabelCache {
    static final String FILE_NAME = "applabels.cache";
    private static final String MAGIC = "MLB1";
    private static final int MAX_ENTRIES = 10_000;
    private static final int MAX_BYTES = 4 << 20;

    static final class Entry {
        final String activity, source, label;
        final int filterLabel, activityLabel, appLabel;
        Entry(String activity, String source, int filterLabel, int activityLabel, int appLabel, String label) {
            this.activity = activity; this.source = source; this.label = label;
            this.filterLabel = filterLabel; this.activityLabel = activityLabel; this.appLabel = appLabel;
        }
        boolean from(String activity, String source, int filterLabel, int activityLabel, int appLabel) {
            return this.filterLabel == filterLabel && this.activityLabel == activityLabel
                    && this.appLabel == appLabel && this.source.equals(source) && this.activity.equals(activity);
        }
    }

    private final File file;
    private String environment;
    /** By package: a scan lists each package once. */
    private Map<String, Entry> known = new HashMap<>();
    private Map<String, Entry> seen = new HashMap<>();
    private boolean dirty;

    AppLabelCache(File dir) { file = new File(dir, FILE_NAME); }

    /** Starts a scan. {@code environment}: one line with whatever changes
     *  every name at once. */
    void begin(String environment) {
        if (!environment.equals(this.environment)) {
            this.environment = environment;
            known = read(environment);
        }
        seen = new HashMap<>();
        dirty = false;
    }

    /** The app's name, or null if it has none that can be loaded. */
    String label(ResolveInfo ri, PackageManager pm) {
        ActivityInfo ai = ri.activityInfo;
        ApplicationInfo app = ai.applicationInfo;
        // A literal name needs no APK, and a borrowed one is not this APK's.
        boolean keep = app != null && app.sourceDir != null && ri.resolvePackageName == null
                && ri.nonLocalizedLabel == null && ai.nonLocalizedLabel == null && app.nonLocalizedLabel == null;
        if (keep) {
            String name = get(ai.packageName, ai.name, app.sourceDir, ri.labelRes, ai.labelRes, app.labelRes);
            if (name != null) return name;
        }
        CharSequence loaded;
        try { loaded = ri.loadLabel(pm); } catch (Throwable t) { loaded = null; }
        if (loaded == null) return null;
        String name = loaded.toString();
        if (keep) put(ai.packageName, new Entry(ai.name, app.sourceDir, ri.labelRes, ai.labelRes, app.labelRes, name));
        return name;
    }

    String get(String pkg, String activity, String source, int filterLabel, int activityLabel, int appLabel) {
        Entry e = known.get(pkg);
        if (e == null || !e.from(activity, source, filterLabel, activityLabel, appLabel)) return null;
        seen.put(pkg, e);
        return e.label;
    }

    void put(String pkg, Entry e) {
        // The file has one value per line.
        if ((pkg + e.activity + e.source + e.label).indexOf('\n') >= 0) return;
        seen.put(pkg, e);
        dirty = true;
    }

    /** Ends a scan: keeps the names of the apps it found and saves them if
     *  anything changed. */
    void end() {
        if (seen.size() != known.size()) dirty = true;
        known = seen;
        if (dirty) write();
        dirty = false;
    }

    static String environment(Context context) {
        return Build.FINGERPRINT + " "
                + context.getResources().getConfiguration().getLocales().toLanguageTags();
    }

    private Map<String, Entry> read(String environment) {
        Map<String, Entry> none = new HashMap<>();
        int size = (int) Math.min(file.length(), MAX_BYTES);
        if (size == 0) return none;
        try (FileInputStream stream = new FileInputStream(file)) {
            byte[] bytes = new byte[size];
            int filled = 0, n;
            while (filled < size && (n = stream.read(bytes, filled, size - filled)) > 0) filled += n;
            Lines in = new Lines(new String(bytes, 0, filled, StandardCharsets.UTF_8));
            if (!in.next().equals(MAGIC) || !in.next().equals(environment)) return none;
            int count = Integer.parseInt(in.next());
            if (count < 0 || count > MAX_ENTRIES) return none;
            Map<String, Entry> read = new HashMap<>(count * 2);
            for (int i = 0; i < count; i++) {
                read.put(in.next(), new Entry(in.next(), in.next(), Integer.parseInt(in.next()),
                        Integer.parseInt(in.next()), Integer.parseInt(in.next()), in.next()));
            }
            // Written last: a cut-off file is not used at all.
            return in.next().equals(MAGIC) ? read : none;
        } catch (IOException | RuntimeException damaged) {
            return none;
        }
    }

    private static final class Lines {
        private final String text;
        private int at;
        Lines(String text) { this.text = text; }
        String next() {
            int end = text.indexOf('\n', at);
            if (end < 0) throw new IllegalStateException("cut off");
            String line = text.substring(at, end);
            at = end + 1;
            return line;
        }
    }

    private void write() {
        StringBuilder out = new StringBuilder(known.size() * 160 + 256);
        out.append(MAGIC).append('\n').append(environment).append('\n').append(known.size()).append('\n');
        for (Map.Entry<String, Entry> k : known.entrySet()) {
            Entry e = k.getValue();
            out.append(k.getKey()).append('\n').append(e.activity).append('\n').append(e.source).append('\n')
                    .append(e.filterLabel).append('\n').append(e.activityLabel).append('\n')
                    .append(e.appLabel).append('\n').append(e.label).append('\n');
        }
        out.append(MAGIC).append('\n');
        File tmp = new File(file.getPath() + ".tmp");
        try (FileOutputStream f = new FileOutputStream(tmp)) {
            f.write(out.toString().getBytes(StandardCharsets.UTF_8));
            f.getFD().sync();
        } catch (IOException ignored) {
            // Best effort: the next cold start asks the package manager again.
            //noinspection ResultOfMethodCallIgnored
            tmp.delete();
            return;
        }
        //noinspection ResultOfMethodCallIgnored
        if (!tmp.renameTo(file)) tmp.delete();
    }
}
