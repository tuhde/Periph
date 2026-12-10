package it.uhde.periph.chips.display

import it.uhde.periph.connection.DisplayConn
import java.io.IOException

/**
 * SSD1351 128 x 128 RGB OLED controller — minimal driver.
 *
 * Drives a 128 x 128 (or 128 x 96) 65k-colour OLED over 4-wire SPI (write-only).
 * The picture is kept in a width x height RGB565 framebuffer (32 768 bytes at
 * 128 x 128, high byte first) and sent to the display RAM by [show].
 *
 * The connection is a [DisplayConn] with no BUSY pin (see
 * `specs/transport_display.md`). Unlike the SSD1331 the SSD1351 takes command
 * parameters with D/C# high, so the driver sends `sendCommand(cmd, params)` and
 * writes RAM as `sendCommand(0x5C, pixels)`. After reset the commands `0xA2`,
 * `0xB1`, `0xB3`, `0xBB`, `0xBE` are locked; the initialisation unlocks them.
 *
 * The constructor runs the initialisation sequence: hardware reset (100 ms
 * settle), unlock, display off, multiplex height, start line and offset 0,
 * re-map, linear gray table, contrast `8A 51 8A`, master contrast 15, normal
 * display, display RAM cleared, display on, 200 ms wait. The framebuffer is
 * cleared to black.
 *
 * @param connection display connection (no BUSY pin)
 * @param width visible columns 1..128
 * @param height visible rows 16..128 (96 for the 1.27inch module)
 * @param remap re-map / colour depth byte (`0x44`: 65k, colour sequence swapped)
 * @throws IOException if the bus fails
 * @throws IllegalArgumentException if width or height is out of range
 */
open class Ssd1351Minimal(
    protected val connection: DisplayConn,
    protected val width: Int = WIDTH,
    protected val height: Int = HEIGHT,
    remap: Int = 0x44,
) {

    companion object {
        const val WIDTH = 128
        const val HEIGHT = 128
        const val BUFFER_SIZE = WIDTH * HEIGHT * 2

        const val BLACK = 0x0000
        const val WHITE = 0xFFFF
        const val RED = 0xF800
        const val GREEN = 0x07E0
        const val BLUE = 0x001F
        const val YELLOW = 0xFFE0
        const val CYAN = 0x07FF
        const val MAGENTA = 0xF81F

        const val CMD_COLUMN = 0x15
        const val CMD_ROW = 0x75
        const val CMD_WRITE_RAM = 0x5C
        const val CMD_REMAP = 0xA0
        const val CMD_START_LINE = 0xA1
        const val CMD_OFFSET = 0xA2
        const val CMD_MODE_NORMAL = 0xA6
        const val CMD_FUNCTION = 0xAB
        const val CMD_DISPLAY_OFF = 0xAE
        const val CMD_DISPLAY_ON = 0xAF
        const val CMD_PHASE = 0xB1
        const val CMD_CLOCK = 0xB3
        const val CMD_VSL = 0xB4
        const val CMD_GPIO = 0xB5
        const val CMD_PRECHARGE2 = 0xB6
        const val CMD_GRAY_TABLE = 0xB8
        const val CMD_GRAY_LINEAR = 0xB9
        const val CMD_PRECHARGE_V = 0xBB
        const val CMD_VCOMH = 0xBE
        const val CMD_CONTRAST = 0xC1
        const val CMD_MASTER = 0xC7
        const val CMD_MUX = 0xCA
        const val CMD_LOCK = 0xFD
        const val CMD_SCROLL_SETUP = 0x96
        const val CMD_SCROLL_STOP = 0x9E
        const val CMD_SCROLL_START = 0x9F

        /** Pack 8-bit R, G, B into RGB565. */
        @JvmStatic
        fun rgb(r: Int, g: Int, b: Int): Int = ((r and 0xF8) shl 8) or ((g and 0xFC) shl 3) or ((b and 0xFF) shr 3)
    }

    protected val fb: ByteArray
    protected var remapValue: Int = remap and 0xFF
    protected var deep: Boolean = false

    init {
        require(width in 1..128) { "width must be 1..128" }
        require(height in 16..128) { "height must be 16..128" }
        fb = ByteArray(width * height * 2)
        initSequence()
    }

    /** Visible columns. */
    fun width(): Int = width

    /** Visible rows. */
    fun height(): Int = height

    /** Fill the framebuffer with one RGB565 colour. The display is unchanged until [show]. */
    fun clear(color: Int) {
        val hi = (color shr 8).toByte()
        val lo = color.toByte()
        var i = 0
        while (i < fb.size) {
            fb[i] = hi
            fb[i + 1] = lo
            i += 2
        }
    }

    /** Set one framebuffer pixel. Out-of-range coordinates are ignored. */
    fun setPixel(x: Int, y: Int, color: Int) {
        if (x < 0 || y < 0 || x >= width || y >= height) return
        val i = (y * width + x) * 2
        fb[i] = (color shr 8).toByte()
        fb[i + 1] = color.toByte()
    }

    /**
     * Send the whole framebuffer to the display RAM: the column and row windows,
     * then one Write RAM (`0x5C`) command with the framebuffer.
     */
    @Throws(IOException::class)
    fun show() {
        window(0, 0, width - 1, height - 1)
        connection.sendCommand(CMD_WRITE_RAM, fb)
    }

    /** Switch the display on (`0xAF`); the RAM content is shown. */
    @Throws(IOException::class)
    fun displayOn() = cmd(CMD_DISPLAY_ON)

    /** Switch the display off (`0xAE`); the RAM content is kept. */
    @Throws(IOException::class)
    fun displayOff() = cmd(CMD_DISPLAY_OFF)

    /** Send one command with its parameters (parameters with D/C# high). */
    protected fun cmd(command: Int, vararg params: Int) {
        connection.sendCommand(command and 0xFF, ByteArray(params.size) { params[it].toByte() })
    }

    protected fun window(x0: Int, y0: Int, x1: Int, y1: Int) {
        cmd(CMD_COLUMN, x0, x1)
        cmd(CMD_ROW, y0, y1)
    }

    private fun initSequence() {
        connection.reset()
        connection.delay(100)
        cmd(CMD_LOCK, 0x12)
        cmd(CMD_LOCK, 0xB1)
        cmd(CMD_DISPLAY_OFF)
        cmd(CMD_MUX, height - 1)
        cmd(CMD_START_LINE, 0x00)
        cmd(CMD_OFFSET, 0x00)
        cmd(CMD_REMAP, remapValue)
        cmd(CMD_GRAY_LINEAR)
        cmd(CMD_CONTRAST, 0x8A, 0x51, 0x8A)
        cmd(CMD_MASTER, 0x0F)
        cmd(CMD_MODE_NORMAL)
        window(0, 0, 127, 127)
        val zeros = ByteArray(2048)
        connection.sendCommand(CMD_WRITE_RAM, zeros)
        repeat(15) { connection.sendData(zeros) }
        cmd(CMD_DISPLAY_ON)
        connection.delay(200)
    }
}
