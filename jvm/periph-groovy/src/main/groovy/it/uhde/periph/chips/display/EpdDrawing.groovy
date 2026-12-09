package it.uhde.periph.chips.display

import groovy.transform.CompileStatic

/**
 * Shared drawing routines of the e-paper display drivers.
 *
 * <p>The line, rectangle and bitmap code only calls the driver's {@code setPixel}, so it is the same for every
 * driver whatever its framebuffer layout. The drivers' {@code Full} classes keep their public methods and call
 * these helpers.
 */
@CompileStatic
final class EpdDrawing {

    /** Sets one pixel of a driver's framebuffer. */
    static interface PixelSink {
        void set(int x, int y, int color)
    }

    /** Draws one line into a driver's framebuffer. */
    static interface LineSink {
        void line(int x0, int y0, int x1, int y1, int color)
    }

    private EpdDrawing() {
    }

    /** Bresenham line through {@code pixel}. */
    static void drawLine(PixelSink pixel, int x0, int y0, int x1, int y1, int color) {
        int dx = Math.abs(x1 - x0)
        int dy = -Math.abs(y1 - y0)
        int sx = x0 < x1 ? 1 : -1
        int sy = y0 < y1 ? 1 : -1
        int err = dx + dy
        while (true) {
            pixel.set(x0, y0, color)
            if (x0 == x1 && y0 == y1) break
            int e2 = 2 * err
            if (e2 >= dy) { err += dy; x0 += sx }
            if (e2 <= dx) { err += dx; y0 += sy }
        }
    }

    /** Rectangle outline (through {@code line}) or filled rectangle (through {@code pixel}). */
    static void drawRect(PixelSink pixel, LineSink line, int x, int y, int w, int h, int color, boolean fill) {
        if (w <= 0 || h <= 0) return
        if (fill) {
            for (int j = 0; j < h; j++) {
                for (int i = 0; i < w; i++) pixel.set(x + i, y + j, color)
            }
            return
        }
        line.line(x, y, x + w - 1, y, color)
        line.line(x, y + h - 1, x + w - 1, y + h - 1, color)
        line.line(x, y, x, y + h - 1, color)
        line.line(x + w - 1, y, x + w - 1, y + h - 1, color)
    }

    /** 1-bit-per-pixel bitmap (row-major, MSB-first, rows padded to whole bytes) through {@code pixel}. */
    static void blit(PixelSink pixel, int x, int y, byte[] data, int w, int h, int color) {
        if (w <= 0 || h <= 0) return
        int rb = (w + 7).intdiv(8)
        for (int j = 0; j < h; j++) {
            for (int i = 0; i < w; i++) {
                if ((data[j * rb + (i >> 3)] & (0x80 >> (i & 7))) != 0) pixel.set(x + i, y + j, color)
            }
        }
    }
}
