package it.uhde.periph.chips.display

import it.uhde.periph.connection.DisplayConn
import java.io.IOException

/**
 * IL0376F black/white/red e-paper controller — minimal driver.
 *
 * Drives a 200 x 300 (up to 200 source x 300 gate) black/white/red
 * electrophoretic panel (Waveshare 1.54inch e-Paper (B/C) V1 believed,
 * unverified; the datasheet is the Good Display IL0376F specification
 * 2016-04-07). The chip has no OTP waveform: the eight LUTs (VCOM1, White,
 * Black, Gray1, Gray2, VCOM2, Red0, Red1; 120 bytes) are a required argument
 * and are written after every reset. The driver keeps the picture in
 * framebuffers and sends it on [show]. Every update is
 * `DTM1 + DTM2 -> PON -> DRF -> POF`, waiting on BUSY_N (active low) after each
 * power/refresh step; [show] blocks for the whole refresh (no stated duration;
 * not yet measured).
 *
 * The connection is a [DisplayConn], which owns CS#, D/C#, RES# and BUSY_N (see
 * `specs/transport_display.md`); SIMPLEX wiring is enough.
 *
 * Pixel format: the black/white plane (`DTM1`) has 2 bits per pixel, pixel 1 in
 * D7:D6 (CDI.DDX = 1: `00` black, `01` Gray1, `10` Gray2, `11` white); the red
 * plane (`DTM2`) has 1 bit per pixel (1 = red, assumed). A red pixel is stored
 * as white in the black/white plane plus a set red bit. The drive is per pixel
 * value, not NEW/OLD. Nothing here is verified on a panel; the waveform is the
 * open problem (see `specs/display/il0376f.md`).
 *
 * The constructor runs the initialisation sequence: hardware reset, wait for
 * BUSY_N, PSR 0xDF (K/W, scan up, shift right, DC-DC on), PWR `0F 00 08 08`,
 * TRES, CDI 0x17, TSE 0x80 and the eight LUTs. The panel picture is left
 * unchanged until [show].
 *
 * @param connection display connection
 * @param waveform the eight 15-byte LUTs in command order 0x20..0x27 (120 bytes; copied)
 * @param width pixels per row, even, 2..200
 * @param height rows, 1..300
 * @param busyTimeoutMs limit for every BUSY_N wait in milliseconds, `<= 0` for
 *   no limit (30 s is a good default; the refresh has no stated duration)
 * @throws IllegalArgumentException if width, height or the waveform size is out of range
 * @throws IOException if the bus fails or BUSY_N never goes high
 */
