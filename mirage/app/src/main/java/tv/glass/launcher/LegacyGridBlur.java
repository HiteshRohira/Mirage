package tv.glass.launcher;

import android.graphics.Bitmap;

/** Repeated box blur for the legacy grid preview. Three passes approximate
 *  a Gaussian kernel after the caller downsamples the wallpaper. */
final class LegacyGridBlur {
    private LegacyGridBlur() {}

    static Bitmap apply(Bitmap bitmap, int radius, int passes) {
        if (bitmap == null || radius <= 0 || passes <= 0) return bitmap;
        int width = bitmap.getWidth();
        int height = bitmap.getHeight();
        int[] pixels = new int[width * height];
        bitmap.getPixels(pixels, 0, width, 0, 0, width, height);
        blurArgb(pixels, width, height, radius, passes);
        bitmap.setPixels(pixels, 0, width, 0, 0, width, height);
        return bitmap;
    }

    static void blurArgb(int[] pixels, int width, int height, int radius) {
        blurArgb(pixels, width, height, radius, 1);
    }

    static void blurArgb(int[] pixels, int width, int height, int radius, int passes) {
        if (passes <= 0 || pixels == null || width <= 0 || height <= 0) return;
        // One scratch buffer shared by every pass.
        int[] horizontal = new int[width * height];
        for (int pass = 0; pass < passes; pass++) {
            blurSinglePass(pixels, horizontal, width, height, radius);
        }
    }

    /** One horizontal and one vertical box average, clipped at the edges.
     *  The window slides, so each pixel costs one add and one subtract
     *  whatever the radius. Red and blue share one int, alpha and green the
     *  other. Every average rounds down, per channel. */
    private static void blurSinglePass(int[] pixels, int[] horizontal, int width, int height, int radius) {
        if (pixels.length < width * height || radius <= 0) return;
        // Two channels share an int, so each sum must fit in 16 bits.
        int reach = Math.min(radius, Math.max(width, height) - 1);
        if (reach > MAX_REACH) { blurWide(pixels, horizontal, width, height, reach); return; }
        blurRows(pixels, horizontal, width, height, Math.min(radius, width - 1));
        blurColumns(horizontal, pixels, width, height, Math.min(radius, height - 1));
    }

    private static final int LOW = 0x00ff00ff;
    /** Widest reach the reciprocals below are exact for. */
    private static final int MAX_REACH = 63;

    /** {@code (sum * reciprocal(n)) >>> 22} equals {@code sum / n}, without
     *  overflow, for every sum a window of n pixels can have (n up to 127). */
    static int reciprocal(int n) { return ((1 << 22) + n - 1) / n; }

    /** Averages two 16-bit sums held in one int. */
    private static int divide(int sums, int reciprocal) {
        return ((sums >>> 16) * reciprocal >>> 22) << 16 | (sums & 0xffff) * reciprocal >>> 22;
    }

    private static void blurRows(int[] in, int[] out, int width, int height, int reach) {
        // Where the window is clipped by neither edge.
        int from = Math.min(reach + 1, width), to = Math.max(from, width - reach);
        int full = reciprocal(2 * reach + 1);
        for (int y = 0; y < height; y++) {
            int row = y * width, rb = 0, ag = 0, count = 0;
            for (int x = 0; x < reach; x++) {
                int c = in[row + x]; rb += c & LOW; ag += (c >>> 8) & LOW; count++;
            }
            for (int x = 0; x < from; x++) {
                if (x + reach < width) {
                    int c = in[row + x + reach]; rb += c & LOW; ag += (c >>> 8) & LOW; count++;
                }
                int r = reciprocal(count);
                out[row + x] = divide(rb, r) | divide(ag, r) << 8;
            }
            // Nearly every pixel: one in, one out, same divisor.
            int enters = row + from + reach, leaves = row + from - reach - 1;
            for (int i = row + from, end = row + to; i < end; i++) {
                int c = in[enters++], d = in[leaves++];
                rb += (c & LOW) - (d & LOW);
                ag += (c >>> 8 & LOW) - (d >>> 8 & LOW);
                out[i] = ((rb >>> 16) * full >>> 22) << 16 | (rb & 0xffff) * full >>> 22
                        | ((ag >>> 16) * full >>> 22) << 24 | ((ag & 0xffff) * full >>> 22) << 8;
            }
            for (int x = to; x < width; x++) {
                int d = in[row + x - reach - 1]; rb -= d & LOW; ag -= (d >>> 8) & LOW; count--;
                int r = reciprocal(count);
                out[row + x] = divide(rb, r) | divide(ag, r) << 8;
            }
        }
    }

