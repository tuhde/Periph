package it.uhde.periph.chips.display

import it.uhde.periph.connection.DisplayConn
import it.uhde.periph.connection.PixelFormat
import java.io.IOException

/** Constants of one controller, supplied by the chip driver. */
data class MipiTftConfig(
    val ramWidth: Int,
    val ramHeight: Int,
    val format: PixelFormat,
    val colmod: Int,
    val resetWaitMs: Long,
    val swresetWaitMs: Long,
    val slpoutWaitMs: Long,
    val slpinWaitMs: Long,
)

/**
 * Shared base of the colour TFT controllers of the MIPI DCS command family —
 * minimal interface (see `specs/display/mipi_dcs_tft.md`).
 *
 * Chip drivers extend this class. There is no framebuffer: every drawing call
 * writes straight to display RAM through an address window.
 *
 * The constructor runs the initialisation sequence.
 *
 * @param connection display connection (no BUSY pin)
 * @param config controller constants
 * @param panelWidth panel columns in rotation 0
 * @param panelHeight panel rows in rotation 0
 * @param xOffset RAM column of the first visible pixel
 * @param yOffset RAM row of the first visible pixel
 * @param rotation 0..3 clockwise quarter turns
 * @param invert send INVON (true) or INVOFF
 * @param bgr panel colour filter is blue-green-red
 * @throws IOException if the bus fails
 * @throws IllegalArgumentException if the panel does not fit the RAM or rotation is not 0..3
 */
