package it.uhde.periph.chips.display

import it.uhde.periph.connection.DisplayConn
import java.io.IOException
import kotlin.math.abs

/**
 * IL0376F black/white/red e-paper controller — full driver.
 *
 * Extends [Il0376fMinimal] with drawing helpers, pixel mode / scan direction,
 * power, VCOM, frame rate, soft start, CDI, temperature-sensor source,
 * waveform replacement and the read commands (status, temperature, revision,
 * VCOM, low power). The chip has no partial window, deep sleep, auto sequence
 * or OTP.
 *
 * Register layouts follow the IL0376F datasheet; see `specs/display/il0376f.md`. The `read*`
 * methods need a half-duplex wire mode; with a SIMPLEX connection they throw
 * [UnsupportedOperationException].
 *
 * @param connection display connection
 * @param waveform the eight 15-byte LUTs (120 bytes)
 * @param width pixels per row, even, 2..200
 * @param height rows, 1..300
 * @param busyTimeoutMs limit for every BUSY_N wait, `<= 0` for no limit
 */
open class Il0376fFull @JvmOverloads constructor(
    connection: DisplayConn,
    waveform: ByteArray,
    width: Int = MAX_WIDTH,
    height: Int = MAX_HEIGHT,
    busyTimeoutMs: Long = 30_000L,
) : Il0376fMinimal(connection, waveform, width, height, busyTimeoutMs) {

    private companion object {
        fun code(value: Double, base: Double, step: Double, maxCode: Int): Int =
            ((value - base) / step + 0.5).toInt().coerceIn(0, maxCode)

        /** PLL frame rate in Hz, [M - 1][N - 1] (power-on M = 5, N = 2 = 50 Hz). */
        val PLL_RATES = arrayOf(
            intArrayOf(20, 10, 7, 5, 4, 3, 3),
            intArrayOf(39, 20, 13, 10, 8, 7, 6),
            intArrayOf(59, 29, 20, 15, 12, 10, 8),
            intArrayOf(78, 39, 26, 20, 16, 13, 11),
            intArrayOf(98, 50, 33, 24, 20, 16, 14),
            intArrayOf(117, 59, 39, 29, 23, 20, 17),
            intArrayOf(137, 68, 46, 34, 27, 23, 20),
        )
    }

    // ---- framebuffer -------------------------------------------------------------------

    /**
     * Colour of one framebuffer pixel: [BLACK], [GRAY1], [GRAY2], [WHITE] or [RED] ([BLACK] when out of range).
     *
     * @param x column
     * @param y row
     */
    fun getPixel(x: Int, y: Int): Int {
        if (x < 0 || y < 0 || x >= width || y >= height) return BLACK
        val r = red
        if (r != null && (r[y * redRowBytes + (x shr 3)].toInt() and (0x80 shr (x and 7))) != 0) return RED
        return (bw[y * bwRowBytes + (x shr 2)].toInt() shr (6 - 2 * (x and 3))) and 3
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
     * Copy a 1-bit-per-pixel bitmap (row-major, MSB-first, rows padded to
     * whole bytes) into the framebuffer. Set bits are drawn in [color], clear
     * bits leave the framebuffer unchanged.
     */
    fun blit(x: Int, y: Int, data: ByteArray, w: Int, h: Int, color: Int = BLACK) {
        if (w <= 0 || h <= 0) return
        val rb = (w + 7) / 8
        for (j in 0 until h) {
            for (i in 0 until w) {
                if ((data[j * rb + (i shr 3)].toInt() and (0x80 shr (i and 7))) != 0) setPixel(x + i, y + j, color)
            }
        }
    }

    // ---- updates -----------------------------------------------------------------------

    /** Hardware reset and initialisation (LUTs rewritten). Framebuffers are kept. */
    public override fun wake() = super.wake()

    /**
     * Wait for BUSY_N to go high.
     *
     * @param timeoutMs limit in milliseconds, `<= 0` for no limit
     * @return `true` when ready, `false` on timeout
     */
    fun waitBusy(timeoutMs: Long = busyTimeoutMs): Boolean = connection.waitBusy(false, timeoutMs)

    // ---- settings ----------------------------------------------------------------------

    private fun writePsr() = connection.sendCommand(CMD_PSR, byteArrayOf(psr.toByte()))

    /**
     * Pixel mode (`PSR.KWR`): [MODE_KW] (default, `KWR = 1`, LUT1 only) or
     * [MODE_KWR] (`KWR = 0`, LUT1 + LUT2; makes [RED] available and allocates
     * the red plane). The framebuffer is kept.
     */
    fun setMode(mode: Int) {
        if (mode == MODE_KWR) {
            if (red == null) red = ByteArray(redSize)
            pixelMode = MODE_KWR
            psr = psr and 0x10.inv()
        } else {
            pixelMode = MODE_KW
            psr = psr or 0x10
        }
        writePsr()
    }

    /**
     * Replace the eight LUTs (0x20..0x27) and write them now.
     *
     * @param waveform 120 bytes
     * @throws IllegalArgumentException if the waveform is not 120 bytes
     */
    fun setWaveform(waveform: ByteArray) {
        require(waveform.size == WAVEFORM_SIZE) { "waveform must be $WAVEFORM_SIZE bytes" }
        lutData = waveform.copyOf()
        writeLuts()
    }

    /** Mirror the picture: [horizontal] clears SHL, [vertical] clears UD. The framebuffer is unchanged. */
    fun setFlip(horizontal: Boolean, vertical: Boolean) {
        psr = if (horizontal) psr and 0x04.inv() else psr or 0x04
        psr = if (vertical) psr and 0x08.inv() else psr or 0x08
        writePsr()
    }

    /**
     * Power setting (`PWR`, internal DC-DC); kept across [wake].
     *
     * Advanced: the values must match the panel vendor's; a wrong set can
     * drive the panel outside its rating.
     *
     * @param rvshls source supply selection 0..3 (0 = +2.4..8 V / -2.4..-8 V,
     *   1 = +2.4..8 V / -15 V, 2 = +15 V / -2.4..-8 V, 3 = +15 V / -15 V)
     * @param vgh gate high level, 17..20 V (VGL = -(VGH - 0.7))
     * @param vdps red-LUT positive source level, 2.4..8.0 V (0.2 V steps)
     * @param vdns red-LUT negative source level, -2.4..-8.0 V
     */
    fun setPower(rvshls: Int, vgh: Double, vdps: Double, vdns: Double) {
        pwr = byteArrayOf(
            (((rvshls and 3) shl 2) or 0x03).toByte(),
            ((20.0 - vgh + 0.5).toInt().coerceIn(0, 3)).toByte(),
            code(vdps, 2.4, 0.2, 0x1C).toByte(),
            code(-vdns, 2.4, 0.2, 0x1C).toByte(),
        )
        connection.sendCommand(CMD_PWR, pwr.copyOf())
    }

    /** VCOM_DC (`VDCS`): 0 .. -6.3 V in 0.1 V steps. */
    fun setVcomDc(volts: Double) {
        connection.sendCommand(CMD_VDCS, byteArrayOf(code(-volts, 0.0, 0.1, 0x3F).toByte()))
    }

    /** Frame rate (`PLL`): the nearest rate of the datasheet's M/N table, 3..137 Hz. */
    fun setFrameRate(hz: Int) {
        var bm = 5
        var bn = 2
        var best = Int.MAX_VALUE
        for (m in 1..7) {
            for (n in 1..7) {
                val d = abs(PLL_RATES[m - 1][n - 1] - hz)
                if (d < best) { best = d; bm = m; bn = n }
            }
        }
        connection.sendCommand(CMD_PLL, byteArrayOf(((bm shl 3) or bn).toByte()))
    }

    /** Booster soft start (`BTST`): phase A, B, C bytes. */
    fun setSoftStart(a: Int, b: Int, c: Int) {
        connection.sendCommand(CMD_BTST, byteArrayOf(a.toByte(), b.toByte(), c.toByte()))
    }

    /**
     * VCOM and data interval (`CDI`); kept across [wake].
     *
     * @param cdi interval code, 0..15 (7 = 10 hsync, the power-on value)
     * @param borderFloating `true` floats the border (SD_BDHZ)
     * @param ddx data polarity: 1 (default, 00 = black, 11 = white) or 0 (reversed;
     *   the driver then inverts its black/white stream)
     */
    fun setInterval(cdi: Int, borderFloating: Boolean = false, ddx: Int = 1) {
        this.ddx = if (ddx != 0) 1 else 0
        this.cdi = (if (borderFloating) 0x20 else 0x00) or (this.ddx shl 4) or (cdi and 0x0F)
        connection.sendCommand(CMD_CDI, byteArrayOf(this.cdi.toByte()))
    }

    /**
     * Temperature sensor source (`TSE`); kept across [wake]. The chip has no
     * OTP waveform, so the sensor is not needed for updates.
     *
     * @param external `true` selects the external LM75 (0x80, the
     *   initialisation default), `false` the internal sensor
     */
    fun setTemperatureSensor(external: Boolean) {
        tse = if (external) 0x80 else 0x00
        connection.sendCommand(CMD_TSE, byteArrayOf(tse.toByte()))
    }

    /** Send a raw command and parameters (escape hatch). */
    fun sendCommand(command: Int, data: ByteArray) {
        connection.sendCommand(command, data)
    }

    // ---- reads (half-duplex wiring only) -----------------------------------------------

    private fun read(cmd: Int, length: Int): ByteArray {
        connection.sendCommand(cmd, ByteArray(0))
        return connection.readData(length)
    }

    /** Read `FLG`: bit 5 I2C_ERR, 4 I2C_BUSYN, 3 data_flag, 2 PON, 1 POF, 0 BUSY_N. */
    fun readStatus(): Int = read(CMD_FLG, 1)[0].toInt() and 0xFF

    /**
     * Read the temperature sensor (`TSC`); the driver powers on around the read
     * when the DC-DC is off. With the external sensor selected (the
     * initialisation default) the value is the LM75 reading D[10:0] / 8 in
     * whole degrees Celsius; with the internal sensor it is the raw TS[3:0]
     * code (the datasheet layout is unclear).
     */
    fun readTemperature(): Int {
        val wasOn = powered
        if (!wasOn) powerOn()
        val b = read(CMD_TSC, 2)
        if (!wasOn) powerOff()
        if ((tse and 0x80) != 0) {
            var v = (((b[0].toInt() and 0xFF) shl 8) or (b[1].toInt() and 0xFF)) shr 5
            if (v > 1023) v -= 2048
            return Math.floorDiv(v, 8)
        }
        return b[0].toInt() and 0x0F
    }

    /** Read `REV` (one byte). */
    fun readRevision(): Int = read(CMD_REV, 1)[0].toInt() and 0xFF

    /** Read the measured VCOM (`VV`): -0.1 V x VV[5:0]. */
    fun readVcom(): Double = -0.1 * (read(CMD_VV, 1)[0].toInt() and 0x3F)

    /** Read low-power detection (`LPD`): `true` when the supply is low (VDD < 2.5 V). */
    fun readLowPower(): Boolean = (read(CMD_LPD, 1)[0].toInt() and 1) == 0
}