open class Il0376fMinimal @JvmOverloads constructor(
    protected val connection: DisplayConn,
    waveform: ByteArray,
    val width: Int = MAX_WIDTH,
    val height: Int = MAX_HEIGHT,
    protected val busyTimeoutMs: Long = 30_000L,
) {

    companion object {
        const val BLACK = 0
        const val GRAY1 = 1
        const val GRAY2 = 2
        const val WHITE = 3
        const val RED = 4

        const val MODE_KW = 0
        const val MODE_KWR = 1

        const val MAX_WIDTH = 200
        const val MAX_HEIGHT = 300
        /** Waveform size: eight 15-byte LUTs for commands 0x20..0x27. */
        const val WAVEFORM_SIZE = 120

        const val CMD_PSR = 0x00
        const val CMD_PWR = 0x01
        const val CMD_POF = 0x02
        const val CMD_PON = 0x04
        const val CMD_BTST = 0x06
        const val CMD_DTM1 = 0x10
        const val CMD_DRF = 0x12
        const val CMD_DTM2 = 0x13
        const val CMD_LUT = 0x20
        const val CMD_PLL = 0x30
        const val CMD_TSC = 0x40
        const val CMD_TSE = 0x41
        const val CMD_CDI = 0x50
        const val CMD_LPD = 0x51
        const val CMD_TRES = 0x61
        const val CMD_REV = 0x70
        const val CMD_FLG = 0x71
        const val CMD_VV = 0x81
        const val CMD_VDCS = 0x82
    }

    protected val bwRowBytes: Int
    protected val redRowBytes: Int
    protected val bwSize: Int
    protected val redSize: Int
    protected val bw: ByteArray
    protected var red: ByteArray? = null // allocated by Il0376fFull.setMode(MODE_KWR)
    protected var lutData: ByteArray
    protected var pixelMode: Int = MODE_KW
    protected var psr: Int = 0xDF
    protected var pwr: ByteArray = byteArrayOf(0x0F, 0x00, 0x08, 0x08)
    protected var cdi: Int = 0x17
    protected var tse: Int = 0x80
    protected var ddx: Int = 1
    protected var powered: Boolean = false
    protected var asleep: Boolean = false

    init {
        require(width in 2..MAX_WIDTH && width % 2 == 0) { "width must be even in 2..$MAX_WIDTH" }
        require(height in 1..MAX_HEIGHT) { "height must be in 1..$MAX_HEIGHT" }
        require(waveform.size == WAVEFORM_SIZE) { "waveform must be $WAVEFORM_SIZE bytes" }
        this.lutData = waveform.copyOf()
        bwRowBytes = (width + 3) / 4
        redRowBytes = (width + 7) / 8
        bwSize = bwRowBytes * height
        redSize = redRowBytes * height
        bw = ByteArray(bwSize) { 0xFF.toByte() }
        initSequence()
    }

    private fun level(color: Int): Int =
        if (color == RED) (if (pixelMode == MODE_KWR && red != null) WHITE else BLACK) else color and 3

    /**
     * Fill the framebuffer with one colour. The panel is unchanged until [show].
     *
     * @param color [WHITE], [GRAY1], [GRAY2] or [BLACK]; [RED] in [MODE_KWR] (black in [MODE_KW])
     */
    fun clear(color: Int = WHITE) {
        bw.fill((level(color) * 0x55).toByte())
        red?.fill(if (color == RED && pixelMode == MODE_KWR) 0xFF.toByte() else 0x00)
    }

    /**
     * Set one pixel in the framebuffer. Out-of-range coordinates are ignored.
     * [RED] is drawn as black in [MODE_KW].
     *
     * @param x column, 0 <= x < width
     * @param y row, 0 <= y < height
     * @param color [BLACK], [GRAY1], [GRAY2], [WHITE] or [RED]
     */
    fun setPixel(x: Int, y: Int, color: Int = BLACK) {
        if (x < 0 || y < 0 || x >= width || y >= height) return
        val index = y * bwRowBytes + (x shr 2)
        val shift = 6 - 2 * (x and 3)
        bw[index] = ((bw[index].toInt() and (3 shl shift).inv()) or (level(color) shl shift)).toByte()
        red?.let {
            val ri = y * redRowBytes + (x shr 3)
            val mask = 0x80 shr (x and 7)
            it[ri] = if (color == RED && pixelMode == MODE_KWR) (it[ri].toInt() or mask).toByte()
            else (it[ri].toInt() and mask.inv()).toByte()
        }
    }

    /**
     * Write the planes to the controller and run a full display update: DTM1,
     * DTM2, PON, wait BUSY_N, DRF, wait BUSY_N, POF, wait BUSY_N. A powered-down
     * controller ([sleep]) is re-initialised (hardware reset + LUTs) first.
     *
     * @throws IOException on a bus error or when a BUSY_N wait exceeds the timeout
     */
    fun show() {
        if (asleep) wake()
        writePlanes()
        powerCycleRefresh()
    }

    /**
     * Power the controller off (`POF` if powered). The chip has no deep sleep;
     * the panel keeps its image. [show] and `Il0376fFull.wake` re-initialise
     * (the LUT registers are lost on a hardware reset).
     *
     * @throws IOException on a bus error
     */
    fun sleep() {
        if (powered) powerOff()
        asleep = true
    }

    protected fun waitReady() {
        if (!connection.waitBusy(false, busyTimeoutMs)) {
            throw IOException("IL0376F: BUSY_N did not go high within $busyTimeoutMs ms")
        }
    }

    protected fun initSequence() {
        powered = false
        connection.reset()
        waitReady()
        connection.sendCommand(CMD_PSR, byteArrayOf(psr.toByte()))
        connection.sendCommand(CMD_PWR, pwr.copyOf())
        connection.sendCommand(
            CMD_TRES,
            byteArrayOf((width and 0xFE).toByte(), ((height shr 8) and 1).toByte(), (height and 0xFF).toByte()),
        )
        connection.sendCommand(CMD_CDI, byteArrayOf(cdi.toByte()))
        connection.sendCommand(CMD_TSE, byteArrayOf(tse.toByte()))
        writeLuts()
    }

    /** The eight LUTs, commands 0x20..0x27, 15 bytes each. */
    protected fun writeLuts() {
        for (i in 0 until 8) {
            connection.sendCommand(CMD_LUT + i, lutData.copyOfRange(i * 15, (i + 1) * 15))
        }
    }

    protected open fun wake() {
        asleep = false
        initSequence()
    }

    protected fun sendZeros(total: Int) {
        var left = total
        val zeros = ByteArray(512)
        while (left > 0) {
            val n = minOf(left, zeros.size)
            connection.sendData(if (n == zeros.size) zeros else zeros.copyOf(n))
            left -= n
        }
    }

    protected fun sendInverted(plane: ByteArray, from: Int, to: Int) {
        val block = ByteArray(64)
        var i = from
        while (i < to) {
            val n = minOf(block.size, to - i)
            for (k in 0 until n) block[k] = plane[i + k].toInt().inv().toByte()
            connection.sendData(if (n == block.size) block else block.copyOf(n))
            i += block.size
        }
    }

    protected fun writePlanes() {
        connection.sendCommand(CMD_DTM1, ByteArray(0))
        if (ddx == 1) connection.sendData(bw) else sendInverted(bw, 0, bwSize)
        connection.sendCommand(CMD_DTM2, ByteArray(0))
        val r = red
        if (r == null) sendZeros(redSize) else connection.sendData(r)
    }

    protected fun powerCycleRefresh() {
        powerOn()
        connection.sendCommand(CMD_DRF, ByteArray(0))
        waitReady()
        powerOff()
    }

    protected fun powerOn() {
        connection.sendCommand(CMD_PON, ByteArray(0))
        powered = true
        waitReady()
    }

    protected fun powerOff() {
        connection.sendCommand(CMD_POF, ByteArray(0))
        powered = false
        waitReady()
    }
}