    /** Works row by row over running column sums, which is far kinder to the
     *  cache than walking down each column. */
    private static void blurColumns(int[] in, int[] out, int width, int height, int reach) {
        int[] rb = new int[width], ag = new int[width];
        int count = 0;
        for (int y = 0; y < reach; y++) { addRow(in, y * width, rb, ag); count++; }
        for (int y = 0; y < height; y++) {
            boolean enters = y + reach < height, leaves = y > reach;
            int row = y * width;
            if (enters && leaves) {
                slideRow(in, out, row, row + reach * width, row - (reach + 1) * width,
                        rb, ag, reciprocal(count));
                continue;
            }
            if (enters) { addRow(in, row + reach * width, rb, ag); count++; }
            if (leaves) {
                int gone = row - (reach + 1) * width;
                for (int x = 0; x < width; x++) {
                    int c = in[gone + x]; rb[x] -= c & LOW; ag[x] -= (c >>> 8) & LOW;
                }
                count--;
            }
            int r = reciprocal(count);
            for (int x = 0; x < width; x++) out[row + x] = divide(rb[x], r) | divide(ag[x], r) << 8;
        }
    }

    private static void slideRow(int[] in, int[] out, int row, int enters, int leaves,
                                 int[] rbSums, int[] agSums, int r) {
        for (int x = 0; x < rbSums.length; x++) {
            int c = in[enters + x], d = in[leaves + x];
            int rb = rbSums[x] + (c & LOW) - (d & LOW);
            int ag = agSums[x] + (c >>> 8 & LOW) - (d >>> 8 & LOW);
            rbSums[x] = rb;
            agSums[x] = ag;
            out[row + x] = ((rb >>> 16) * r >>> 22) << 16 | (rb & 0xffff) * r >>> 22
                    | ((ag >>> 16) * r >>> 22) << 24 | ((ag & 0xffff) * r >>> 22) << 8;
        }
    }

    private static void addRow(int[] in, int row, int[] rb, int[] ag) {
        for (int x = 0; x < rb.length; x++) {
            int c = in[row + x]; rb[x] += c & LOW; ag[x] += (c >>> 8) & LOW;
        }
    }

    /** Same result for windows too wide for packed sums. Not used by the
     *  launcher's own small previews. */
    private static void blurWide(int[] pixels, int[] horizontal, int width, int height, int radius) {
        for (int y = 0; y < height; y++) {
            int row = y * width;
            for (int x = 0; x < width; x++) {
                horizontal[row + x] = average(pixels, row + Math.max(0, x - radius),
                        row + Math.min(width - 1, x + radius), 1);
            }
        }
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                pixels[y * width + x] = average(horizontal, Math.max(0, y - radius) * width + x,
                        Math.min(height - 1, y + radius) * width + x, width);
            }
        }
    }

    private static int average(int[] pixels, int from, int to, int step) {
        long a = 0, r = 0, g = 0, b = 0;
        int count = 0;
        for (int i = from; i <= to; i += step) {
            int color = pixels[i];
            a += color >>> 24;
            r += (color >>> 16) & 0xff;
            g += (color >>> 8) & 0xff;
            b += color & 0xff;
            count++;
        }
        return ((int) (a / count) << 24)
                | ((int) (r / count) << 16)
                | ((int) (g / count) << 8)
                | (int) (b / count);
    }
}
