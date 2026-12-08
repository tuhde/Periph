package it.uhde.periph.chips.display

import it.uhde.periph.connection.DisplayConn
import java.io.IOException
import kotlin.math.abs

/**
 * SSD1680 black/white/red e-paper controller — full driver.
 *
 * Extends [SSD1680Minimal] with drawing helpers, RAM-window updates, update mode,
 * mirroring and gate scan order, gate/source/VCOM voltages, border, soft start,
 * temperature sensor, a user waveform and a raw command.
 *
 * @param connection display connection
 * @param width pixels per row, a multiple of 8, 8..176
 * @param height rows, 1..296
 * @param busyTimeoutMs limit for every BUSY wait, `<= 0` for no limit
 */
open class SSD1680Full @JvmOverloads constructor(
    connection: DisplayConn,
    width: Int = MAX_WIDTH,
    height: Int = MAX_HEIGHT,
    busyTimeoutMs: Long = 30_000L,
) : SSD1680Minimal(connection, width, height, busyTimeoutMs) {

    private companion object {
        /** Round a non-negative step count half up. */
        fun steps(v: Double): Int = (v + 0.5).toInt()

        fun vshCode(volts: Double): Int {
            val v = volts.coerceIn(2.4, 17.0)
            return if (v < 8.9) 0x8E + steps((minOf(v, 8.8) - 2.4) / 0.1)
            else 0x23 + steps((maxOf(v, 9.0) - 9.0) / 0.2)
        }
    }

    // ---- framebuffer -------------------------------------------------------------------

    /**
     * Colour of one framebuffer pixel: [BLACK], [WHITE] or [RED] ([BLACK] when out of range).
     *
     * @param x column
     * @param y row
     */
    fun getPixel(x: Int, y: Int): Int {
        if (x < 0 || y < 0 || x >= width || y >= height) return BLACK
        val index = y * rowBytes + (x shr 3)
        val mask = 0x80 shr (x and 7)
        val r = red
        if (r != null && (r[index].toInt() and mask) != 0) return RED
        return if ((bw[index].toInt() and mask) != 0) WHITE else BLACK
    }

    /** Bresenham line into the framebuffer. */
    fun drawLine(x0: Int, y0: Int, x1: Int, y1: Int, color: Int = BLACK) {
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

    /** Rectangle outline or, with [fill], a filled rectangle into the framebuffer. */
    fun drawRect(x: Int, y: Int, w: Int, h: Int, color: Int = BLACK, fill: Boolean = false) {
        if (w <= 0 || h <= 0) return
        if (fill) {
            for (j in 0 until h) for (i in 0 until w) setPixel(x + i, y + j, color)
            return
        }
        drawLine(x, y, x + w - 1, y, color)
        drawLine(x, y + h - 1, x + w - 1, y + h - 1, color)
        drawLine(x, y, x, y + h - 1, color)
        drawLine(x + w - 1, y, x + w - 1, y + h - 1, color)
    }

    /**
     * Copy a 1-bit-per-pixel bitmap (row-major, MSB-first, rows padded to whole
     * bytes) into the framebuffer. Set bits are drawn in [color], clear bits
     * leave the framebuffer unchanged.
     */
    fun blit(x: Int, y: Int, data: ByteArray, w: Int, h: Int, color: Int = BLACK) {
        if (w <= 0 || h <= 0) return
        val rb = (w + 7) / 8
        for (j in 0 until h) {
            for (i in 0 until w) {
                if ((data[j * rb + (i shr 3)].toInt() and (0x80 shr (i and 7))) != 0) {
                    setPixel(x + i, y + j, color)
                }
            }
        }
    }

    // ---- updates ------------------------------------------------------------------------

    /**
     * Write only the RAM window covering a region, then run a full update. x and w
     * are widened to whole 8-pixel columns and the region is clipped to the panel.
     * Saves SPI time, not refresh time; call [show] once first.
     *
     * @throws IllegalArgumentException if the region is empty or outside the panel
     * @throws IOException on a bus error or BUSY timeout
     */
    fun showRegion(x: Int, y: Int, w: Int, h: Int) {
        require(w > 0 && h > 0) { "empty window" }
        val left = maxOf(x, 0)
        val top = maxOf(y, 0)
        val cols = w + minOf(x, 0)
        val rows = h + minOf(y, 0)
        require(left < width && top < height && cols > 0 && rows > 0) { "window outside the panel" }
        val bx0 = left shr 3
        val bx1 = minOf(left + cols - 1, width - 1) shr 3
        val y1 = minOf(top + rows - 1, height - 1)
        if (asleep) wakeUp()
        setWindow(bx0, bx1, top, y1)
        writeWindow(bx0, bx1, top, y1)
        setWindow(0, rowBytes - 1, 0, height - 1)
        update()
    }

    /**
     * Run the display update again from the current RAM without writing it. After
     * `sleep(false)` the RAM content is undefined: use [show].
     */
    fun refresh() {
        if (asleep) wakeUp()
        update()
    }

    /** Select the waveform kind of subsequent updates: [MODE_COLOR] (default) or [MODE_BW]. */
    fun setUpdateMode(updateMode: Int) {
        mode = if (updateMode == MODE_BW) MODE_BW else MODE_COLOR
    }

    /**
     * Hardware reset and initialisation (exit from deep sleep). Framebuffers,
     * update mode, flip and gate scan order are kept.
     */
    fun wake() {
        wakeUp()
    }

    /**
     * Enter deep sleep.
     *
     * @param retainRam `true` selects mode 1 (RAM retained), `false` mode 2
     */
    fun sleep(retainRam: Boolean) {
        deepSleep(if (retainRam) 0x01 else 0x03)
    }

    /**
     * Wait for BUSY to go low.
     *
     * @param timeoutMs limit in milliseconds, `<= 0` for no limit
     * @throws IOException if BUSY stays high longer than the limit
     */
    @JvmOverloads
    fun waitBusy(timeoutMs: Long = busyTimeoutMs) {
        waitReady(timeoutMs)
    }

    // ---- settings -----------------------------------------------------------------------

    /** Mirror the picture from the next [show] on; the framebuffer is unchanged. */
    fun setFlip(horizontal: Boolean, vertical: Boolean) {
        flipH = horizontal
        flipV = vertical
        writeDataEntry()
        setWindow(0, rowBytes - 1, 0, height - 1)
        setCounters(0, 0)
    }

    /**
     * Gate scan order and direction (driver output control B[2:0]).
     *
     * @param gd first output gate line
     * @param sm interlaced scan order
     * @param tb scan from the last gate line to the first
     */
    fun setGateScan(gd: Boolean, sm: Boolean, tb: Boolean) {
        gateScan = (if (gd) 0x04 else 0) or (if (sm) 0x02 else 0) or (if (tb) 0x01 else 0)
        writeDriverOutput()
    }

    /** Gate driving voltage VGH, 10.0..20.0 V in 0.5 V steps (clamped). */
    fun setGateVoltage(volts: Double) {
        command(CMD_GATE_VOLTAGE, 3 + steps((volts.coerceIn(10.0, 20.0) - 10.0) / 0.5))
    }

    /**
     * Source driving voltages.
     *
     * @param vsh1 2.4..17.0 V (0.1 V steps up to 8.8 V, 0.2 V from 9.0 V), >= vsh2
     * @param vsh2 2.4..17.0 V, same steps
     * @param vsl -5.0..-17.0 V in 0.5 V steps
     * @throws IllegalArgumentException if vsh1 is lower than vsh2
     */
    fun setSourceVoltage(vsh1: Double, vsh2: Double, vsl: Double) {
        require(vsh1 >= vsh2) { "vsh1 must not be lower than vsh2" }
        val vslCode = 0x0A + 2 * steps((-5.0 - vsl.coerceIn(-17.0, -5.0)) / 0.5)
        command(CMD_SOURCE_VOLTAGE, vshCode(vsh1), vshCode(vsh2), vslCode)
    }

    /** VCOM voltage, -0.2..-3.0 V in 0.1 V steps (clamped). */
    fun setVcom(volts: Double) {
        command(CMD_VCOM, 0x08 + 4 * steps((-0.2 - volts.coerceIn(-3.0, -0.2)) / 0.1))
    }

    /** Border waveform control (command 0x3C, 0x05 after initialisation). */
    fun setBorder(value: Int) {
        command(CMD_BORDER, value)
    }

    /** Booster soft start (command 0x0C): phase 1..3 settings and durations. */
    fun setSoftStart(a: Int, b: Int, c: Int, d: Int) {
        command(CMD_SOFT_START, a, b, c, d)
    }

    /** Select the on-chip (`true`) or an external I2C temperature sensor. */
    fun setTemperatureSensor(internal: Boolean) {
        command(CMD_TEMP_SENSOR, if (internal) 0x80 else 0x48)
    }

    /** Write the temperature register (12 bit, 1/16 °C), -128.0..127.9375 °C (clamped). */
    fun writeTemperature(celsius: Double) {
        val value = ((celsius.coerceIn(-128.0, 127.9375) * 16 + 2048.5).toInt() - 2048) and 0xFFF
        command(CMD_WRITE_TEMP, (value shr 4) and 0xFF, (value and 0x0F) shl 4)
    }

    /** Source output range: `false` for S0..S175, `true` for S8..S167. */
    fun setSourceOutputMode(narrow: Boolean) {
        command(CMD_UPDATE_CTRL1, 0x00, if (narrow) 0x80 else 0x00)
    }

    /**
     * Load a user waveform. Subsequent updates use the display-only sequence
     * (0xC7 / 0xCF), which keeps it; [wake] returns to the OTP waveform.
     *
     * @param lut 153 bytes, or 159 where the last six set the end option, VGH,
     *   VSH1, VSH2, VSL and VCOM
     * @throws IllegalArgumentException for any other length
     */
    fun writeLut(lut: ByteArray) {
        require(lut.size == 153 || lut.size == 159) { "lut must be 153 or 159 bytes" }
        command(CMD_LUT, lut.copyOfRange(0, 153))
        if (lut.size == 159) {
            command(CMD_END_OPTION, lut.copyOfRange(153, 154))
            command(CMD_GATE_VOLTAGE, lut.copyOfRange(154, 155))
            command(CMD_SOURCE_VOLTAGE, lut.copyOfRange(155, 158))
            command(CMD_VCOM, lut.copyOfRange(158, 159))
        }
        userLut = true
    }

    /** Send a raw command and parameters (escape hatch); no BUSY wait. */
    @JvmOverloads
    fun sendCommand(cmd: Int, data: ByteArray = ByteArray(0)) {
        command(cmd, data)
    }
}
