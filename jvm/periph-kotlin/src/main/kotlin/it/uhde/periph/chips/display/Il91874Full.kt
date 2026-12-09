package it.uhde.periph.chips.display

import it.uhde.periph.connection.DisplayConn
import java.io.IOException
import kotlin.math.abs

/**
 * IL91874 black/white e-paper controller — full driver.
 *
 * Extends [Il91874Minimal] with drawing helpers, the partial-window update
 * (`PDTM1` / `PDTM2` / `PDRF`), pixel mode / scan direction, power, VCOM and
 * power-off settings, oscillator, user LUTs and the read commands (status,
 * temperature, revision, VCOM, low power, OTP).
 *
 * Register layouts follow the IL91874 datasheet; see `specs/display/il91874.md`. The `read*`
 * methods need a half-duplex wire mode; with a SIMPLEX connection they throw
 * [UnsupportedOperationException].
 *
 * @param connection display connection
 * @param width pixels per row, even, 2..320
 * @param height rows, 1..300
 * @param busyTimeoutMs limit for every BUSY_N wait, `<= 0` for no limit
 */
open class Il91874Full @JvmOverloads constructor(
    connection: DisplayConn,
    width: Int = MAX_WIDTH,
    height: Int = MAX_HEIGHT,
    busyTimeoutMs: Long = 30_000L,
) : Il91874Minimal(connection, width, height, busyTimeoutMs) {

    private companion object {
        fun code(value: Double, base: Double, step: Double, maxCode: Int): Int =
            ((value - base) / step + 0.5).toInt().coerceIn(0, maxCode)
    }

    // ---- framebuffer -------------------------------------------------------------------

    /**
     * Colour of one framebuffer pixel: [BLACK], [WHITE] or [RED] (only in [MODE_KWR]; [BLACK] when out of range).
     *
     * @param x column
     * @param y row
     */
    fun getPixel(x: Int, y: Int): Int {
        if (x < 0 || y < 0 || x >= width || y >= height) return BLACK
        val index = y * rowBytes + (x shr 3)
        val mask = 0x80 shr (x and 7)
        val r = red
        if (r != null && pixelMode == MODE_KWR && (r[index].toInt() and mask) != 0) return RED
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

    // ---- updates -----------------------------------------------------------------------

    /**
     * Update only a window: write just its bytes, then refresh it (`PDRF`).
     * PON, PDTM1 / PDTM2 with the window's bytes (x and w widened to whole
     * 8-pixel columns), PDRF with the window, wait BUSY_N, POF. Saves SPI time;
     * the waveform is the OTP waveform (the datasheet defines no partial
     * waveform), so flicker-freeness is unconfirmed.
     *
     * @param dataFollowVcom `DFV_EN` (B/W mode only): pixels whose NEW and OLD
     *   bits are equal in the window follow the VCOM LUT
     * @throws IllegalArgumentException if the window is empty or outside the panel
     * @throws IOException on a bus error or BUSY_N timeout
     */
    @JvmOverloads
    fun showRegion(x: Int, y: Int, w: Int, h: Int, dataFollowVcom: Boolean = false) {
        var wx = x
        var wy = y
        var ww = w
        var wh = h
        require(ww > 0 && wh > 0) { "empty window" }
        if (wx < 0) { ww += wx; wx = 0 }
        if (wy < 0) { wh += wy; wy = 0 }
        require(wx < width && wy < height && ww > 0 && wh > 0) { "window outside the panel" }
        val x0 = wx and 7.inv()
        val x1 = minOf((wx + ww - 1) or 7, rowBytes * 8 - 1)
        val y0 = wy
        val y1 = minOf(wy + wh - 1, height - 1)
        val winW = x1 - x0 + 1
        val len = y1 - y0 + 1
        val win = byteArrayOf(
            ((x0 shr 8) and 1).toByte(), (x0 and 0xF8).toByte(),
            ((y0 shr 8) and 1).toByte(), (y0 and 0xFF).toByte(),
            ((winW shr 8) and 1).toByte(), (winW and 0xF8).toByte(),
            ((len shr 8) and 1).toByte(), (len and 0xFF).toByte(),
        )
        if (asleep) wake()
        powerOn()
        val winBytes = winW / 8
        for (plane in 0..1) {
            connection.sendCommand(if (plane == 0) CMD_PDTM1 else CMD_PDTM2, win)
            // KW: PDTM1 = OLD = NOT NEW, PDTM2 = NEW (both from the B/W buffer);
            // KWR: PDTM1 = B/W plane, PDTM2 = red plane.
            val buf = if (plane == 0 || pixelMode == MODE_KW) bw else red
            val invert = pixelMode == MODE_KW && plane == 0
            for (row in y0..y1) {
                if (buf == null) {
                    sendZeros(winBytes)
                } else {
                    val start = row * rowBytes + (x0 shr 3)
                    if (invert) sendInverted(buf, start, start + winBytes)
                    else connection.sendData(buf.copyOfRange(start, start + winBytes))
                }
            }
        }
        if (dataFollowVcom && pixelMode == MODE_KW) win[0] = (win[0].toInt() or 0x80).toByte()
        connection.sendCommand(CMD_PDRF, win)
        waitReady()
        powerOff()
    }

    /** Hardware reset and initialisation (exit from deep sleep). Framebuffers are kept. */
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
     * Pixel mode (`PSR.BWR` and the matching `CDI` value): [MODE_KW]
     * (black/white, default) or [MODE_KWR] (black/white/red; allocates the red
     * plane, needs KWR waveforms in OTP). The framebuffer is kept.
     */
    fun setMode(mode: Int) {
        if (mode == MODE_KWR) {
            if (red == null) red = ByteArray(size)
            pixelMode = MODE_KWR
            psr = psr and 0x10.inv()
            cdi = 0xD7
        } else {
            pixelMode = MODE_KW
            psr = psr or 0x10
            cdi = 0x97
        }
        writePsr()
        connection.sendCommand(CMD_CDI, byteArrayOf(cdi.toByte()))
    }

    /** Mirror the picture: [horizontal] clears SHL, [vertical] clears UD. The framebuffer is unchanged. */
    fun setFlip(horizontal: Boolean, vertical: Boolean) {
        psr = if (horizontal) psr and 0x04.inv() else psr or 0x04
        psr = if (vertical) psr and 0x08.inv() else psr or 0x08
        writePsr()
    }

    /**
     * Source/gate power (`PWR`, internal DC-DC).
     *
     * Advanced: the values must match the panel vendor's; a wrong set can drive
     * the panel outside its rating. The driver does not write PWR by default.
     *
     * @param vsh positive source voltage, 2.4..11.0 V (0.2 V steps)
     * @param vsl negative source voltage magnitude, 2.4..11.0 V
     * @param vshr red source voltage, signed, |value| 2.4..11.0 V
     * @param vgh gate voltage magnitude: 16, 15, 14 or 13 V (VGL = -VGH)
     */
    fun setPower(vsh: Double, vsl: Double, vshr: Double, vgh: Double = 16.0) {
        val lv = (16.0 - vgh + 0.5).toInt().coerceIn(0, 3)
        connection.sendCommand(
            CMD_PWR,
            byteArrayOf(
                0x03, // VDS_EN | VDG_EN
                lv.toByte(), // VCOM_HV = 0, VGHL_LV[1:0]
                code(vsh, 2.4, 0.2, 0x2B).toByte(),
                code(abs(vsl), 2.4, 0.2, 0x2B).toByte(),
                (code(abs(vshr), 2.4, 0.2, 0x2B) or (if (vshr < 0) 0x40 else 0)).toByte(),
            ),
        )
    }

    /** VCOM_DC (`VDCS`): -0.10 .. -3.00 V in 0.05 V steps. */
    fun setVcomDc(volts: Double) {
        connection.sendCommand(CMD_VDCS, byteArrayOf(code(-0.10 - volts, 0.0, 0.05, 0x3A).toByte()))
    }

    /**
     * Oscillator / frame rate (`OSC`, 0x30): raw fields. The datasheet maps them
     * to 20..197 Hz (power-on 0x3C = 76.29 Hz); the driver does not convert a
     * frequency.
     *
     * @param selDiv SEL_DIV, 0..3
     * @param selF SEL_F, 0..63
     */
    fun setOsc(selDiv: Int, selF: Int) {
        connection.sendCommand(CMD_OSC, byteArrayOf((((selDiv and 3) shl 6) or (selF and 0x3F)).toByte()))
    }

    /** Booster soft start (`BTST`): phase A, B, C bytes. */
    fun setSoftStart(a: Int, b: Int, c: Int) {
        connection.sendCommand(CMD_BTST, byteArrayOf(a.toByte(), b.toByte(), c.toByte()))
    }

    /**
     * Power-off sequence (`PFS`): VSH, VSL and VSHR off delays in ms (5, 10, 20
     * or 40; the nearest value is used).
     */
    fun setPowerOffDelays(vshMs: Int, vslMs: Int, vshrMs: Int) {
        fun code(ms: Int) = if (ms < 8) 0 else if (ms < 15) 1 else if (ms < 30) 2 else 3
        connection.sendCommand(
            CMD_PFS,
            byteArrayOf(((code(vshMs) shl 4) or (code(vslMs) shl 2) or code(vshrMs)).toByte()),
        )
    }

    /**
     * VCOM and data interval (`CDI`, one parameter byte).
     *
     * @param cdi interval code, 0..15 (0b0111 = 10 hsync)
     * @param border border VBD, 0..3 (2 in KW mode as at initialisation, 3 in KWR)
     * @param polarity data polarity DDX, 0..3; the framebuffer mapping assumes 1
     */
    fun setInterval(cdi: Int, border: Int = 2, polarity: Int = 1) {
        this.cdi = ((border and 3) shl 6) or ((polarity and 3) shl 4) or (cdi and 0x0F)
        connection.sendCommand(CMD_CDI, byteArrayOf(this.cdi.toByte()))
    }

    /**
     * Temperature sensor source (`TSE`): internal (default) or external LM75,
     * offset -7..+7 degrees Celsius (sign + magnitude). `TSE` is only active
     * after `PON`, so the value is stored and sent right after `PON` inside
     * [show] and [showRegion].
     */
    fun setTemperatureSensor(external: Boolean, offset: Int = 0) {
        val o = offset.coerceIn(-7, 7)
        tse = (if (external) 0x80 else 0x00) or (if (o < 0) 0x08 else 0x00) or abs(o)
    }

    /**
     * Load one user waveform table and select register LUTs (`PSR.REG = 1`).
     * `LUTC` is 44 bytes, the other tables 42 (each checked); untested: the
     * datasheet gives no example waveform.
     *
     * @param table 0 = VCOM, 1 = W-W, 2 = B-W (R), 3 = W-B (W), 4 = B-B (B)
     * @param data table bytes
     * @throws IllegalArgumentException if [table] is not 0..4 or [data] has the wrong length
     */
    fun writeLut(table: Int, data: ByteArray) {
        require(table in 0..4) { "table must be 0..4" }
        require(data.size == (if (table == 0) 44 else 42)) { "table $table needs ${if (table == 0) 44 else 42} bytes" }
        connection.sendCommand(CMD_LUTC + table, data)
        psr = psr or 0x20
        writePsr()
    }

    /** Send a raw command and parameters (escape hatch). */
    fun sendCommand(command: Int, data: ByteArray = ByteArray(0)) {
        connection.sendCommand(command, data)
    }

    // ---- reads (half-duplex wiring only) -----------------------------------------------

    private fun read(cmd: Int, length: Int): ByteArray {
        connection.sendCommand(cmd, ByteArray(0))
        return connection.readData(length)
    }

    /** Read `FLG`: 5 I2C_ERR, 4 I2C_BUSYN, 3 data_flag, 2 PON, 1 POF, 0 BUSY_N. */
    fun readStatus(): Int = read(CMD_FLG, 1)[0].toInt() and 0xFF

    /**
     * Read the internal temperature sensor (`TSC`) in signed degrees Celsius.
     * The booster must be on, so the driver powers on around the read when it
     * is off.
     */
    fun readTemperature(): Int {
        val wasOn = powered
        if (!wasOn) {
            connection.sendCommand(CMD_PON, ByteArray(0))
            powered = true
            waitReady()
        }
        val value = read(CMD_TSC, 2)[0].toInt()
        if (!wasOn) powerOff()
        return value
    }

    /** Read `REV`: LUT_REV (one byte, 0..255). */
    fun readRevision(): Int = read(CMD_REV, 1)[0].toInt() and 0xFF

    /** Read the measured VCOM (`VV`) in volts: -0.10 V - 0.05 V x VV[5:0]. */
    fun readVcom(): Double = -0.10 - 0.05 * (read(CMD_VV, 1)[0].toInt() and 0x3F)

    /** Read low-power detection (`LPD`): `true` when the supply is low. */
    fun readLowPower(): Boolean = (read(CMD_LPD, 1)[0].toInt() and 1) == 0

    /** Read [length] OTP bytes from address 0 (`ROTP`; the dummy byte is dropped). */
    fun readOtp(length: Int): ByteArray {
        connection.sendCommand(CMD_ROTP, ByteArray(0))
        connection.readData(1)
        return connection.readData(length)
    }
}
