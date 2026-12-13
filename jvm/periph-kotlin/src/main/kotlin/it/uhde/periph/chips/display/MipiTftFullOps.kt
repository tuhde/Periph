package it.uhde.periph.chips.display

import it.uhde.periph.chips.display.MipiTftMinimal.Companion.CMD_DISPOFF
import it.uhde.periph.chips.display.MipiTftMinimal.Companion.CMD_DISPON
import it.uhde.periph.chips.display.MipiTftMinimal.Companion.CMD_GAMSET
import it.uhde.periph.chips.display.MipiTftMinimal.Companion.CMD_IDMOFF
import it.uhde.periph.chips.display.MipiTftMinimal.Companion.CMD_IDMON
import it.uhde.periph.chips.display.MipiTftMinimal.Companion.CMD_INVOFF
import it.uhde.periph.chips.display.MipiTftMinimal.Companion.CMD_INVON
import it.uhde.periph.chips.display.MipiTftMinimal.Companion.CMD_NORON
import it.uhde.periph.chips.display.MipiTftMinimal.Companion.CMD_PTLAR
import it.uhde.periph.chips.display.MipiTftMinimal.Companion.CMD_PTLON
import it.uhde.periph.chips.display.MipiTftMinimal.Companion.CMD_RAMWR
import it.uhde.periph.chips.display.MipiTftMinimal.Companion.CMD_RDID1
import it.uhde.periph.chips.display.MipiTftMinimal.Companion.CMD_SLPIN
import it.uhde.periph.chips.display.MipiTftMinimal.Companion.CMD_SLPOUT
import it.uhde.periph.chips.display.MipiTftMinimal.Companion.CMD_TEOFF
import it.uhde.periph.chips.display.MipiTftMinimal.Companion.CMD_TEON
import it.uhde.periph.chips.display.MipiTftMinimal.Companion.CMD_VSCRDEF
import it.uhde.periph.chips.display.MipiTftMinimal.Companion.CMD_VSCSAD
import kotlin.math.abs

/**
 * Generic Full operations of a MIPI DCS colour TFT, implemented by a chip's
 * Full driver (see `specs/display/mipi_dcs_tft.md`). Arguments out of range
 * throw [IllegalArgumentException].
 */
interface MipiTftFullOps {

    /** The minimal driver these operations act on (the driver itself). */
    val tft: MipiTftMinimal

    /** Change the orientation, 0..3 clockwise quarter turns. The screen is not redrawn. */
    fun setRotation(rotation: Int) {
        MipiTftMinimal.checkRotation(rotation)
        tft.applyRotation(rotation)
        tft.sendMadctl()
    }

    /** Select a blue-green-red (true) or red-green-blue colour filter. */
    fun setColorOrder(bgr: Boolean) {
        tft.bgr = bgr
        tft.sendMadctl()
    }

    /** Raw controller inversion state: INVON or INVOFF. */
    fun setInversion(on: Boolean) = tft.command(if (on) CMD_INVON else CMD_INVOFF)

    /** Horizontal line. */
    fun drawHLine(x: Int, y: Int, length: Int, color: Int) = tft.fillRect(x, y, length, 1, color)

    /** Vertical line. */
    fun drawVLine(x: Int, y: Int, length: Int, color: Int) = tft.fillRect(x, y, 1, length, color)

    /** Bresenham line; horizontal and vertical runs are sent as one window. */
    fun drawLine(x0: Int, y0: Int, x1: Int, y1: Int, color: Int) {
        val dx = abs(x1 - x0)
        val dy = -abs(y1 - y0)
        val sx = if (x0 < x1) 1 else -1
        val sy = if (y0 < y1) 1 else -1
        val xMajor = dx >= -dy
        var err = dx + dy
        var x = x0
        var y = y0
        var runX = x0
        var runY = y0
        while (true) {
            val done = x == x1 && y == y1
            var nx = x
            var ny = y
            if (!done) {
                val e2 = 2 * err
                if (e2 >= dy) {
                    err += dy
                    nx += sx
                }
                if (e2 <= dx) {
                    err += dx
                    ny += sy
                }
            }
            if (done || (if (xMajor) ny != y else nx != x)) {
                tft.fillRect(minOf(runX, x), minOf(runY, y), abs(x - runX) + 1, abs(y - runY) + 1, color)
                runX = nx
                runY = ny
            }
            if (done) return
            x = nx
            y = ny
        }
    }

    /** Rectangle: one-pixel outline, or filled when [fill]. */
    fun drawRect(x: Int, y: Int, w: Int, h: Int, color: Int, fill: Boolean = false) {
        if (fill) {
            tft.fillRect(x, y, w, h, color)
            return
        }
        if (w <= 0 || h <= 0) return
        tft.fillRect(x, y, w, 1, color)
        if (h > 1) tft.fillRect(x, y + h - 1, w, 1, color)
        if (h > 2) {
            tft.fillRect(x, y + 1, 1, h - 2, color)
            if (w > 1) tft.fillRect(x + w - 1, y + 1, 1, h - 2, color)
        }
    }

