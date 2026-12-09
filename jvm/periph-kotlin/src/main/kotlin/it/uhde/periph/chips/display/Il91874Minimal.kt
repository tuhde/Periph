package it.uhde.periph.chips.display

import it.uhde.periph.connection.DisplayConn
import java.io.IOException

/**
 * IL91874 black/white e-paper controller — minimal driver.
 *
 * Drives a 320 x 300 (up to 320 source x 300 gate) black/white electrophoretic
 * panel (Waveshare 2.7inch e-Paper V1 believed, unverified; the IL0373 / IL0398
 * command family with partial-window commands; the datasheet is the Good
 * Display IL91874 specification v0.3). The driver keeps the picture in a
 * framebuffer and sends it on [show]. Every update is the datasheet sequence
 * `DTM1 + DTM2 -> PON -> DRF -> POF`, waiting on BUSY_N (active low) after each
 * power/refresh step; [show] blocks for the whole refresh (no stated duration;
 * not yet measured).
 *
 * The connection is a [DisplayConn], which owns CS#, D/C#, RES# and BUSY_N (see
 * `specs/transport_display.md`); SIMPLEX wiring is enough.
 *
 * Pixel polarity: black/white mode (PSR.BWR = 1, CDI.DDX = 01): bit 1 = white,
 * bit 0 = black. The controller drives a pixel only when its NEW and OLD bits
 * differ, so the driver sends OLD = NOT NEW and every pixel is driven to its
 * final state.
 *
 * The constructor runs the initialisation sequence: hardware reset, wait for
 * BUSY_N, PSR 0x1F (B/W, LUT from OTP, scan up, shift right, booster on), TRES
 * and CDI 0x97 (VBD = 10, DDX = 01). The panel picture is left unchanged until
 * [show].
 *
 * @param connection display connection
 * @param width pixels per row, even, 2..320
 * @param height rows, 1..300
 * @param busyTimeoutMs limit for every BUSY_N wait in milliseconds, `<= 0` for
 *   no limit (30 s is a good default; the refresh has no stated duration)
 * @throws IllegalArgumentException if width or height is out of range
 * @throws IOException if the bus fails or BUSY_N never goes high
 */
