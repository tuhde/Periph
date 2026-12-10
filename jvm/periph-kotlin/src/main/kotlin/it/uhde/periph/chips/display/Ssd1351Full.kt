package it.uhde.periph.chips.display

import it.uhde.periph.connection.DisplayConn
import java.io.IOException
import kotlin.math.abs

/**
 * SSD1351 128 x 128 RGB OLED controller — full driver.
 *
 * Extends [Ssd1351Minimal] with software drawing into the framebuffer (the chip
 * has no drawing engine), partial transfers, per-colour and master contrast,
 * display mode, re-map / flip / colour order, start line, offset, MUX ratio,
 * clock, phase length, pre-charge, VCOMH, gray scale table, VSL source, VDD
 * regulator, GPIO, command lock, hardware horizontal scrolling and sleep.
 *
 * @param connection display connection (no BUSY pin)
 * @param width visible columns 1..128
 * @param height visible rows 16..128
 * @param remap re-map / colour depth byte
 * @throws IOException if the bus fails
 */
open class Ssd1351Full(
    connection: DisplayConn,
    width: Int = WIDTH,
    height: Int = HEIGHT,
    remap: Int = 0x44,
) : Ssd1351Minimal(connection, width, height, remap) {

    companion object {
        const val MODE_OFF = 0
        const val MODE_ON = 1
        const val MODE_NORMAL = 2
        const val MODE_INVERSE = 3
    }

    // ---- framebuffer ------------------------------------------------------

    /** RGB565 colour of one framebuffer pixel (0 when out of range). */
    fun getPixel(x: Int, y: Int): Int {
        if (x < 0 || y < 0 || x >= width || y >= height) return 0
        val i = (y * width + x) * 2
        return ((fb[i].toInt() and 0xFF) shl 8) or (fb[i + 1].toInt() and 0xFF)
    }

    /** Set the whole framebuffer to one colour (same as [clear]). */
    fun fill(color: Int) = clear(color)

    /** Bresenham line into the framebuffer. */
    fun drawLine(x0: Int, y0: Int, x1: Int, y1: Int, color: Int) {
        var cx = x0
        var cy = y0
        val dx = abs(x1 - x0)
        val dy = -abs(y1 - y0)
        val sx = if (x0 < x1) 1 else -1
        val sy = if (y0 < y1) 1 else -1
        var err = dx + dy
        while (true) {
            setPixel(cx, cy, color)
            if (cx == x1 && cy == y1) break
            val e2 = 2 * err
            if (e2 >= dy) { err += dy; cx += sx }
            if (e2 <= dx) { err += dx; cy += sy }
        }
    }

    /** Rectangle outline or filled rectangle into the framebuffer. */
    fun drawRect(x: Int, y: Int, w: Int, h: Int, color: Int, fill: Boolean) {
        if (w <= 0 || h <= 0) return
        for (j in 0 until h) {
            for (i in 0 until w) {
                if (fill || i == 0 || j == 0 || i == w - 1 || j == h - 1) setPixel(x + i, y + j, color)
            }
        }
    }

    /** Copy an RGB565 bitmap (two bytes per pixel, high byte first, row-major, [w] x [h]) into the framebuffer. */
    fun blit(x: Int, y: Int, data: ByteArray, w: Int, h: Int) {
        for (j in 0 until h) {
            for (i in 0 until w) {
                val k = (j * w + i) * 2
                if (k + 1 < data.size) {
                    setPixel(x + i, y + j, ((data[k].toInt() and 0xFF) shl 8) or (data[k + 1].toInt() and 0xFF))
                }
            }
        }
    }

    /**
     * Send only a rectangle of the framebuffer (one window, one Write RAM: the
     * first row with the `0x5C` command, the following rows as data). The region
     * is clipped to the panel.
     */
    @Throws(IOException::class)
    fun showRegion(x: Int, y: Int, w: Int, h: Int) {
        var px = x
        var py = y
        var pw = w
        var ph = h
        if (px < 0) { pw += px; px = 0 }
        if (py < 0) { ph += py; py = 0 }
        pw = minOf(pw, width - px)
        ph = minOf(ph, height - py)
        if (pw <= 0 || ph <= 0) return
        window(px, py, px + pw - 1, py + ph - 1)
        for (j in 0 until ph) {
            val start = ((py + j) * width + px) * 2
            val row = fb.copyOfRange(start, start + pw * 2)
            if (j == 0) connection.sendCommand(CMD_WRITE_RAM, row) else connection.sendData(row)
        }
    }

    // ---- settings ---------------------------------------------------------

    /** Contrast currents of colour channels A, B, C (`0xC1`), each 0..255. */
    @Throws(IOException::class)
    fun setContrast(a: Int, b: Int, c: Int) = cmd(CMD_CONTRAST, a, b, c)

    /** Master contrast (`0xC7`), n/16 for n = 1..16 (clamped). */
    @Throws(IOException::class)
    fun setMasterContrast(n: Int) = cmd(CMD_MASTER, n.coerceIn(1, 16) - 1)

    /** Display mode: [MODE_OFF] (`0xA4`), [MODE_ON], [MODE_NORMAL] or [MODE_INVERSE]. */
    @Throws(IOException::class)
    fun setDisplayMode(mode: Int) = cmd(0xA4 + (mode and 3))

    /** Raw re-map and colour depth byte (`0xA0`). */
    @Throws(IOException::class)
    fun setRemap(value: Int) {
        remapValue = value and 0xFF
        cmd(CMD_REMAP, remapValue)
    }

    /** Mirror horizontally (column remap, bit 1) and/or vertically (COM scan reverse, bit 4). */
    @Throws(IOException::class)
    fun setFlip(horizontal: Boolean, vertical: Boolean) {
        var r = remapValue and 0x12.inv()
        if (horizontal) r = r or 0x02
        if (vertical) r = r or 0x10
        setRemap(r)
    }

    /** Colour sequence (re-map bit 2): true = C-B-A (RGB565 words on RGB panels), false = A-B-C. */
    @Throws(IOException::class)
    fun setColorOrder(bgr: Boolean) {
        var r = remapValue and 0x04.inv()
        if (bgr) r = r or 0x04
        setRemap(r)
    }

    /** RAM row shown at COM0 (`0xA1`), 0..127: hardware vertical scroll. */
    @Throws(IOException::class)
    fun setStartLine(line: Int) = cmd(CMD_START_LINE, line and 0x7F)

    /** Vertical shift by COM (`0xA2`), 0..127. */
    @Throws(IOException::class)
    fun setDisplayOffset(offset: Int) = cmd(CMD_OFFSET, offset and 0x7F)

    /** Multiplex ratio (`0xCA`), 16..128 (clamped). */
    @Throws(IOException::class)
    fun setMultiplex(ratio: Int) = cmd(CMD_MUX, ratio.coerceIn(16, 128) - 1)

    /** Clock divider code 0..10 (divide by 2^code) and oscillator 0..15 (`0xB3`). */
    @Throws(IOException::class)
    fun setClock(divideCode: Int, osc: Int) = cmd(CMD_CLOCK, ((osc and 0x0F) shl 4) or (divideCode and 0x0F))

    /** Phase 1 (code 2..15) and phase 2 (code 3..15) lengths (`0xB1`). */
    @Throws(IOException::class)
    fun setPhaseLength(phase1: Int, phase2: Int) = cmd(CMD_PHASE, ((phase2 and 0x0F) shl 4) or (phase1 and 0x0F))

    /** Second pre-charge period (`0xB6`), 1..15 DCLK. */
    @Throws(IOException::class)
    fun setSecondPrecharge(period: Int) = cmd(CMD_PRECHARGE2, period and 0x0F)

    /** Pre-charge voltage (`0xBB`), 0..31. */
    @Throws(IOException::class)
    fun setPrechargeVoltage(value: Int) = cmd(CMD_PRECHARGE_V, value and 0x1F)

    /** VCOMH voltage (`0xBE`), 0..7. */
    @Throws(IOException::class)
    fun setVcomh(value: Int) = cmd(CMD_VCOMH, value and 0x07)

    /**
     * Set the 63-entry gray scale table (`0xB8`): values 0..180, each more than 1
     * above the previous one; `null` restores the linear table (`0xB9`).
     *
     * @throws IllegalArgumentException if the table violates the rules
     */
    @Throws(IOException::class)
    fun setGrayTable(settings: IntArray?) {
        if (settings == null) {
            cmd(CMD_GRAY_LINEAR)
            return
        }
        require(settings.size == 63) { "the gray table needs 63 values" }
        for (i in 0 until 63) {
            require(settings[i] in 0..180 && (i == 0 || settings[i] > settings[i - 1] + 1)) {
                "gray table values must be 0..180 and increase by more than 1"
            }
        }
        cmd(CMD_GRAY_TABLE, *settings)
    }

    /** Segment low voltage source (`0xB4`): true = internal, false = external (reset). */
    @Throws(IOException::class)
    fun setVsl(internal: Boolean) = cmd(CMD_VSL, if (internal) 0xA2 else 0xA0, 0xB5, 0x55)

    /** Internal VDD regulator (`0xAB`): true = enabled (reset), false = external VDD. */
    @Throws(IOException::class)
    fun setVddRegulator(internal: Boolean) = cmd(CMD_FUNCTION, if (internal) 1 else 0)

    /** GPIO0 and GPIO1 modes (`0xB5`), each 0..3. */
    @Throws(IOException::class)
    fun setGpio(gpio0: Int, gpio1: Int) = cmd(CMD_GPIO, (gpio0 and 3) or ((gpio1 and 3) shl 2))

    /** Command lock (`0xFD`): true = lock (everything but 0xFD ignored), false = unlock. */
    @Throws(IOException::class)
    fun setCommandLock(lock: Boolean) = cmd(CMD_LOCK, if (lock) 0x16 else 0x12)

    // ---- scrolling and power ----------------------------------------------

    /**
     * Set up horizontal scrolling (`0x96`); start it with [scrollStart]. [right] scrolls toward
     * SEG127, [columns] per step 1..127, [startRow] + [rows] <= 128, [interval] 1 = normal,
     * 2 = slow, 3 = slowest (0 is a test mode).
     */
    @Throws(IOException::class)
    fun scrollHorizontal(right: Boolean, columns: Int, startRow: Int, rows: Int, interval: Int) =
        cmd(CMD_SCROLL_SETUP, (columns and 0x7F) or (if (right) 0 else 0x80), startRow and 0x7F, rows and 0xFF, 0x00, interval and 3)

    /** Start the scroll configured with [scrollHorizontal] (`0x9F`). */
    @Throws(IOException::class)
    fun scrollStart() = cmd(CMD_SCROLL_START)

    /** Stop scrolling (`0x9E`) and rewrite the RAM from the framebuffer, as the datasheet requires. */
    @Throws(IOException::class)
    fun scrollStop() {
        cmd(CMD_SCROLL_STOP)
        show()
    }

    /** Enter sleep (`0xAE`); with [deep] also disable the internal VDD regulator (`0xAB`). */
    @Throws(IOException::class)
    fun sleep(deep: Boolean = false) {
        cmd(CMD_DISPLAY_OFF)
        if (deep) {
            cmd(CMD_FUNCTION, 0)
            this.deep = true
        }
    }

    /** Leave sleep: re-enable the regulator if deep-slept (1 ms), display on, 200 ms wait. */
    @Throws(IOException::class)
    fun wake() {
        if (deep) {
            cmd(CMD_FUNCTION, 1)
            connection.delay(1)
            deep = false
        }
        cmd(CMD_DISPLAY_ON)
        connection.delay(200)
    }

    /** Send any command with parameters (parameters with D/C# high). */
    @Throws(IOException::class)
    fun sendCommand(command: Int, vararg params: Int) = cmd(command, *params)
}