    /** Set the window (inside the screen) and open a memory write; no other call until [endPixels]. */
    fun beginPixels(x: Int, y: Int, w: Int, h: Int) {
        require(x >= 0 && y >= 0 && w >= 1 && h >= 1 && x <= tft.currentWidth - w && y <= tft.currentHeight - h) {
            "window must lie inside the screen"
        }
        tft.setWindow(x, y, w, h)
        tft.connection.beginWrite(CMD_RAMWR)
    }

    /** Append big-endian RGB565 bytes to the open memory write. */
    fun writePixels(data: ByteArray) = tft.connection.sendPixels(data, 0, data.size, tft.config.format)

    /** Append 16-bit RGB565 values to the open memory write. */
    fun writePixels(pixels: ShortArray) = tft.connection.sendPixels(pixels, 0, pixels.size, tft.config.format)

    /** Close the memory write opened by [beginPixels]. */
    fun endPixels() = tft.connection.endWrite()

    /** Define top and bottom fixed rows; the rows between them scroll. Only in rotation 0. */
    fun setScrollArea(top: Int = 0, bottom: Int = 0) {
        require(tft.rotation == 0 && top >= 0 && bottom >= 0 && top + bottom < tft.currentHeight) {
            "scroll area needs rotation 0 and at least one scrolling row"
        }
        tft.scrollTop = top
        tft.scrollRows = tft.currentHeight - top - bottom
        val tfa = tft.yOffset + top
        tft.command16(CMD_VSCRDEF, tfa, tft.scrollRows, tft.config.ramHeight - tfa - tft.scrollRows)
    }

    /** Scroll the scroll area by [offset] rows (wraps). Only in rotation 0. */
    fun scroll(offset: Int) {
        require(tft.rotation == 0) { "scroll needs rotation 0" }
        val rows = if (tft.scrollRows != 0) tft.scrollRows else tft.currentHeight
        tft.command16(CMD_VSCSAD, tft.yOffset + tft.scrollTop + Math.floorMod(offset, rows))
    }

    /** Leave scroll mode. */
    fun scrollOff() {
        tft.command(CMD_NORON)
        tft.command16(CMD_VSCSAD, 0)
    }

    /** Show only panel rows [firstRow]..[lastRow]. Only in rotation 0. */
    fun setPartialArea(firstRow: Int, lastRow: Int) {
        require(tft.rotation == 0 && firstRow >= 0 && firstRow <= lastRow && lastRow < tft.currentHeight) {
            "partial area needs rotation 0 and rows inside the panel"
        }
        tft.command16(CMD_PTLAR, tft.yOffset + firstRow, tft.yOffset + lastRow)
        tft.command(CMD_PTLON)
    }

    /** Return to normal display mode. */
    fun partialOff() = tft.command(CMD_NORON)

    /** Idle mode (8 colours). */
    fun setIdle(on: Boolean) = tft.command(if (on) CMD_IDMON else CMD_IDMOFF)

    /** Tearing-effect output; [hblank] also pulses on every H-blank. */
    fun setTearing(on: Boolean, hblank: Boolean = false) {
        if (on) tft.command(CMD_TEON, if (hblank) 1 else 0) else tft.command(CMD_TEOFF)
    }

    /** Select built-in gamma curve 1..4. */
    fun setGammaCurve(curve: Int) {
        require(curve in 1..4) { "gamma curve must be 1..4" }
        tft.command(CMD_GAMSET, 1 shl (curve - 1))
    }

    /** Backlight off, display off, sleep mode. */
    fun sleep() {
        tft.connection.setBacklight(false)
        tft.command(CMD_DISPOFF)
        tft.command(CMD_SLPIN)
        tft.connection.delay(tft.config.slpinWaitMs)
    }

    /** Leave sleep mode, display on, backlight on. */
    fun wake() {
        tft.command(CMD_SLPOUT)
        tft.connection.delay(tft.config.slpoutWaitMs)
        tft.command(CMD_DISPON)
        tft.connection.setBacklight(true)
    }

    /**
     * Read the identification bytes RDID1..RDID3 as unsigned values.
     *
     * @throws UnsupportedOperationException in SIMPLEX wire mode
     */
    fun readId(): IntArray = IntArray(3) {
        tft.command(CMD_RDID1 + it)
        tft.connection.readData(1)[0].toInt() and 0xFF
    }

    /** Send a raw command (escape hatch). */
    fun sendCommand(cmd: Int, vararg params: Byte) = tft.connection.sendCommand(cmd, params)
}
