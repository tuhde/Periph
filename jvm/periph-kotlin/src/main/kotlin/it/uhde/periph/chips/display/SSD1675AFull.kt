package it.uhde.periph.chips.display

import it.uhde.periph.connection.DisplayConn
import java.io.IOException
import kotlin.math.abs

/**
 * SSD1675A / IL3897 black/white/red e-paper controller — full driver.
 *
 * Extends [SSD1675AMinimal] with drawing helpers, RAM-window updates, temperature
 * (host value or external I2C sensor), mirroring and gate scan order,
 * gate/source/VCOM voltages, frame timing, border, soft start, a user waveform
 * and a raw command.
 *
 * @param connection display connection
 * @param width pixels per row, 1..160
 * @param height rows, 16..296
 * @param busyTimeoutMs limit for every BUSY wait, `<= 0` for no limit
 */
open class SSD1675AFull @JvmOverloads constructor(
    connection: DisplayConn,
    width: Int = MAX_WIDTH,
    height: Int = MAX_HEIGHT,
    busyTimeoutMs: Long = 30_000L,
) : SSD1675AMinimal(connection, width, height, busyTimeoutMs) {

    private companion object {
        /** Round a non-negative step count half up. */
        fun steps(v: Double): Int = (v + 0.5).toInt()

        /** VCOM register codes for -0.2 V (index 0) to -3.0 V (index 28) in 0.1 V steps. */
        val VCOM_CODES = intArrayOf(
            0x08, 0x0B, 0x10, 0x14, 0x17, 0x1B, 0x20, 0x24, 0x28, 0x2C, 0x2F, 0x34, 0x37, 0x3C, 0x40,
            0x44, 0x48, 0x4B, 0x50, 0x54, 0x58, 0x5B, 0x5F, 0x64, 0x68, 0x6C, 0x6F, 0x73, 0x78,
        )

        fun vshCode(volts: Double): Int {
            val v = volts.coerceIn(2.4, 18.0)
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

    /**
     * Set the temperature that selects the OTP waveform. The chip has no
     * temperature sensor: the value is written to the temperature register
     * (0x1A) before every OTP-waveform update. Nothing is sent now.
     *
     * @param celsius -128.0..127.9375 °C (clamped), default 25.0
     */
    fun setTemperature(celsius: Double) {
        tempCelsius = celsius.coerceIn(-128.0, 127.9375)
    }

    /**
     * Load the temperature from an I2C sensor on TSCL/TSDA.
     *
     * @param enabled `true` uses update sequence 0xB0 instead of the temperature
     *   register; `false` (default) uses [setTemperature]
     */
    fun useExternalSensor(enabled: Boolean) {
        external = enabled
    }

    /**
     * Hardware reset and initialisation (exit from deep sleep). Framebuffers,
     * temperature, flip, gate scan and a user waveform are kept (the waveform is
     * sent again).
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
     * @param start first scanned gate line (command 0x0F), 0 by default
     */
    @JvmOverloads
    fun setGateScan(gd: Boolean, sm: Boolean, tb: Boolean, start: Int = 0) {
        gateScan = (if (gd) 0x04 else 0) or (if (sm) 0x02 else 0) or (if (tb) 0x01 else 0)
        gateStart = start.coerceIn(0, height - 1)
        writeDriverOutput()
        if (gateStart == 0) command(CMD_GATE_START, 0, 0)
    }

    /** Gate driving voltage VGH, 10.0..21.0 V in 0.5 V steps (clamped). */
    fun setGateVoltage(volts: Double) {
        command(CMD_GATE_VOLTAGE, 3 + steps((volts.coerceIn(10.0, 21.0) - 10.0) / 0.5))
    }

    /**
     * Source driving voltages.
     *
     * @param vsh1 2.4..18.0 V (0.1 V steps up to 8.8 V, 0.2 V from 9.0 V)
     * @param vsh2 2.4..18.0 V, same steps
     * @param vsl -9.0..-18.0 V in 0.5 V steps (clamped)
     */
    fun setSourceVoltage(vsh1: Double, vsh2: Double, vsl: Double) {
        val vslCode = 0x1A + 2 * steps((-9.0 - vsl.coerceIn(-18.0, -9.0)) / 0.5)
        command(CMD_SOURCE_VOLTAGE, vshCode(vsh1), vshCode(vsh2), vslCode)
    }

    /** VCOM voltage, -0.2..-3.0 V; the nearest entry of the datasheet table is used. */
    fun setVcom(volts: Double) {
        command(CMD_VCOM, VCOM_CODES[steps((-0.2 - volts.coerceIn(-3.0, -0.2)) / 0.1)])
    }

    /**
     * Frame rate: dummy line period (0x3A) and gate line width (0x3B).
     *
     * @param dummyLines 0..127 (default 48)
     * @param gateWidth 0..15 (default 10; 50 Hz with 48 dummy lines at 296 lines)
     */
    fun setFrameTiming(dummyLines: Int, gateWidth: Int) {
        command(CMD_DUMMY_LINE, dummyLines and 0x7F)
        command(CMD_GATE_WIDTH, gateWidth and 0x0F)
    }

    /** Border waveform control (command 0x3C, 0x05 after initialisation). */
    fun setBorder(value: Int) {
        command(CMD_BORDER, value)
    }

    /** Booster soft start (command 0x0C): phase 1..3 settings and durations. */
    fun setSoftStart(a: Int, b: Int, c: Int, d: Int) {
        command(CMD_SOFT_START, a, b, c, d)
    }

    /**
     * Load a user waveform. Subsequent updates skip the OTP waveform load and run
     * the display sequence only; [useOtpWaveform] returns to the OTP waveform. The
     * waveform is sent again after [wake].
     *
     * @param lut 70 bytes (waveform setting bytes 0..69, command 0x32), or 76 bytes,
     *   where the last six set VGH (0x03), VSH1, VSH2 and VSL (0x04), the dummy line
     *   period (0x3A) and the gate line width (0x3B)
     * @throws IllegalArgumentException for any other length
     */
    fun writeLut(lut: ByteArray) {
        require(lut.size == 70 || lut.size == 76) { "lut must be 70 or 76 bytes" }
        userLut = lut.copyOf()
        sendLut(lut)
    }

    /** Return to the OTP waveform selected by the temperature. */
    fun useOtpWaveform() {
        userLut = null
    }

    /** Send a raw command and parameters (escape hatch); no BUSY wait. */
    @JvmOverloads
    fun sendCommand(cmd: Int, data: ByteArray = ByteArray(0)) {
        command(cmd, data)
    }
}
