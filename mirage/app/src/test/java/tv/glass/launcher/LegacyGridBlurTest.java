package tv.glass.launcher;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import java.util.Random;
import org.junit.Test;

public class LegacyGridBlurTest {

    @Test
    public void blurArgbSpreadsBrightPixelAcrossNeighbours() {
        int[] pixels = {0xff000000, 0xffffffff, 0xff000000};

        LegacyGridBlur.blurArgb(pixels, 3, 1, 1);

        assertEquals(0xff7f7f7f, pixels[0]);
        assertEquals(0xff555555, pixels[1]);
        assertEquals(0xff7f7f7f, pixels[2]);
    }

    @Test
    public void threePassBlurDiffusesBeyondSinglePassKernel() {
        int[] pixels = new int[9];
        for (int i = 0; i < pixels.length; i++) pixels[i] = 0xff000000;
        pixels[4] = 0xffffffff;

        LegacyGridBlur.blurArgb(pixels, 9, 1, 1, 3);

        assertTrue("third pass reaches three pixels from the source",
                (pixels[1] & 0xff) > 0);
        assertTrue("diffusion remains symmetric", pixels[1] == pixels[7]);
    }

    @Test
    public void blurArgbLeavesInputUnchangedForZeroRadius() {
        int[] pixels = {0xff123456};

        LegacyGridBlur.blurArgb(pixels, 1, 1, 0);

        assertEquals(0xff123456, pixels[0]);
    }

    /** The sliding window must give exactly what averaging every window anew
     *  gives, for any size, radius and transparency. */
    @Test
    public void matchesPlainBoxAverage() {
        Random random = new Random(42);
        for (int round = 0; round < 400; round++) {
            int width = 1 + random.nextInt(48), height = 1 + random.nextInt(48);
            int radius = 1 + random.nextInt(round % 10 == 0 ? 80 : 9), passes = 1 + random.nextInt(3);
            int[] pixels = new int[width * height];
            for (int i = 0; i < pixels.length; i++) pixels[i] = round % 3 == 0 ? -1 : random.nextInt();
            int[] expected = pixels.clone();
            for (int p = 0; p < passes; p++) expected = plain(plain(expected, width, height, radius, true),
                    width, height, radius, false);

            LegacyGridBlur.blurArgb(pixels, width, height, radius, passes);

            assertArrayEquals(width + "x" + height + " r" + radius + " p" + passes, expected, pixels);
        }
    }

    @Test
    public void reciprocalsDivideExactly() {
        for (int n = 1; n <= 127; n++) {
            int r = LegacyGridBlur.reciprocal(n);
            for (int sum = 0; sum <= 255 * n; sum++) assertEquals(sum / n, sum * r >>> 22);
        }
    }

    private static int[] plain(int[] in, int width, int height, int radius, boolean across) {
        int[] out = new int[in.length];
        for (int y = 0; y < height; y++) for (int x = 0; x < width; x++) {
            int[] sum = new int[4];
            int count = 0;
            for (int d = -radius; d <= radius; d++) {
                int sx = across ? x + d : x, sy = across ? y : y + d;
                if (sx < 0 || sy < 0 || sx >= width || sy >= height) continue;
                for (int c = 0; c < 4; c++) sum[c] += in[sy * width + sx] >>> 8 * c & 0xff;
                count++;
            }
            for (int c = 0; c < 4; c++) out[y * width + x] |= sum[c] / count << 8 * c;
        }
        return out;
    }
}
