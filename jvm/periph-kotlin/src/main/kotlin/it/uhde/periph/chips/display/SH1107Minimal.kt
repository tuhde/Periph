package it.uhde.periph.chips.display

import it.uhde.periph.connection.Connection
import java.io.IOException

/**
 * SH1107 128 x 128 OLED controller-driver — minimal driver (I2C).
 *
 * Drives a monochrome SH1107 OLED panel (typically a 1.5" 128 x 128 module) over I2C at `0x3C` (SA0 = VSS) or `0x3D`
 * (SA0 = VDD1). The chip has 128 RAM columns and 16 pages, so there is no column offset.
 *
 * All drawing goes into a framebuffer of `width * height / 8` bytes (page-major, bit 0 = top pixel of the page);
 * [show] sends it page by page (page addressing) or column by column (vertical addressing, see
 * `SH1107Full.setAddressingMode`). The initialisation follows the datasheet power-on flow: setup stream with the
 * display off, DC-DC configured, RAM cleared, display on + 100 ms.
 *
 * The same driver runs over 4-wire SPI as [SH1107SpiMinimal] / [SH1107SpiFull].
 *
 * @param bus transport (use the public constructor with a [Connection])
 * @param width visible columns, 1..128
 * @param height rows, a multiple of 8, 8..128
 * @param internalDcdc true for the internal charge pump, false for an external VPP
 * @throws IllegalArgumentException if width or height is out of range
 * @throws IOException if a transfer fails
 */
open class SH1107Minimal protected constructor(
    protected val bus: MonoOledBus,
    protected val width: Int,
    protected val height: Int,
    internalDcdc: Boolean,
) {

    /** Construct on an I2C connection at 0x3C or 0x3D and run the initialisation sequence (about 150 ms). */
    constructor(
        connection: Connection,
        width: Int = 128,
        height: Int = HEIGHT,
        internalDcdc: Boolean = true,
    ) : this(MonoOledI2cBus(connection), width, height, internalDcdc)

    companion object {
        const val WIDTH = 128
        const val HEIGHT = 128
        /** Largest write in bytes including the control byte (the 32-byte limit of some I2C layers). */
        const val I2C_CHUNK = MonoOledI2cBus.CHUNK

        const val CMD_COL_LO = 0x00       // | A[3:0]
        const val CMD_COL_HI = 0x10       // | A[7:4]
        const val CMD_ADDRESSING = 0x20   // | mode (0 page, 1 vertical)
        const val CMD_START_LINE = 0xDC
        const val CMD_CONTRAST = 0x81
        const val CMD_SEG_REMAP = 0xA0    // | ADC
        const val CMD_ALL_ON = 0xA4       // | 1
        const val CMD_INVERT = 0xA6       // | 1
        const val CMD_MULTIPLEX = 0xA8
        const val CMD_DCDC = 0xAD
        const val CMD_DISPLAY = 0xAE      // | 1
        const val CMD_PAGE = 0xB0         // | A[3:0]
        const val CMD_SCAN = 0xC0         // | (scan << 3)
        const val CMD_OFFSET = 0xD3
        const val CMD_CLOCK = 0xD5
        const val CMD_PRECHARGE = 0xD9
        const val CMD_VCOM = 0xDB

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

    protected val pages: Int
    protected val canvas: MonoFramebuffer
    protected var useDcdc: Boolean = internalDcdc
    protected var adc: Int = 0
    protected var scan: Int = 0
    protected var vertical: Boolean = false

    init {
        require(width in 1..WIDTH) { "width must be 1..128" }
        require(height in 8..HEIGHT && height % 8 == 0) { "height must be a multiple of 8, 8..128" }
        pages = height / 8
        canvas = MonoFramebuffer(width, height)
        initSequence()
    }

    /** @return the visible columns of the framebuffer */
    fun width(): Int = width

    /** @return the rows of the framebuffer */
    fun height(): Int = height

    /** Zero the framebuffer. Call [show] to update the panel. */
    fun clear() {
        canvas.clear()
    }

    /**
     * Set or clear one pixel in the framebuffer. Out-of-range coordinates are ignored.
     *
     * @param x column, 0 .. width - 1
     * @param y row, 0 .. height - 1
     * @param on true to set the pixel, false to clear it
     */
    fun setPixel(x: Int, y: Int, on: Boolean = true) {
        canvas.setPixel(x, y, on)
    }

    /**
     * Write the whole framebuffer to the display RAM (page addressing: page + column command, then `width` data
     * bytes per page; vertical addressing: a column command per column, then that column's `height / 8` bytes).
     *
     * @throws IOException if a transfer fails
     */
    fun show() {
        if (vertical) {
            val cols = canvas.transposed()
            for (x in 0 until width) {
                bus.writeCommands(addressBytes(0, x))
                bus.writeData(cols, x * pages, pages)
            }
            return
        }
        for (page in 0 until pages) showPage0(page)
    }

    // ---- internals ------------------------------------------------------------------------

    protected fun command(vararg values: Int) {
        bus.writeCommands(ByteArray(values.size) { values[it].toByte() })
    }

    protected fun addressBytes(page: Int, column: Int): ByteArray = byteArrayOf(
        (CMD_PAGE or (page and 0x0F)).toByte(), (CMD_COL_LO or (column and 0x0F)).toByte(),
        (CMD_COL_HI or ((column shr 4) and 0x0F)).toByte(),
    )

    protected fun showPage0(page: Int) {
        bus.writeCommands(addressBytes(page, 0))
        bus.writeData(canvas.data, page * width, width)
    }

    /** Datasheet power-on flow: setup stream, DC-DC, RAM clear, display on. */
    private fun initSequence() {
        bus.hardwareReset()
        sleepMs(1)
        command(
            CMD_DISPLAY,
            CMD_CLOCK, 0x50,
            CMD_MULTIPLEX, height - 1,
            CMD_OFFSET, 0x00,
            CMD_START_LINE, 0x00,
            CMD_SEG_REMAP or adc,
            CMD_SCAN or (scan shl 3),
            CMD_CONTRAST, 0x80,
            CMD_PRECHARGE, 0x22,
            CMD_VCOM, 0x35,
            CMD_ADDRESSING,
            CMD_ALL_ON,
            CMD_INVERT,
        )
        command(CMD_DCDC, if (useDcdc) 0x81 else 0x80)
        val blank = ByteArray(WIDTH)
        for (page in 0 until HEIGHT / 8) {
            bus.writeCommands(addressBytes(page, 0))
            bus.writeData(blank, 0, WIDTH)
        }
        command(CMD_DISPLAY or 1)
        sleepMs(100)
    }
}
