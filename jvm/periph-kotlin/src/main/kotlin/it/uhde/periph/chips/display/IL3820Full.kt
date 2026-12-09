package it.uhde.periph.chips.display

import it.uhde.periph.connection.DisplayConn
import java.io.IOException
import kotlin.math.abs

/**
 * IL3820 black/white e-paper controller — full driver.
 *
 * Extends [IL3820Minimal] with drawing helpers, RAM-window updates, temperature
 * (host value or external I2C sensor), the initial display stage, mirroring and
 * gate scan order, gate/source/VCOM voltages, frame timing, non-overlap, border,
 * soft start, a user waveform and a raw command.
 *
 * @param connection display connection
 * @param width pixels per row, 1..240
 * @param height rows, 16..320
 * @param busyTimeoutMs limit for every BUSY wait, `<= 0` for no limit
 */
open class IL3820Full @JvmOverloads constructor(
    connection: DisplayConn,
    width: Int = MAX_WIDTH,
    height: Int = MAX_HEIGHT,
    busyTimeoutMs: Long = 30_000L,
) : IL3820Minimal(connection, width, height, busyTimeoutMs) {

    private companion object {
        /** Round a non-negative step count half up. */
        fun steps(v: Double): Int = (v + 0.5).toInt()

    }

    // ---- framebuffer -------------------------------------------------------------------

    /**
     * Colour of one framebuffer pixel: [BLACK] or [WHITE] ([BLACK] when out of range).
     *
     * @param x column
     * @param y row
     */
    fun getPixel(x: Int, y: Int): Int {
        if (x < 0 || y < 0 || x >= width || y >= height) return BLACK
        val index = y * rowBytes + (x shr 3)
        val mask = 0x80 shr (x and 7)
        return if ((fb[index].toInt() and mask) != 0) WHITE else BLACK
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
     * Run the display update again from the current RAM. The RAM is not rewritten
     * for the update itself (the history buffer is synchronised afterwards, as in
     * [show]). After `sleep()` the RAM content is undefined: use [show].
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
     * @param enabled `true` sends 0x1D (load the temperature register from the
     *   sensor) instead of writing the temperature register; `false` (default)
     *   uses [setTemperature]
     */
    fun useExternalSensor(enabled: Boolean) {
        external = enabled
    }

    /**
     * Include or skip the initial display stage of the update. The stage drives
     * every pixel to a fixed grey state first (a full-screen flash on most
     * panels). Skipping it gives a faster, differential update and needs a correct
     * history buffer (never after deep sleep or a power cycle).
     *
     * @param enabled `true` (default) includes it, `false` skips it
     */
    fun setInitialDisplay(enabled: Boolean) {
        showInitial = enabled
    }

    /**
     * Display update control 1 (0x21): initial update option and OLD-RAM bypass.
     *
     * @param option initial update option 0..3 (A[1:0]; 1 = GS0 to GS1 is the power-on value)
     * @param bypass `true` replaces the history buffer with a constant (A[7])
     * @param bypassValue the constant, 0 or 1 (A[4])
     */
    fun setInitialUpdate(option: Int, bypass: Boolean, bypassValue: Int) {
        updateCtrl1 = (if (bypass) 0x80 else 0) or (if (bypassValue and 1 != 0) 0x10 else 0) or (option and 0x03)
        command(CMD_UPDATE_CTRL1, updateCtrl1)
    }

    /**
     * Hardware reset and initialisation (exit from deep sleep). The framebuffer,
     * temperature, flip, gate scan, initial update control and a user waveform
     * are kept (the waveform is sent again). The RAM is undefined afterwards: the
     * next [show] rewrites it.
     */
    fun wake() {
        wakeUp()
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

    /**
     * Gate driving voltages VGH and VGL (command 0x03).
     *
     * @param vgh 15.0..22.0 V in 0.5 V steps (clamped)
     * @param vgl -15.0..-20.0 V in 0.5 V steps (clamped)
     */
    fun setGateVoltage(vgh: Double, vgl: Double) {
        command(CMD_GATE_VOLTAGE, (steps((vgh.coerceIn(15.0, 22.0) - 15.0) / 0.5) shl 4)
            or steps((-vgl.coerceIn(-20.0, -15.0) - 15.0) / 0.5))
    }

    /** Source driving voltage VSH = -VSL (command 0x04), 10.0..17.0 V in 0.5 V steps (clamped). */
    fun setSourceVoltage(volts: Double) {
        command(CMD_SOURCE_VOLTAGE, steps((volts.coerceIn(10.0, 17.0) - 10.0) / 0.5))
    }

    /** VCOM register (command 0x2C), raw value; the datasheet gives no code table. */
    fun setVcom(code: Int) {
        command(CMD_VCOM, code and 0xFF)
    }

    /**
     * Frame rate: dummy line period (0x3A) and gate line width (0x3B).
     *
     * @param dummyLines 0..127 (default 2)
     * @param gateWidth 0..15 (default 8 = 62 µs)
     */
    fun setFrameTiming(dummyLines: Int, gateWidth: Int) {
        command(CMD_DUMMY_LINE, dummyLines and 0x7F)
        command(CMD_GATE_WIDTH, gateWidth and 0x0F)
    }

    /**
     * Gate/source non-overlap period (command 0x0B).
     *
     * @param clocks oscillator clocks, even, 4..28 (clamped, default 10)
     */
    fun setNonOverlap(clocks: Int) {
        command(CMD_NON_OVERLAP, clocks.coerceIn(4, 28) / 2)
    }

    /** Border waveform control (command 0x3C, 0x33 after initialisation). */
    fun setBorder(value: Int) {
        command(CMD_BORDER, value)
    }

    /** Booster soft start (command 0x0C): phase 1, 2 and 3 settings (bit 7 = 1 in each). */
    fun setSoftStart(a: Int, b: Int, c: Int) {
        command(CMD_SOFT_START, a, b, c)
    }

    /**
     * Load a user waveform. Subsequent updates skip the temperature and LUT load
     * stages and run the clock / charge-pump / display sequence only;
     * [useOtpWaveform] returns to the OTP waveform. The waveform is sent again
     * after [wake].
     *
     * @param lut 30 bytes (waveform setting bytes 0..29, command 0x32): 20
     *   voltage-select bytes followed by 10 phase-length bytes
     * @throws IllegalArgumentException for any other length
     */
    fun writeLut(lut: ByteArray) {
        require(lut.size == 30) { "lut must be 30 bytes" }
        userLut = lut.copyOf()
        command(CMD_LUT, lut)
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
