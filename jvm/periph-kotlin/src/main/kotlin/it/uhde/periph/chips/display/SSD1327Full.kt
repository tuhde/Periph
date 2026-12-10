package it.uhde.periph.chips.display

import it.uhde.periph.connection.Connection
import java.io.IOException

/**
 * SSD1327 OLED controller-driver — full driver.
 *
 * Extends [SSD1327Minimal] with drawing primitives, bitmaps, partial updates, contrast, sleep, invert / all-on tests,
 * flip and remap, start line, offset, multiplex ratio, clock, phase length, second pre-charge, pre-charge voltage,
 * VCOMH, gray table, VDD regulator, external VSL, GPIO, command lock, hardware horizontal scroll and raw commands.
 *
 * @param bus transport (use the public constructor with a [Connection])
 * @param width visible columns, even, 2..128
 * @param height rows, 16..128
 * @param remap value for the `0xA0` re-map command
 */
open class SSD1327Full protected constructor(
    bus: MonoOledBus,
    width: Int,
    height: Int,
    remap: Int,
) : SSD1327Minimal(bus, width, height, remap) {

    /** Construct on an I2C connection at 0x3C or 0x3D and run the initialisation sequence (about 500 ms). */
    constructor(
        connection: Connection,
        width: Int = 128,
        height: Int = HEIGHT,
        remap: Int = 0x00,
    ) : this(MonoOledI2cBus(connection), width, height, remap)

    // ---- framebuffer ----------------------------------------------------------------------

    /** Return a framebuffer pixel as a gray level 0..15; out-of-range coordinates read as 0. */
    fun getPixel(x: Int, y: Int): Int {
        if (x < 0 || y < 0 || x >= width || y >= height) return 0
        return ((fb[y * rowBytes + (x shr 1)].toInt() and 0xFF) shr (4 * (x and 1))) and 0x0F
    }

    /** Set the whole framebuffer to a gray level 0..15. */
    fun fill(gray: Int = GRAY_MAX) = clear(gray)

    /** Draw a Bresenham line into the framebuffer. */
    fun drawLine(x0: Int, y0: Int, x1: Int, y1: Int, gray: Int = GRAY_MAX) {
        var cx = x0
        var cy = y0
        val dx = Math.abs(x1 - x0)
        val dy = -Math.abs(y1 - y0)
        val sx = if (x0 < x1) 1 else -1
        val sy = if (y0 < y1) 1 else -1
        var err = dx + dy
        while (true) {
            setPixel(cx, cy, gray)
            if (cx == x1 && cy == y1) break
            val e2 = 2 * err
            if (e2 >= dy) {
                err += dy
                cx += sx
            }
            if (e2 <= dx) {
                err += dx
                cy += sy
            }
        }
    }

    /** Draw a rectangle outline or a filled rectangle into the framebuffer. */
    fun drawRect(x: Int, y: Int, w: Int, h: Int, gray: Int = GRAY_MAX, fill: Boolean = false) {
        if (w <= 0 || h <= 0) return
        if (fill) {
            for (yy in y until y + h) for (xx in x until x + w) setPixel(xx, yy, gray)
            return
        }
        drawLine(x, y, x + w - 1, y, gray)
        drawLine(x, y + h - 1, x + w - 1, y + h - 1, gray)
        drawLine(x, y, x, y + h - 1, gray)
        drawLine(x + w - 1, y, x + w - 1, y + h - 1, gray)
    }

    /**
     * Copy a 1-bit-per-pixel bitmap (row-major, MSB first, rows padded to whole bytes): 1 bits are drawn at [gray],
     * 0 bits are left unchanged.
     *
     * @throws IllegalArgumentException if [data] is shorter than the bitmap
     */
    fun blit(x: Int, y: Int, data: ByteArray, w: Int, h: Int, gray: Int = GRAY_MAX) {
        val stride = (w + 7) / 8
        require(w >= 0 && h >= 0 && data.size >= stride * h) { "bitmap data too short" }
        for (j in 0 until h) for (i in 0 until w) {
            if ((data[j * stride + (i shr 3)].toInt() and (0x80 shr (i and 7))) != 0) setPixel(x + i, y + j, gray)
        }
    }

    /**
     * Copy a 4-bit-per-pixel bitmap in RAM layout (two pixels per byte, low nibble first, rows padded to bytes).
     *
     * @throws IllegalArgumentException if [data] is shorter than the bitmap
     */
    fun blitGray(x: Int, y: Int, data: ByteArray, w: Int, h: Int) {
        val stride = (w + 1) / 2
        require(w >= 0 && h >= 0 && data.size >= stride * h) { "bitmap data too short" }
        for (j in 0 until h) for (i in 0 until w) {
            setPixel(x + i, y + j, ((data[j * stride + (i shr 1)].toInt() and 0xFF) shr (4 * (i and 1))) and 0x0F)
        }
    }

    /**
     * Write only a window of the framebuffer (x and w are widened to even values).
     *
     * @throws IOException if a transfer fails
     */
    fun showRegion(x: Int, y: Int, w: Int, h: Int) {
        val x0 = Math.max(0, x) and 1.inv()
        val x1 = (Math.min(width, x + w) + 1) and 1.inv()
        val y0 = Math.max(0, y)
        val y1 = Math.min(height, y + h)
        if (x1 <= x0 || y1 <= y0) return
        setWindow(x0 shr 1, (x1 shr 1) - 1, y0, y1 - 1)
        val n = (x1 - x0) / 2
        val out = ByteArray(n * (y1 - y0))
        for (r in y0 until y1) System.arraycopy(fb, r * rowBytes + (x0 shr 1), out, (r - y0) * n, n)
        bus.writeData(out, 0, out.size)
    }

    // ---- chip settings --------------------------------------------------------------------

    /** Set the segment current, 0..255. */
    fun setContrast(value: Int) = command(CMD_CONTRAST, value and 0xFF)

    /** Switch the display on (0xAF) or off (0xAE); RAM is kept. */
    fun setDisplay(on: Boolean) = command(if (on) CMD_DISPLAY_ON else CMD_DISPLAY_OFF)

    /** Display off and, when [deep], the internal VDD regulator off (RAM kept but not accessible). */
    fun sleep(deep: Boolean = true) {
        command(CMD_DISPLAY_OFF)
        if (deep) {
            command(CMD_FUNCTION_A, 0x00)
            deepSleep = true
        }
    }

    /** Leave sleep: re-enable the VDD regulator if needed, display on, wait 200 ms. */
    fun wake() {
        if (deepSleep) {
            command(CMD_FUNCTION_A, 0x01)
            deepSleep = false
            sleepMs(1)
        }
        command(CMD_DISPLAY_ON)
        sleepMs(200)
    }

    /** Invert the gray levels (GS0 <-> GS15). */
    fun setInvert(on: Boolean) = command(if (on) 0xA7 else CMD_MODE_NORMAL)

    /**
     * Test modes with the RAM kept: 0 normal, 1 all pixels GS15, 2 all pixels GS0.
     *
     * @throws IllegalArgumentException if mode is out of range
     */
    fun setAllOn(mode: Int = 0) {
        require(mode in 0..2) { "mode must be 0..2" }
        command(CMD_MODE_NORMAL + mode)
    }

    /**
     * Mirror the picture through the re-map register (the framebuffer is unchanged). Horizontal sets the column and
     * nibble remap bits together (`A[1:0] = 11`), vertical sets the COM remap bit `A[4]`.
     */
    fun setFlip(horizontal: Boolean, vertical: Boolean) {
        var r = remapValue and 0x13.inv()
        if (horizontal) r = r or 0x03
        if (vertical) r = r or 0x10
        setRemap(r)
    }

    /** Write the raw re-map byte (`0xA0`); the framebuffer layout assumes horizontal address increment. */
    fun setRemap(value: Int) {
        remapValue = value and 0xFF
        command(CMD_REMAP, remapValue)
    }

    /** Set the display start line (hardware vertical scroll), 0..127. */
    fun setStartLine(line: Int) = command(CMD_START_LINE, line and 0x7F)

    /** Set the vertical display offset, 0..127. */
    fun setDisplayOffset(offset: Int) = command(CMD_OFFSET, offset and 0x7F)

    /** Set the multiplex ratio, 16..128. */
    fun setMultiplex(ratio: Int) {
        require(ratio in 16..128) { "ratio must be 16..128" }
        command(CMD_MULTIPLEX, ratio - 1)
    }

    /** Set the front clock divider (1..16) and oscillator frequency (0..15, higher = faster). */
    fun setClock(divide: Int, osc: Int) {
        require(divide in 1..16 && osc in 0..15) { "divide 1..16, osc 0..15" }
        command(CMD_CLOCK, (osc shl 4) or (divide - 1))
    }

    /** Set the phase 1 and phase 2 lengths in DCLKs, 1..15 each. */
    fun setPhaseLength(phase1: Int, phase2: Int) {
        require(phase1 in 1..15 && phase2 in 1..15) { "phases must be 1..15" }
        command(CMD_PHASE, (phase2 shl 4) or phase1)
    }

    private fun functionB() {
        command(CMD_FUNCTION_B, 0x60 or (if (secondPrecharge) 0x02 else 0) or (if (extVsl) 0x01 else 0))
    }

    /** Enable or disable the second pre-charge and set its period, 1..15 DCLKs. */
    fun setSecondPrecharge(enable: Boolean, period: Int = 4) {
        require(period in 1..15) { "period must be 1..15" }
        secondPrecharge = enable
        functionB()
        command(CMD_PRECHARGE2, period)
    }

    /** Set the pre-charge voltage level, 0..8. */
    fun setPrechargeVoltage(value: Int) {
        require(value in 0..8) { "value must be 0..8" }
        command(CMD_PRECHARGE_V, value)
    }

    /** Set the VCOMH deselect level, 0..7. */
    fun setVcomh(value: Int) {
        require(value in 0..7) { "value must be 0..7" }
        command(CMD_VCOMH, value)
    }

    /**
     * Set the gray-scale table (GS1..GS15 pulse widths, 15 values 1..63, strictly increasing), or restore the linear
     * table when [widths] is null.
     *
     * @throws IllegalArgumentException if the table is invalid
     */
    fun setGrayTable(widths: IntArray? = null) {
        if (widths == null) {
            command(CMD_GRAY_LINEAR)
            return
        }
        require(widths.size == 15) { "gray table needs 15 values" }
        var prev = 0
        for (w in widths) {
            require(w > prev && w <= 63) { "gray table must be strictly increasing, 1..63" }
            prev = w
        }
        command(CMD_GRAY_TABLE, *widths)
    }

    /** Select the internal VDD regulator (needs VCI > 2.6 V) or an external VDD. */
    fun setVddRegulator(internal: Boolean) = command(CMD_FUNCTION_A, if (internal) 1 else 0)

    /** Select an external VSL. */
    fun setExternalVsl(external: Boolean) {
        extVsl = external
        functionB()
    }

    /** Set the GPIO pins: 0 input disabled, 1 input enabled, 2 output low, 3 output high. */
    fun setGpio(mode: Int) {
        require(mode in 0..3) { "mode must be 0..3" }
        command(CMD_GPIO, mode)
    }

    /** Lock (0x16) or unlock (0x12) the command interface. */
    fun setCommandLock(lock: Boolean) = command(CMD_LOCK, if (lock) 0x16 else 0x12)

    /**
     * Configure the continuous horizontal scroll (one column per step); start it with [scrollStart]. [interval] is the
     * step interval code 0..7 (0 = 6 frames, 1 = 32, 2 = 64, 3 = 256, 4 = 3, 5 = 4, 6 = 5, 7 = 2 frames).
     *
     * @throws IllegalArgumentException if interval is out of range
     */
    fun setScrollHorizontal(right: Boolean, startRow: Int, endRow: Int, interval: Int, startCol: Int = 0, endCol: Int = 63) {
        require(interval in 0..7) { "interval must be 0..7" }
        command(if (right) 0x26 else 0x27, 0x00, startRow, interval, endRow, startCol, endCol, 0x00)
    }

    /** Activate the scroll (`0x2F`). */
    fun scrollStart() = command(0x2F)

    /** Deactivate the scroll (`0x2E`) and rewrite the RAM from the framebuffer. */
    fun scrollStop() {
        command(0x2E)
        show()
    }

    /** Send raw bytes as one command stream. */
    fun sendCommand(vararg values: Int) = command(*values)
}
