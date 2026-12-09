package it.uhde.periph.chips.display

import it.uhde.periph.connection.DisplayConn
import java.io.IOException
import kotlin.math.abs

/**
 * UC8179 black/white/red e-paper controller — full driver.
 *
 * Extends [Uc8179Minimal] with drawing helpers, partial-window updates, the
 * auto sequence, pixel mode / scan direction, power and VCOM settings, frame
 * rate, user LUTs and the read commands (status, temperature, revision, VCOM,
 * low power, OTP).
 *
 * Register layouts follow the UC8179c datasheet; see `specs/display/uc8179.md`. The `read*`
 * methods need a half-duplex wire mode; with a SIMPLEX connection they throw
 * [UnsupportedOperationException].
 *
 * @param connection display connection
 * @param width pixels per row, a multiple of 8, 8..800
 * @param height rows, 1..600
 * @param busyTimeoutMs limit for every BUSY_N wait, `<= 0` for no limit
 */
open class Uc8179Full @JvmOverloads constructor(
    connection: DisplayConn,
    width: Int = MAX_WIDTH,
    height: Int = MAX_HEIGHT,
    busyTimeoutMs: Long = 60_000L,
) : Uc8179Minimal(connection, width, height, busyTimeoutMs) {

    private companion object {
        /** Frame rate in Hz for PLL FRS codes 0..15 (UC8179 datasheet). */
        val FRS_HZ = intArrayOf(5, 10, 15, 20, 30, 40, 50, 60, 70, 80, 90, 100, 110, 130, 150, 200)

        fun code(value: Double, base: Double, step: Double, maxCode: Int): Int =
            ((value - base) / step + 0.5).toInt().coerceIn(0, maxCode)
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

    // ---- updates -----------------------------------------------------------------------

    /**
     * Update only a window: PTIN, PTL (window widened to whole 8-pixel columns),
     * the window's bytes of both planes, PON, DRF, POF, PTOUT. Saves SPI time;
     * the waveform is the OTP full waveform, so the panel still flashes.
     *
     * @throws IllegalArgumentException if the window is empty or outside the panel
     * @throws IOException on a bus error or BUSY_N timeout
     */
    fun showRegion(x: Int, y: Int, w: Int, h: Int) {
        var wx = x
        var wy = y
        var ww = w
        var wh = h
        require(ww > 0 && wh > 0) { "empty window" }
        if (wx < 0) { ww += wx; wx = 0 }
        if (wy < 0) { wh += wy; wy = 0 }
        require(wx < width && wy < height && ww > 0 && wh > 0) { "window outside the panel" }
        val x0 = wx and 7.inv()
        val x1 = minOf((wx + ww - 1) or 7, width - 1)
        val y0 = wy
        val y1 = minOf(wy + wh - 1, height - 1)
        if (asleep) wake()
        connection.sendCommand(CMD_PTIN, ByteArray(0))
        connection.sendCommand(
            CMD_PTL,
            byteArrayOf(
                ((x0 shr 8) and 3).toByte(), (x0 and 0xF8).toByte(),
                ((x1 shr 8) and 3).toByte(), ((x1 and 0xF8) or 0x07).toByte(),
                ((y0 shr 8) and 3).toByte(), (y0 and 0xFF).toByte(),
                ((y1 shr 8) and 3).toByte(), (y1 and 0xFF).toByte(),
                0x00, // PT_SCAN = 0: scan only inside the window
            ),
        )
        val winBytes = (x1 - x0 + 1) / 8
        for (plane in 0..1) {
            connection.sendCommand(if (plane == 0) CMD_DTM1 else CMD_DTM2, ByteArray(0))
            val buf = if (plane == 0) bw else red
            for (row in y0..y1) {
                if (buf == null) {
                    sendZeros(winBytes)
                } else {
                    val start = row * rowBytes + (x0 shr 3)
                    connection.sendData(buf.copyOfRange(start, start + winBytes))
                }
            }
        }
        try {
            powerCycleRefresh()
        } finally {
            connection.sendCommand(CMD_PTOUT, ByteArray(0))
        }
    }

    /**
     * Full-frame update using the `AUTO` sequence instead of PON/DRF/POF.
     *
     * Unverified on this chip: on the sibling UC8276C, `AUTO` starts no refresh
     * (the call returns after the plane transfer and the panel keeps its
     * picture). Use [show] unless your panel is known to accept it.
     *
     * @param deepSleep `true` runs `AUTO 0xA7` (also enters deep sleep)
     */
    fun refreshAuto(deepSleep: Boolean = false) {
        if (asleep) wake()
        writePlanes()
        connection.sendCommand(CMD_AUTO, byteArrayOf((if (deepSleep) 0xA7 else 0xA5).toByte()))
        waitReady()
        if (deepSleep) asleep = true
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

    /** Pixel mode: [MODE_KWR] (black/white/red, default) or [MODE_KW] (needs KW LUTs in OTP). */
    fun setMode(mode: Int) {
        psr = if (mode == MODE_KW) psr or 0x10 else psr and 0x10.inv()
        writePsr()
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
     * @param vdh positive source voltage, 2.4..15.0 V (0.2 V steps)
     * @param vdl negative source voltage magnitude, 2.4..15.0 V
     * @param vdhr red source voltage, 2.4..15.0 V
     * @param vgh gate voltage magnitude: 9..12 or 17..20 V (VGL = -VGH)
     */
    fun setPower(vdh: Double, vdl: Double, vdhr: Double, vgh: Double = 20.0) {
        val lv = if (vgh < 14.0) {
            (vgh - 9.0 + 0.5).toInt().coerceIn(0, 3)
        } else {
            4 + (vgh - 17.0 + 0.5).toInt().coerceIn(0, 3)
        }
        connection.sendCommand(
            CMD_PWR,
            byteArrayOf(
                0x07, // VSR_EN | VS_EN | VG_EN
                (0x10 or lv).toByte(), // VCOM_SLEW (fixed 1), VG_LVL[2:0]
                code(vdh, 2.4, 0.2, 0x3F).toByte(),
                code(abs(vdl), 2.4, 0.2, 0x3F).toByte(),
                code(vdhr, 2.4, 0.2, 0x3F).toByte(),
            ),
        )
    }

    /** VCOM_DC (`VDCS`): -0.10 .. -3.30 V in 0.05 V steps. */
    fun setVcomDc(volts: Double) {
        connection.sendCommand(CMD_VDCS, byteArrayOf(code(-0.10 - volts, 0.0, 0.05, 0x40).toByte()))
    }

    /** Frame rate (`PLL` FRS): the nearest rate of the 16-entry table, 5..200 Hz. */
    fun setFrameRate(hz: Int) {
        var best = 0
        var bestDiff = Int.MAX_VALUE
        for (code in 0 until 16) {
            val diff = abs(FRS_HZ[code] - hz)
            if (diff < bestDiff) { bestDiff = diff; best = code }
        }
        connection.sendCommand(CMD_PLL, byteArrayOf(best.toByte()))
    }

    /** Booster soft start (`BTST`): phase A, B, C1, C2 bytes. */
    fun setSoftStart(a: Int, b: Int, c1: Int, c2: Int) {
        connection.sendCommand(CMD_BTST, byteArrayOf(a.toByte(), b.toByte(), c1.toByte(), c2.toByte()))
    }

    /**
     * VCOM and data interval (`CDI`, two parameter bytes; BDZ and N2OCP stay 0).
     *
     * @param cdi interval code, 0..15 (0b0111 = 10 hsync, the default)
     * @param border border LUT selection BDV, 0..3
     * @param polarity data polarity DDX, 0..3; the framebuffer mapping assumes 1
     */
    fun setInterval(cdi: Int, border: Int = 3, polarity: Int = 1) {
        connection.sendCommand(
            CMD_CDI,
            byteArrayOf((((border and 3) shl 4) or (polarity and 3)).toByte(), (cdi and 0x0F).toByte()),
        )
    }

    /** Temperature sensor source (`TSE`): internal (default) or external LM75, offset -8..+7 degrees Celsius. */
    fun setTemperatureSensor(external: Boolean, offset: Int = 0) {
        val v = (if (external) 0x80 else 0x00) or (offset and 0x0F)
        connection.sendCommand(CMD_TSE, byteArrayOf(v.toByte()))
    }

    /**
     * Load user waveform tables and select them (`PSR.REG = 1`). Lengths:
     * 61, 43, 61, 61, 61, 43 bytes. KWR uses lutC, lutKW (red), lutWK (white)
     * and lutKK (black). Any table may be `null` to leave it alone.
     */
    fun writeLut(
        lutC: ByteArray?, lutWW: ByteArray?, lutKW: ByteArray?, lutWK: ByteArray?, lutKK: ByteArray?,
        lutBD: ByteArray?,
    ) {
        val cmds = intArrayOf(CMD_LUTC, CMD_LUTWW, CMD_LUTKW, CMD_LUTWK, CMD_LUTKK, CMD_LUTBD)
        val tables = arrayOf(lutC, lutWW, lutKW, lutWK, lutKK, lutBD)
        for (i in cmds.indices) tables[i]?.let { connection.sendCommand(cmds[i], it) }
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

    /** Read `FLG`: bit 6 PTL_FLAG, 5 I2C_ERR, 4 I2C_BUSYN, 3 data_flag, 2 PON, 1 POF, 0 BUSY_N. */
    fun readStatus(): Int = read(CMD_FLG, 1)[0].toInt() and 0xFF

    /** Read the internal temperature sensor (`TSC`) in signed degrees Celsius. */
    fun readTemperature(): Int = read(CMD_TSC, 2)[0].toInt()

    /**
     * Read `REV` (7 bytes).
     *
     * @return `[prodRev, lutRev, chipRev]` as integers
     */
    fun readRevision(): IntArray {
        val b = read(CMD_REV, 7)
        fun u(i: Int) = b[i].toInt() and 0xFF
        return intArrayOf((u(0) shl 16) or (u(1) shl 8) or u(2), (u(3) shl 16) or (u(4) shl 8) or u(5), u(6))
    }

    /** Read the measured VCOM (`VV`) in volts: -0.10 V - 0.05 V x VV[6:0]. */
    fun readVcom(): Double = -0.10 - 0.05 * (read(CMD_VV, 1)[0].toInt() and 0x7F)

    /** Read low-power detection (`LPD`): `true` when the supply is low. */
    fun readLowPower(): Boolean = (read(CMD_LPD, 1)[0].toInt() and 1) == 0

    /** Read [length] OTP bytes from address 0 (`ROTP`; the dummy byte is dropped). */
    fun readOtp(length: Int): ByteArray {
        connection.sendCommand(CMD_ROTP, ByteArray(0))
        connection.readData(1)
        return connection.readData(length)
    }
}
