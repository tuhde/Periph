package it.uhde.periph.chips.display

import it.uhde.periph.connection.DisplayConn
import java.io.IOException

/**
 * SSD1677 black/white/red e-paper controller — minimal driver.
 *
 * Drives an electrophoretic panel of up to 960 source x 680 gate outputs
 * (default 800 x 480). The
 * driver keeps the picture in framebuffers and sends it on [show], which writes
 * both RAM planes and runs a full update (0x22 + 0x20) with the OTP waveform.
 * [show] blocks until BUSY is low again (several seconds, longer for
 * three-colour panels).
 *
 * The connection is a [DisplayConn], which owns CS#, D/C#, RES# and BUSY (see
 * `specs/transport_display.md`). RES# and BUSY must be wired; BUSY is active
 * high. Give the connection a reset pulse of at least 10 000 µs. Every command
 * is sent with the CS# hold requested.
 *
 * The constructor runs the initialisation sequence; the panel picture is left
 * unchanged until [show].
 *
 * @param connection display connection
 * @param width pixels per row, a multiple of 8, 8..960
 * @param height rows, 1..680
 * @param busyTimeoutMs limit for every BUSY wait in milliseconds, `<= 0` for no limit
 * @throws IllegalArgumentException if width or height is out of range
 * @throws IOException if the bus fails or BUSY never goes low
 */