abstract class MipiTftMinimal(
    internal val connection: DisplayConn,
    internal val config: MipiTftConfig,
    private val panelWidth: Int,
    private val panelHeight: Int,
    internal val xOffset: Int,
    internal val yOffset: Int,
    rotation: Int,
    invert: Boolean,
    bgr: Boolean,
    private val mirrorX: Boolean = false,
) {

    companion object {
        const val BLACK = 0x0000
        const val WHITE = 0xFFFF
        const val RED = 0xF800
        const val GREEN = 0x07E0
        const val BLUE = 0x001F
        const val YELLOW = 0xFFE0
        const val CYAN = 0x07FF
        const val MAGENTA = 0xF81F

        internal const val CMD_SWRESET = 0x01
        internal const val CMD_SLPIN = 0x10
        internal const val CMD_SLPOUT = 0x11
        internal const val CMD_PTLON = 0x12
        internal const val CMD_NORON = 0x13
        internal const val CMD_INVOFF = 0x20
        internal const val CMD_INVON = 0x21
        internal const val CMD_GAMSET = 0x26
        internal const val CMD_DISPOFF = 0x28
        internal const val CMD_DISPON = 0x29
        internal const val CMD_CASET = 0x2A
        internal const val CMD_RASET = 0x2B
        internal const val CMD_RAMWR = 0x2C
        internal const val CMD_PTLAR = 0x30
        internal const val CMD_VSCRDEF = 0x33
        internal const val CMD_TEOFF = 0x34
        internal const val CMD_TEON = 0x35
        internal const val CMD_MADCTL = 0x36
        internal const val CMD_VSCSAD = 0x37
        internal const val CMD_IDMOFF = 0x38
        internal const val CMD_IDMON = 0x39
        internal const val CMD_COLMOD = 0x3A
        internal const val CMD_RDID1 = 0xDA

        private val ROTATION_BITS = intArrayOf(0x00, 0x60, 0xC0, 0xA0)

        /** Pack 8-bit R, G, B into RGB565. */
        @JvmStatic
        fun color565(r: Int, g: Int, b: Int): Int =
            ((r and 0xF8) shl 8) or ((g and 0xFC) shl 3) or ((b and 0xFF) shr 3)

        internal fun checkRotation(rotation: Int) =
            require(rotation in 0..3) { "rotation must be 0..3" }
    }

    internal var rotation = 0
    internal var bgr = bgr
    internal var currentWidth = 0
    internal var currentHeight = 0
    private var col = 0
    private var row = 0
    internal var scrollTop = 0
    internal var scrollRows = 0

    init {
        require(
            panelWidth >= 1 && panelHeight >= 1 && xOffset >= 0 && yOffset >= 0 &&
                xOffset + panelWidth <= config.ramWidth && yOffset + panelHeight <= config.ramHeight,
        ) { "panel does not fit the controller RAM" }
        require(!mirrorX || 2 * xOffset + panelWidth == config.ramWidth) { "mirrorX needs a panel centred on the RAM width" }
        checkRotation(rotation)
        applyRotation(rotation)
        connection.setBacklight(false)
        connection.reset()
        connection.delay(config.resetWaitMs)
        command(CMD_SWRESET)
        connection.delay(config.swresetWaitMs)
        command(CMD_SLPOUT)
        connection.delay(config.slpoutWaitMs)
        command(CMD_COLMOD, config.colmod)
        sendMadctl()
        command(if (invert) CMD_INVON else CMD_INVOFF)
        initExtra()
        command(CMD_NORON)
        fill(BLACK)
        command(CMD_DISPON)
        connection.setBacklight(true)
    }

    /** Vendor commands of a chip, sent during initialisation. The default sends nothing. */
    internal open fun initExtra() {}

    internal fun command(cmd: Int, vararg params: Int) =
        connection.sendCommand(cmd, ByteArray(params.size) { params[it].toByte() })

    /** Send a command with 16-bit big-endian parameters. */
    internal fun command16(cmd: Int, vararg values: Int) =
        connection.sendCommand(
            cmd,
            ByteArray(values.size * 2) { (values[it / 2] shr (if (it % 2 == 0) 8 else 0)).toByte() },
        )

    internal fun applyRotation(newRotation: Int) {
        val restX = config.ramWidth - panelWidth - xOffset
        val restY = config.ramHeight - panelHeight - yOffset
        val swapped = newRotation % 2 != 0
        rotation = newRotation
        currentWidth = if (swapped) panelHeight else panelWidth
        currentHeight = if (swapped) panelWidth else panelHeight
        col = intArrayOf(xOffset, yOffset, restX, restY)[newRotation]
        row = intArrayOf(yOffset, restX, restY, xOffset)[newRotation]
    }

    internal fun sendMadctl() = command(
        CMD_MADCTL,
        (ROTATION_BITS[rotation] xor (if (mirrorX) 0x40 else 0)) or (if (bgr) 0x08 else 0),
    )

    internal fun setWindow(x: Int, y: Int, w: Int, h: Int) {
        command16(CMD_CASET, x + col, x + col + w - 1)
        command16(CMD_RASET, y + row, y + row + h - 1)
    }

    private class Window(val x: Int, val y: Int, val w: Int, val h: Int)

    /** Intersect a rectangle with the screen; `null` when nothing is left. */
    private fun clip(x: Int, y: Int, w: Int, h: Int): Window? {
        if (w <= 0 || h <= 0) return null
        val x1 = minOf(x.toLong() + w, currentWidth.toLong()).toInt()
        val y1 = minOf(y.toLong() + h, currentHeight.toLong()).toInt()
        val x0 = maxOf(x, 0)
        val y0 = maxOf(y, 0)
        return if (x1 > x0 && y1 > y0) Window(x0, y0, x1 - x0, y1 - y0) else null
    }

    private inline fun memoryWrite(send: () -> Unit) {
        connection.beginWrite(CMD_RAMWR)
        try {
            send()
        } finally {
            connection.endWrite()
        }
    }

    /** Logical width at the current rotation. */
    fun width(): Int = currentWidth

    /** Logical height at the current rotation. */
    fun height(): Int = currentHeight

    /** Fill the whole screen with one RGB565 colour. */
    fun fill(color: Int) = fillRect(0, 0, currentWidth, currentHeight, color)

    /** Fill a rectangle, clipped to the screen; nothing is sent if it is off screen. */
    fun fillRect(x: Int, y: Int, w: Int, h: Int, color: Int) {
        val c = clip(x, y, w, h) ?: return
        setWindow(c.x, c.y, c.w, c.h)
        memoryWrite { connection.sendFill(color, c.w * c.h, config.format) }
    }

    /** Set one pixel; ignored outside the screen. */
    fun drawPixel(x: Int, y: Int, color: Int) = fillRect(x, y, 1, 1, color)

    /**
     * Copy a bitmap of big-endian RGB565 bytes to the screen, clipped to the screen.
     *
     * @throws IllegalArgumentException if [data] holds fewer than `w * h` pixels
     */
    fun blit(x: Int, y: Int, w: Int, h: Int, data: ByteArray) =
        copy(x, y, w, h, data.size / 2) { from, count ->
            connection.sendPixels(data, 2 * from, 2 * count, config.format)
        }

    /**
     * Copy a bitmap of 16-bit RGB565 values to the screen, clipped to the screen.
     *
     * @throws IllegalArgumentException if [pixels] holds fewer than `w * h` values
     */
    fun blit(x: Int, y: Int, w: Int, h: Int, pixels: ShortArray) =
        copy(x, y, w, h, pixels.size) { from, count ->
            connection.sendPixels(pixels, from, count, config.format)
        }

    private fun copy(x: Int, y: Int, w: Int, h: Int, pixels: Int, send: (Int, Int) -> Unit) {
        if (w <= 0 || h <= 0) return
        require(pixels >= w.toLong() * h) { "bitmap data is too short" }
        val c = clip(x, y, w, h) ?: return
        setWindow(c.x, c.y, c.w, c.h)
        val skipX = c.x - x
        val skipY = c.y - y
        memoryWrite {
            if (c.w == w) {
                send(skipY * w, c.w * c.h)
            } else {
                for (r in skipY until skipY + c.h) send(r * w + skipX, c.w)
            }
        }
    }

    /** Switch the display on (DISPON). */
    fun displayOn() = command(CMD_DISPON)

    /** Blank the display (DISPOFF); the RAM content is kept. */
    fun displayOff() = command(CMD_DISPOFF)

    /** Switch the module backlight (no effect without a BL pin on the connection). */
    fun setBacklight(on: Boolean) = connection.setBacklight(on)
}
