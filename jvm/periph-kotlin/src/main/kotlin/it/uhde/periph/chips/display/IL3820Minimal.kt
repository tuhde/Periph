package it.uhde.periph.chips.display

import it.uhde.periph.connection.DisplayConn
import java.io.IOException

/**
 * IL3820 black/white e-paper controller — minimal driver.
 *
 * Drives an electrophoretic panel of up to 240 source x 320 gate outputs. The
 * driver keeps the picture in a framebuffer and sends it on [show], which
 * writes the RAM, loads the OTP waveform for 25 °C (the chip has no temperature
 * sensor of its own) and runs a full display update. [show] blocks until BUSY
 * is low again (several seconds). If the module's OTP holds no usable waveform,
 * use `IL3820Full.writeLut` with the vendor waveform.
 *
 * The connection is a [DisplayConn], which owns CS#, D/C#, RES# and BUSY (see
 * `specs/transport_display.md`). RES# and BUSY must be wired; BUSY is active
 * high and the SPI clock must not exceed 4 MHz. Give the connection a reset
 * pulse of at least 10 000 µs. Every command is sent with the CS# hold
 * requested.
 *
 * The constructor runs the initialisation sequence; the panel picture is left
 * unchanged until [show].
 *
 * @param connection display connection
 * @param width pixels per row, 1..240 (the row stride is ceil(width / 8))
 * @param height rows, 16..320
 * @param busyTimeoutMs limit for every BUSY wait in milliseconds, `<= 0` for no limit
 * @throws IllegalArgumentException if width or height is out of range
 * @throws IOException if the bus fails or BUSY never goes low
 */
