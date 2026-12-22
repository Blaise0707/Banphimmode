package dev.jason.gboardpatches.extension.vietextras;

import java.util.Arrays;

/** Draws the white edge of a cut-out sticker around a picture. Pure Java, so it can be tested alone. */
final class StickerOutline {
    /** From here on a pixel belongs to the sticker, and not to a shadow or a soft edge. */
    private static final int SOLID = 128;
    /** Share of the edge that has to be white for a sticker that comes with its own one. */
    private static final float WHITE_SHARE = 0.75f;
    private static final int WHITE = 0xFFFFFFFF;

    private StickerOutline() {
    }

    /** Adds the edge to these pixels (not premultiplied). Needs {@code radius} free pixels around. */
    static void draw(int[] pixels, int width, int height, float radius) {
        int reach = (int) Math.ceil(radius + 1);
        int far = reach + 1;
        // Distance to the nearest solid pixel, first within the column, then over the columns.
        int[] vertical = new int[width * height];
        for (int x = 0; x < width; x++) {
            int distance = far;
            for (int y = 0; y < height; y++) {
                distance = isSolid(pixels[y * width + x]) ? 0 : Math.min(far, distance + 1);
                vertical[y * width + x] = distance;
            }
            distance = far;
            for (int y = height - 1; y >= 0; y--) {
                distance = isSolid(pixels[y * width + x]) ? 0 : Math.min(far, distance + 1);
                int i = y * width + x;
                if (distance < vertical[i]) vertical[i] = distance;
            }
        }
        int limit = far * far;
        int[] row = new int[width];
        for (int y = 0; y < height; y++) {
            int start = y * width;
            Arrays.fill(row, limit);
            for (int x = 0; x < width; x++) {
                int v = vertical[start + x];
                if (v >= far) continue;
                int from = Math.max(0, x - reach);
                int to = Math.min(width - 1, x + reach);
                for (int i = from; i <= to; i++) {
                    int d = (i - x) * (i - x) + v * v;
                    if (d < row[i]) row[i] = d;
                }
            }
            for (int x = 0; x < width; x++) {
                if (row[x] >= limit) continue;
                float cover = radius + 0.5f - (float) Math.sqrt(row[x]);
                if (cover <= 0) continue;
                // Right beside the sticker is its own smooth edge, further out only a shadow or a
                // glow, which would make the white gray.
                pixels[start + x] = row[x] <= 2 ? over(pixels[start + x], 1f, WHITE, cover)
                        : over(WHITE, cover, pixels[start + x], 1f);
            }
        }
    }

    /** True if there is a white edge already, or a white body on which none would show. */
    static boolean isThere(int[] pixels, int width, int height) {
        int depth = Math.max(2, width / 128);
        int edge = 0;
        int white = 0;
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                if (!isSolid(pixels[y * width + x])) continue;
                for (int side = 0; side < 4; side++) {
                    int dx = side == 0 ? 1 : side == 1 ? -1 : 0;
                    int dy = side == 2 ? 1 : side == 3 ? -1 : 0;
                    int ox = x - dx;
                    int oy = y - dy;
                    if (ox >= 0 && oy >= 0 && ox < width && oy < height
                            && isSolid(pixels[oy * width + ox])) {
                        continue;
                    }
                    // A little inside, since the outermost pixels are mixed with what was there.
                    int ix = x + dx * depth;
                    int iy = y + dy * depth;
                    if (ix < 0 || iy < 0 || ix >= width || iy >= height) continue;
                    edge++;
                    if (isWhite(pixels[iy * width + ix])) white++;
                }
            }
        }
        return edge == 0 || white >= edge * WHITE_SHARE;
    }

    private static boolean isSolid(int color) {
        return color >>> 24 >= SOLID;
    }

    private static boolean isWhite(int color) {
        return isSolid(color) && (color >> 16 & 255) > 232 && (color >> 8 & 255) > 232
                && (color & 255) > 232;
    }

    /** One color in front of another, each covering only a part of the pixel. */
    private static int over(int front, float frontCover, int back, float backCover) {
        float a = (front >>> 24) / 255f * Math.min(1f, frontCover);
        float b = (back >>> 24) / 255f * Math.min(1f, backCover) * (1 - a);
        float alpha = a + b;
        if (alpha <= 0) return 0;
        int result = Math.round(alpha * 255);
        for (int shift = 16; shift >= 0; shift -= 8) {
            int channel = Math.round(((front >> shift & 255) * a + (back >> shift & 255) * b) / alpha);
            result = result << 8 | Math.min(255, channel);
        }
        return result;
    }
}