open class SSD1677Minimal @JvmOverloads constructor(
    protected val connection: DisplayConn,
    val width: Int = 800,
    val height: Int = 480,
    protected val busyTimeoutMs: Long = 60_000L,
) {

    companion object {
        const val BLACK = 0
        const val WHITE = 1
        const val RED = 2

        const val MODE_COLOR = 0
        const val MODE_BW = 1

        const val MAX_WIDTH = 960
        const val MAX_HEIGHT = 680

        const val CMD_DRIVER_OUTPUT = 0x01
        const val CMD_GATE_VOLTAGE = 0x03
        const val CMD_SOURCE_VOLTAGE = 0x04
        const val CMD_SOFT_START = 0x0C
        const val CMD_DEEP_SLEEP = 0x10
        const val CMD_DATA_ENTRY = 0x11
        const val CMD_SW_RESET = 0x12
        const val CMD_TEMP_SENSOR = 0x18
        const val CMD_WRITE_TEMP = 0x1A
        const val CMD_ACTIVATE = 0x20
        const val CMD_UPDATE_CTRL2 = 0x22
        const val CMD_RAM_BW = 0x24
        const val CMD_RAM_RED = 0x26
        const val CMD_VCOM = 0x2C
        const val CMD_LUT = 0x32
        const val CMD_BORDER = 0x3C
        const val CMD_RAM_X = 0x44
        const val CMD_RAM_Y = 0x45
        const val CMD_COUNTER_X = 0x4E
        const val CMD_COUNTER_Y = 0x4F
    }

    protected val rowBytes: Int
    protected val size: Int
    protected val bw: ByteArray
    protected var red: ByteArray? = null // null until the first red pixel
    protected var mode: Int = MODE_COLOR
    protected var userLut: Boolean = false
    protected var flipH: Boolean = false
    protected var flipV: Boolean = false
    protected var gateScan: Int = 0
    protected var asleep: Boolean = false

    init {
        require(width in 8..MAX_WIDTH && width % 8 == 0) { "width must be a multiple of 8 in 8..$MAX_WIDTH" }
        require(height in 1..MAX_HEIGHT) { "height must be in 1..$MAX_HEIGHT" }
        rowBytes = width / 8
        size = rowBytes * height
        bw = ByteArray(size) { 0xFF.toByte() }
        initSequence()
    }

    /**
     * Fill the framebuffers with one colour. The panel is unchanged until [show].
     *
     * @param color [WHITE], [BLACK] or [RED]
     */
    fun clear(color: Int = WHITE) {
        bw.fill(if (color == WHITE) 0xFF.toByte() else 0x00)
        if (color == RED) {
            red = ByteArray(size) { 0xFF.toByte() }
        } else {
            red?.fill(0x00)
        }
    }

    /**
     * Set one pixel in the framebuffer. Out-of-range coordinates are ignored.
     * The red plane is allocated on the first [RED] pixel.
     *
     * @param x column, 0 <= x < width
     * @param y row, 0 <= y < height
     * @param color [BLACK], [WHITE] or [RED]
     */
    fun setPixel(x: Int, y: Int, color: Int = BLACK) {
        if (x < 0 || y < 0 || x >= width || y >= height) return
        val index = y * rowBytes + (x shr 3)
        val mask = 0x80 shr (x and 7)
        bw[index] = if (color == WHITE) (bw[index].toInt() or mask).toByte()
        else (bw[index].toInt() and mask.inv()).toByte()
        if (color == RED) {
            val plane = red ?: ByteArray(size).also { red = it }
            plane[index] = (plane[index].toInt() or mask).toByte()
        } else {
            red?.let { it[index] = (it[index].toInt() and mask.inv()).toByte() }
        }
    }

    /**
     * Write both planes to the controller RAM and run a full display update. A
     * sleeping controller is woken (hardware reset + initialisation) first.
     *
     * @throws IOException on a bus error or when a BUSY wait exceeds the timeout
     */
    fun show() {
        if (asleep) wakeUp()
        writeWindow(0, rowBytes - 1, 0, height - 1)
        update()
    }

    /**
     * Enter deep sleep (`0x10 0x03`; the controller RAM is lost). Only a hardware reset restores
     * communication; [show] and `SSD1677Full.wake` do that. The panel keeps its image.
     *
     * @throws IOException on a bus error
     */
    fun sleep() {
        deepSleep()
    }

    // ---- internals ---------------------------------------------------------------------

    protected fun command(cmd: Int, data: ByteArray) {
        connection.sendCommand(cmd, data, true)
    }

    protected fun command(cmd: Int, vararg bytes: Int) {
        command(cmd, ByteArray(bytes.size) { bytes[it].toByte() })
    }

    protected fun waitReady(timeoutMs: Long) {
        if (!connection.waitBusy(true, timeoutMs)) {
            throw IOException("SSD1677: BUSY did not go low within $timeoutMs ms")
        }
    }

    protected fun initSequence() {
        connection.delay(10)
        connection.reset()
        waitReady(busyTimeoutMs)
        command(CMD_SW_RESET)
        waitReady(busyTimeoutMs)
        connection.delay(10)
        writeDriverOutput()
        writeDataEntry()
        setWindow(0, rowBytes - 1, 0, height - 1)
        command(CMD_BORDER, 0x05)
        command(CMD_TEMP_SENSOR, 0x80)
        command(CMD_SOFT_START, 0xAE, 0xC7, 0xC3, 0xC0, 0x40)
        setCounters(0, 0)
        waitReady(busyTimeoutMs)
    }

    protected fun wakeUp() {
        asleep = false
        userLut = false // the waveform registers do not survive the reset
        initSequence()
    }

    protected fun deepSleep() {
        // BUSY stays high until the next hardware reset, so there is no wait here
        command(CMD_DEEP_SLEEP, 0x03)
        asleep = true
    }

    protected fun writeDriverOutput() {
        val last = height - 1
        command(CMD_DRIVER_OUTPUT, last and 0xFF, last shr 8, gateScan)
    }

    protected fun writeDataEntry() {
        // AM = 0 (X first); ID1/ID0 = Y/X increment, cleared when mirrored
        var entry = 0x03
        if (flipH) entry = entry and 0x01.inv()
        if (flipV) entry = entry and 0x02.inv()
        command(CMD_DATA_ENTRY, entry)
    }

    // X addresses are pixels: the first pixel of the byte, or the last one when mirrored
    private fun xStart(columnByte: Int): Int = if (flipH) width - 1 - 8 * columnByte else 8 * columnByte

    private fun xEnd(columnByte: Int): Int = if (flipH) width - 1 - (8 * columnByte + 7) else 8 * columnByte + 7

    private fun ramY(row: Int): Int = if (flipV) height - 1 - row else row

    protected fun setWindow(bx0: Int, bx1: Int, y0: Int, y1: Int) {
        val ys = ramY(y0)
        val ye = ramY(y1)
        val xs = xStart(bx0)
        val xe = xEnd(bx1)
        command(CMD_RAM_X, xs and 0xFF, xs shr 8, xe and 0xFF, xe shr 8)
        command(CMD_RAM_Y, ys and 0xFF, ys shr 8, ye and 0xFF, ye shr 8)
    }

    protected fun setCounters(columnByte: Int, row: Int) {
        val y = ramY(row)
        val x = xStart(columnByte)
        command(CMD_COUNTER_X, x and 0xFF, x shr 8)
        command(CMD_COUNTER_Y, y and 0xFF, y shr 8)
    }

    // The window's bytes of one plane, always as a copy.
    private fun windowBytes(plane: ByteArray?, bx0: Int, bx1: Int, y0: Int, y1: Int): ByteArray {
        val count = bx1 - bx0 + 1
        val out = ByteArray(count * (y1 - y0 + 1))
        if (plane == null) return out
        for (row in y0..y1) {
            val start = row * rowBytes + bx0
            plane.copyInto(out, (row - y0) * count, start, start + count)
        }
        if (flipH) {
            // X decrement mirrors the byte order only; the 8 pixels of a byte are mirrored here
            for (i in out.indices) out[i] = (Integer.reverse(out[i].toInt() and 0xFF) ushr 24).toByte()
        }
        return out
    }

    protected fun writeWindow(bx0: Int, bx1: Int, y0: Int, y1: Int) {
        setCounters(bx0, y0)
        command(CMD_RAM_BW, windowBytes(bw, bx0, bx1, y0, y1))
        setCounters(bx0, y0)
        command(CMD_RAM_RED, windowBytes(red, bx0, bx1, y0, y1))
    }

    protected fun update() {
        // 0xF7 / 0xFF load temperature and OTP waveform; 0xC7 / 0xCF display only
        // and therefore keep a user waveform
        var sequence = if (userLut) 0xC7 else 0xF7
        if (mode == MODE_BW) sequence = sequence or 0x08
        command(CMD_UPDATE_CTRL2, sequence)
        command(CMD_ACTIVATE)
        waitReady(busyTimeoutMs)
    }
}
