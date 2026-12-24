package tv.glass.launcher;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import java.io.File;
import java.io.FileOutputStream;
import org.junit.After;
import org.junit.Test;
import org.junit.runner.RunWith;

/** Banner tiles kept as plain pixels come back exactly, and damaged files do not come back at all. */
@RunWith(AndroidJUnit4.class)
public class BannerCacheTest {
    private final Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
    private final File file = new File(context.getCacheDir(), "banner-test.icn");

    @After public void clean() { file.delete(); }

    private static Bitmap tile() {
        Bitmap b = Bitmap.createBitmap(216, 122, Bitmap.Config.ARGB_8888);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setColor(0xFFC03020);
        new Canvas(b).drawRoundRect(0, 0, 216, 122, 17, 17, p);   // see-through corners
        return b;
    }

    @Test public void pixelsAndColourSurvive() throws Exception {
        Bitmap b = tile();
        try (FileOutputStream out = new FileOutputStream(file)) { assertTrue(IconDiskCache.writePlain(out, b)); }
        Bitmap back = IconDiskCache.readPlain(file);
        assertNotNull(back);
        assertTrue(b.sameAs(back));
        assertTrue(back.hasAlpha());
        assertEquals(AmbientBackgroundView.colorOf(b), AmbientBackgroundView.colorOf(back));
    }

    @Test public void aShortOrForeignFileIsRefused() throws Exception {
        Bitmap b = tile();
        try (FileOutputStream out = new FileOutputStream(file)) { IconDiskCache.writePlain(out, b); }
        try (java.io.RandomAccessFile f = new java.io.RandomAccessFile(file, "rw")) { f.setLength(file.length() - 1); }
        assertNull(IconDiskCache.readPlain(file));
        try (FileOutputStream out = new FileOutputStream(file)) { b.compress(Bitmap.CompressFormat.WEBP, 95, out); }
        assertNull(IconDiskCache.readPlain(file));
    }

    /** From before: compressed once more, then replaced by its pixels. */
    @Test public void anOlderCompressedBannerIsStillRead() throws Exception {
        File dir = new File(context.getFilesDir(), "banners");
        File old = new File(dir, "test.banner-77.icn");
        IconDiskCache cache = IconDiskCache.banners(context);
        try {
            try (FileOutputStream out = new FileOutputStream(old)) { tile().compress(Bitmap.CompressFormat.WEBP, 95, out); }
            assertNotNull(cache.tryRead("test.banner", 77));
            Bitmap kept = null;
            for (int i = 0; i < 100 && (kept = IconDiskCache.readPlain(old)) == null; i++) Thread.sleep(50);
            assertNotNull("kept as pixels from now on", kept);
        } finally { cache.shutdown(); old.delete(); }
    }
}
