package it.uhde.periph.chips.display

import it.uhde.periph.connection.Connection
import java.io.IOException

/**
 * SSD1327 128 x 128 16-gray OLED controller-driver — minimal driver (I2C).
 *
 * Drives a 4-bit gray-scale SSD1327 OLED panel (e.g. a 1.5" 128 x 128 module) over I2C at `0x3C` (SA0 = VSS) or
 * `0x3D` (SA0 = VCI). The OLED supply VCC (8-18 V) is external.
 *
 * All drawing goes into a framebuffer of `(width / 2) * height` bytes in RAM order (row-major; one byte holds two
 * horizontally adjacent pixels, the LOW nibble is the left pixel). A pixel value 0..15 is the gray-scale table index
 * (0 = off, 15 = brightest). [show] sends it to the display RAM. The initialisation follows the datasheet power-on
 * flow: reset, 300 ms wait, setup stream, RAM clear, display on + 200 ms.
 *
 * The same driver runs over 4-wire SPI as [SSD1327SpiMinimal] / [SSD1327SpiFull].
 *
 * @param bus transport (use the public constructor with a [Connection])
 * @param width visible columns, even, 2..128
 * @param height rows, 16..128
 * @param remap value for the `0xA0` re-map command (`0x00` is the chip's reset value)
 * @throws IllegalArgumentException if width or height is out of range
 * @throws IOException if a transfer fails
 */
open class SSD1327Minimal protected constructor(
    protected val bus: MonoOledBus,
    protected val width: Int,
    protected val height: Int,
    remap: Int,
) {

    /** Construct on an I2C connection at 0x3C or 0x3D and run the initialisation sequence (about 500 ms). */
    constructor(
        connection: Connection,
        width: Int = 128,
        height: Int = HEIGHT,
        remap: Int = 0x00,
    ) : this(MonoOledI2cBus(connection), width, height, remap)

    companion object {
        const val WIDTH = 128
        const val HEIGHT = 128
        const val GRAY_MIN = 0
        const val GRAY_MAX = 15
        /** Largest write in bytes including the control byte (the 32-byte limit of some I2C layers). */
        const val I2C_CHUNK = MonoOledI2cBus.CHUNK

        const val CMD_COLUMN = 0x15
        const val CMD_ROW = 0x75
        const val CMD_CONTRAST = 0x81
        const val CMD_REMAP = 0xA0
        const val CMD_START_LINE = 0xA1
        const val CMD_OFFSET = 0xA2
        const val CMD_MODE_NORMAL = 0xA4
        const val CMD_MULTIPLEX = 0xA8
        const val CMD_FUNCTION_A = 0xAB
        const val CMD_DISPLAY_OFF = 0xAE
        const val CMD_DISPLAY_ON = 0xAF
        const val CMD_PHASE = 0xB1
        const val CMD_CLOCK = 0xB3
        const val CMD_GPIO = 0xB5
        const val CMD_PRECHARGE2 = 0xB6
        const val CMD_GRAY_TABLE = 0xB8
        const val CMD_GRAY_LINEAR = 0xB9
        const val CMD_PRECHARGE_V = 0xBC
        const val CMD_VCOMH = 0xBE
        const val CMD_FUNCTION_B = 0xD5
        const val CMD_LOCK = 0xFD

        @JvmStatic
        protected fun sleepMs(ms: Long) {
            try {
                Thread.sleep(ms)
            } catch (e: InterruptedException) {
                Thread.currentThread().interrupt()
                throw IOException("interrupted", e)
            }
        }
    }

    protected val rowBytes: Int
    protected val fb: ByteArray
    protected var remapValue: Int = remap and 0xFF
    protected var deepSleep: Boolean = false
    protected var secondPrecharge: Boolean = false
    protected var extVsl: Boolean = false

    init {
        require(width in 2..WIDTH && width % 2 == 0) { "width must be even, 2..128" }
        require(height in 16..HEIGHT) { "height must be 16..128" }
        rowBytes = width / 2
        fb = ByteArray(rowBytes * height)
        initSequence()
    }

    /** @return the visible columns of the framebuffer */
    fun width(): Int = width

    /** @return the rows of the framebuffer */
    fun height(): Int = height

    /**
     * Fill the framebuffer with a gray level. Call [show] to update the panel.
     *
     * @param gray gray level 0..15
     */
    fun clear(gray: Int = 0) {
        val g = gray and 0x0F
        fb.fill((g or (g shl 4)).toByte())
    }

    /**
     * Set one pixel in the framebuffer. Out-of-range coordinates are ignored.
     *
     * @param x column, 0 .. width - 1
     * @param y row, 0 .. height - 1
     * @param gray gray level 0..15
     */
    fun setPixel(x: Int, y: Int, gray: Int = GRAY_MAX) {
        if (x < 0 || y < 0 || x >= width || y >= height) return
        val i = y * rowBytes + (x shr 1)
        val g = gray and 0x0F
        val old = fb[i].toInt() and 0xFF
        fb[i] = (if (x and 1 != 0) (old and 0x0F) or (g shl 4) else (old and 0xF0) or g).toByte()
    }

    /**
     * Write the whole framebuffer to the display RAM (column and row window, then `width / 2 * height` data bytes).
     *
     * @throws IOException if a transfer fails
     */
    fun show() {
        setWindow(0, rowBytes - 1, 0, height - 1)
        bus.writeData(fb, 0, fb.size)
    }

    // ---- internals ------------------------------------------------------------------------

    protected fun command(vararg values: Int) {
        bus.writeCommands(ByteArray(values.size) { values[it].toByte() })
    }

    protected fun setWindow(col0: Int, col1: Int, row0: Int, row1: Int) {
        command(CMD_COLUMN, col0, col1, CMD_ROW, row0, row1)
    }

    /** Datasheet power-on flow: reset, wait, setup stream, RAM clear, display on. */
    private fun initSequence() {
        bus.hardwareReset()
        sleepMs(300)
        command(
            CMD_LOCK, 0x12,
            CMD_DISPLAY_OFF,
            CMD_MULTIPLEX, height - 1,
            CMD_START_LINE, 0x00,
            CMD_OFFSET, 0x00,
            CMD_REMAP, remapValue,
            CMD_FUNCTION_A, 0x01,
            CMD_CONTRAST, 0x7F,
            CMD_PHASE, 0x74,
            CMD_CLOCK, 0x00,
            CMD_GRAY_LINEAR,
            CMD_PRECHARGE_V, 0x05,
            CMD_VCOMH, 0x05,
            CMD_MODE_NORMAL,
        )
        show() // the framebuffer is still zero: this is the RAM clear
        command(CMD_DISPLAY_ON)
        sleepMs(200)
    }
}
