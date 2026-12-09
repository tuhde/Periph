package it.uhde.periph.chips.display

import kotlin.math.abs

/**
 * Shared drawing routines of the e-paper display drivers.
 *
 * The line, rectangle and bitmap code only calls the driver's `setPixel`, so it is the same for every driver
 * whatever its framebuffer layout. The drivers' `Full` classes keep their public methods and call these helpers.
 */
internal object EpdDrawing {

    /** Bresenham line through [pixel]. */
    fun drawLine(pixel: (Int, Int, Int) -> Unit, x0: Int, y0: Int, x1: Int, y1: Int, color: Int) {
        var cx = x0
        var cy = y0
        val dx = abs(x1 - x0)
        val dy = -abs(y1 - y0)
        val sx = if (x0 < x1) 1 else -1
        val sy = if (y0 < y1) 1 else -1
        var err = dx + dy
        while (true) {
            pixel(cx, cy, color)
            if (cx == x1 && cy == y1) break
            val e2 = 2 * err
            if (e2 >= dy) { err += dy; cx += sx }
            if (e2 <= dx) { err += dx; cy += sy }
        }
    }

    /** Rectangle outline (through [line]) or filled rectangle (through [pixel]). */
    fun drawRect(
        pixel: (Int, Int, Int) -> Unit, line: (Int, Int, Int, Int, Int) -> Unit,
        x: Int, y: Int, w: Int, h: Int, color: Int, fill: Boolean,
    ) {
        if (w <= 0 || h <= 0) return
        if (fill) {
            for (j in 0 until h) for (i in 0 until w) pixel(x + i, y + j, color)
            return
        }
        line(x, y, x + w - 1, y, color)
        line(x, y + h - 1, x + w - 1, y + h - 1, color)
        line(x, y, x, y + h - 1, color)
        line(x + w - 1, y, x + w - 1, y + h - 1, color)
    }

    /** 1-bit-per-pixel bitmap (row-major, MSB-first, rows padded to whole bytes) through [pixel]. */
    fun blit(pixel: (Int, Int, Int) -> Unit, x: Int, y: Int, data: ByteArray, w: Int, h: Int, color: Int) {
        if (w <= 0 || h <= 0) return
        val rb = (w + 7) / 8
        for (j in 0 until h) {
            for (i in 0 until w) {
                if ((data[j * rb + (i shr 3)].toInt() and (0x80 shr (i and 7))) != 0) pixel(x + i, y + j, color)
            }
        }
    }
}