open class IL3820Minimal @JvmOverloads constructor(
    protected val connection: DisplayConn,
    val width: Int = MAX_WIDTH,
    val height: Int = MAX_HEIGHT,
    protected val busyTimeoutMs: Long = 30_000L,
) {

    companion object {
        const val BLACK = 0
        const val WHITE = 1

        const val MAX_WIDTH = 240
        const val MAX_HEIGHT = 320

        const val CMD_DRIVER_OUTPUT = 0x01
        const val CMD_GATE_VOLTAGE = 0x03
        const val CMD_SOURCE_VOLTAGE = 0x04
        const val CMD_NON_OVERLAP = 0x0B
        const val CMD_SOFT_START = 0x0C
        const val CMD_GATE_START = 0x0F
        const val CMD_DEEP_SLEEP = 0x10
        const val CMD_DATA_ENTRY = 0x11
        const val CMD_WRITE_TEMP = 0x1A
        const val CMD_LOAD_TEMP = 0x1D
        const val CMD_ACTIVATE = 0x20
        const val CMD_UPDATE_CTRL1 = 0x21
        const val CMD_UPDATE_CTRL2 = 0x22
        const val CMD_RAM = 0x24
        const val CMD_VCOM = 0x2C
        const val CMD_LUT = 0x32
        const val CMD_DUMMY_LINE = 0x3A
        const val CMD_GATE_WIDTH = 0x3B
        const val CMD_BORDER = 0x3C
        const val CMD_RAM_X = 0x44
        const val CMD_RAM_Y = 0x45
        const val CMD_COUNTER_X = 0x4E
        const val CMD_COUNTER_Y = 0x4F
    }

    protected val rowBytes: Int
    protected val size: Int
    protected val fb: ByteArray
    protected var userLut: ByteArray? = null // user waveform (30 bytes), null = OTP waveform
    protected var external: Boolean = false
    protected var showInitial: Boolean = true
    protected var updateCtrl1: Int = -1 // -1 = never written
    protected var tempCelsius: Double = 25.0
    protected var gateStart: Int = 0
    protected var flipH: Boolean = false
    protected var flipV: Boolean = false
    protected var gateScan: Int = 0
    protected var asleep: Boolean = false

    init {
        require(width in 1..MAX_WIDTH) { "width must be in 1..$MAX_WIDTH" }
        require(height in 16..MAX_HEIGHT) { "height must be in 16..$MAX_HEIGHT" }
        rowBytes = (width + 7) / 8
        size = rowBytes * height
        fb = ByteArray(size) { 0xFF.toByte() }
        initSequence()
    }

    /**
     * Fill the framebuffer with one colour. The panel is unchanged until [show].
     *
     * @param color [WHITE] or [BLACK]
     */
    fun clear(color: Int = WHITE) {
        fb.fill(if (color == WHITE) 0xFF.toByte() else 0x00)
    }

    /**
     * Set one pixel in the framebuffer. Out-of-range coordinates are ignored.
     *
     * @param x column, 0 <= x < width
     * @param y row, 0 <= y < height
     * @param color [BLACK] or [WHITE]
     */
    fun setPixel(x: Int, y: Int, color: Int = BLACK) {
        if (x < 0 || y < 0 || x >= width || y >= height) return
        val index = y * rowBytes + (x shr 3)
        val mask = 0x80 shr (x and 7)
        fb[index] = if (color == WHITE) (fb[index].toInt() or mask).toByte()
        else (fb[index].toInt() and mask.inv()).toByte()
    }

    /**
     * Write the framebuffer to the controller RAM and run a full display update.
     * A sleeping controller is woken (hardware reset + initialisation) first.
     *
     * @throws IOException on a bus error or when a BUSY wait exceeds the timeout
     */
    fun show() {
        if (asleep) wakeUp()
        writeWindow(0, rowBytes - 1, 0, height - 1)
        update()
    }

    /**
     * Enter deep sleep (the RAM is not retained). Only a hardware reset restores
     * communication; [show] and `IL3820Full.wake` do that. The panel keeps its image.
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
            throw IOException("IL3820: BUSY did not go low within $timeoutMs ms")
        }
    }

    protected fun initSequence() {
        connection.delay(10)
        connection.reset()
        waitReady(busyTimeoutMs)
        writeDriverOutput()
        command(CMD_GATE_VOLTAGE, 0xEA)
        command(CMD_SOURCE_VOLTAGE, 0x0A)
        command(CMD_DUMMY_LINE, 0x02)
        command(CMD_GATE_WIDTH, 0x08)
        command(CMD_BORDER, 0x33)
        writeDataEntry()
        setWindow(0, rowBytes - 1, 0, height - 1)
        setCounters(0, 0)
        if (updateCtrl1 >= 0) command(CMD_UPDATE_CTRL1, updateCtrl1)
        userLut?.let { command(CMD_LUT, it) }
    }

    protected fun wakeUp() {
        asleep = false
        initSequence() // a user waveform is sent again: the registers do not survive the reset
    }

    protected fun deepSleep() {
        // BUSY stays high until the next hardware reset, so there is no wait here
        command(CMD_DEEP_SLEEP, 0x01)
        asleep = true
    }

    protected fun writeDriverOutput() {
        val last = height - 1
        command(CMD_DRIVER_OUTPUT, last and 0xFF, last shr 8, gateScan)
        if (gateStart != 0) command(CMD_GATE_START, gateStart and 0xFF, gateStart shr 8)
    }

    protected fun writeDataEntry() {
        // AM = 0 (X first); ID1/ID0 = Y/X increment, cleared when mirrored
        var entry = 0x03
        if (flipH) entry = entry and 0x01.inv()
        if (flipV) entry = entry and 0x02.inv()
        command(CMD_DATA_ENTRY, entry)
    }

    private fun ramX(columnByte: Int): Int = if (flipH) rowBytes - 1 - columnByte else columnByte

    private fun ramY(row: Int): Int = if (flipV) height - 1 - row else row

    protected fun setWindow(bx0: Int, bx1: Int, y0: Int, y1: Int) {
        val ys = ramY(y0)
        val ye = ramY(y1)
        command(CMD_RAM_X, ramX(bx0), ramX(bx1))
        command(CMD_RAM_Y, ys and 0xFF, ys shr 8, ye and 0xFF, ye shr 8)
    }

    protected fun setCounters(columnByte: Int, row: Int) {
        val y = ramY(row)
        command(CMD_COUNTER_X, ramX(columnByte))
        command(CMD_COUNTER_Y, y and 0xFF, y shr 8)
    }

    // The window's bytes of the framebuffer, always as a copy.
    private fun windowBytes(bx0: Int, bx1: Int, y0: Int, y1: Int): ByteArray {
        val count = bx1 - bx0 + 1
        val out = ByteArray(count * (y1 - y0 + 1))
        for (row in y0..y1) {
            val start = row * rowBytes + bx0
            fb.copyInto(out, (row - y0) * count, start, start + count)
        }
        if (flipH) {
            // X decrement mirrors the byte order only; the 8 pixels of a byte are mirrored here
            for (i in out.indices) out[i] = (Integer.reverse(out[i].toInt() and 0xFF) ushr 24).toByte()
        }
        return out
    }

    protected fun writeWindow(bx0: Int, bx1: Int, y0: Int, y1: Int) {
        setCounters(bx0, y0)
        command(CMD_RAM, windowBytes(bx0, bx1, y0, y1))
    }

    private fun run(stages: Int) {
        command(CMD_UPDATE_CTRL2, stages)
        command(CMD_ACTIVATE)
        waitReady(busyTimeoutMs)
    }

    protected fun update() {
        if (userLut == null) {
            // 0xFF: clock, charge pump, load temperature, load LUT, initial display, pattern
            // display, charge pump off, clock off; 0xF7 skips the initial display
            if (external) {
                command(CMD_LOAD_TEMP)
                waitReady(busyTimeoutMs)
            } else {
                val value = ((tempCelsius * 16 + 2048.5).toInt() - 2048) and 0xFFF
                command(CMD_WRITE_TEMP, (value shr 4) and 0xFF, (value and 0x0F) shl 4)
            }
            run(if (showInitial) 0xFF else 0xF7)
        } else {
            run(0xC0)
            run(if (showInitial) 0x0C else 0x04)
            run(0x03)
        }
        // history buffer sync (assumed, see the spec): write the frame a second time
        writeWindow(0, rowBytes - 1, 0, height - 1)
    }
}