open class Il91874Minimal @JvmOverloads constructor(
    protected val connection: DisplayConn,
    val width: Int = MAX_WIDTH,
    val height: Int = MAX_HEIGHT,
    protected val busyTimeoutMs: Long = 30_000L,
) {

    companion object {
        const val BLACK = 0
        const val WHITE = 1
        const val RED = 2

        const val MODE_KW = 0
        const val MODE_KWR = 1

        const val MAX_WIDTH = 320
        const val MAX_HEIGHT = 300

        const val CMD_PSR = 0x00
        const val CMD_PWR = 0x01
        const val CMD_POF = 0x02
        const val CMD_PFS = 0x03
        const val CMD_PON = 0x04
        const val CMD_BTST = 0x06
        const val CMD_DSLP = 0x07
        const val CMD_DTM1 = 0x10
        const val CMD_DRF = 0x12
        const val CMD_DTM2 = 0x13
        const val CMD_PDTM1 = 0x14
        const val CMD_PDTM2 = 0x15
        const val CMD_PDRF = 0x16
        const val CMD_LUTC = 0x20
        const val CMD_OSC = 0x30
        const val CMD_TSC = 0x40
        const val CMD_TSE = 0x41
        const val CMD_CDI = 0x50
        const val CMD_LPD = 0x51
        const val CMD_TRES = 0x61
        const val CMD_REV = 0x70
        const val CMD_FLG = 0x71
        const val CMD_VV = 0x81
        const val CMD_VDCS = 0x82
        const val CMD_ROTP = 0xA2
    }

    protected val rowBytes: Int
    protected val size: Int
    protected val bw: ByteArray
    protected var red: ByteArray? = null // allocated by Il91874Full.setMode(MODE_KWR)
    protected var pixelMode: Int = MODE_KW
    protected var psr: Int = 0x1F
    protected var cdi: Int = 0x97
    protected var tse: Int = -1 // TSE value sent after PON, -1 = not set
    protected var powered: Boolean = false
    protected var asleep: Boolean = false

    init {
        require(width in 2..MAX_WIDTH && width % 2 == 0) { "width must be even in 2..$MAX_WIDTH" }
        require(height in 1..MAX_HEIGHT) { "height must be in 1..$MAX_HEIGHT" }
        rowBytes = (width + 7) / 8
        size = rowBytes * height
        bw = ByteArray(size) { 0xFF.toByte() }
        initSequence()
    }

    /**
     * Fill the framebuffer with one colour. The panel is unchanged until [show].
     *
     * @param color [WHITE] or [BLACK]; [RED] in [MODE_KWR] (black in [MODE_KW])
     */
    fun clear(color: Int = WHITE) {
        bw.fill(if (color == WHITE) 0xFF.toByte() else 0x00)
        red?.fill(if (color == RED && pixelMode == MODE_KWR) 0xFF.toByte() else 0x00)
    }

    /**
     * Set one pixel in the framebuffer. Out-of-range coordinates are ignored.
     * [RED] is drawn as black in [MODE_KW].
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
        red?.let {
            it[index] = if (color == RED && pixelMode == MODE_KWR) (it[index].toInt() or mask).toByte()
            else (it[index].toInt() and mask.inv()).toByte()
        }
    }

    /**
     * Write the planes to the controller and run a full display update: DTM1,
     * DTM2, PON, wait BUSY_N, DRF, wait BUSY_N, POF, wait BUSY_N. A sleeping
     * controller is woken (hardware reset + initialisation) first.
     *
     * @throws IOException on a bus error or when a BUSY_N wait exceeds the timeout
     */
    fun show() {
        if (asleep) wake()
        writePlanes()
        powerCycleRefresh()
    }

    /**
     * Put the controller into deep sleep (`POF` if powered, then `DSLP` with
     * check code 0xA5). Only a
     * hardware reset restores communication; [show] and `Il91874Full.wake` do
     * that. The panel keeps its image.
     *
     * @throws IOException on a bus error
     */
    fun sleep() {
        if (powered) {
            connection.sendCommand(CMD_POF, ByteArray(0))
            powered = false
            waitReady()
        }
        connection.sendCommand(CMD_DSLP, byteArrayOf(0xA5.toByte()))
        asleep = true
    }

    protected fun waitReady() {
        if (!connection.waitBusy(false, busyTimeoutMs)) {
            throw IOException("IL91874: BUSY_N did not go high within $busyTimeoutMs ms")
        }
    }

    protected fun initSequence() {
        powered = false
        connection.reset()
        waitReady()
        connection.sendCommand(CMD_PSR, byteArrayOf(psr.toByte()))
        connection.sendCommand(
            CMD_TRES,
            byteArrayOf(
                ((width shr 8) and 1).toByte(), (width and 0xFE).toByte(),
                ((height shr 8) and 1).toByte(), (height and 0xFF).toByte(),
            ),
        )
        // KW: VBD = 10, DDX = 01 (0x97); KWR: VBD = 11, DDX = 01 (0xD7)
        connection.sendCommand(CMD_CDI, byteArrayOf(cdi.toByte()))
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

    protected fun sendPlane(cmd: Int, plane: ByteArray?) {
        connection.sendCommand(cmd, ByteArray(0))
        if (plane == null) sendZeros(size) else connection.sendData(plane)
    }

    protected fun sendInverted(plane: ByteArray, from: Int, to: Int) {
        val block = ByteArray(64)
        var i = from
        while (i < to) {
            val n = minOf(block.size, to - i)
            for (k in 0 until n) block[k] = plane[i + k].toInt().inv().toByte()
            connection.sendData(if (n == block.size) block else block.copyOf(n))
            i += n
        }
    }

    protected fun writePlanes() {
        if (pixelMode == MODE_KW) {
            connection.sendCommand(CMD_DTM1, ByteArray(0))
            sendInverted(bw, 0, size) // OLD = NOT NEW
            sendPlane(CMD_DTM2, bw) // NEW
        } else {
            sendPlane(CMD_DTM1, bw)
            sendPlane(CMD_DTM2, red)
        }
    }

    protected fun powerCycleRefresh() {
        powerOn()
        connection.sendCommand(CMD_DRF, ByteArray(0))
        waitReady()
        powerOff()
    }

    /** PON, wait BUSY_N, then the stored TSE (only active after PON). */
    protected fun powerOn() {
        connection.sendCommand(CMD_PON, ByteArray(0))
        powered = true
        waitReady()
        if (tse >= 0) connection.sendCommand(CMD_TSE, byteArrayOf(tse.toByte()))
    }

    protected fun powerOff() {
        connection.sendCommand(CMD_POF, ByteArray(0))
        powered = false
        waitReady()
    }
}
