package it.uhde.periph.chips.display

import it.uhde.periph.connection.DisplayConn
import java.io.IOException

/**
 * PCD8544 48 x 84 monochrome LCD controller-driver (Nokia 3310 / 5110 displays) — minimal driver (4-wire SPI).
 *
 * SPI mode 0, at most 4 MHz, through a display connection (CS = SCE, D/C, RES). The chip cannot be read, so
 * initialisation cannot detect a missing display.
 *
 * All drawing goes into a 504-byte framebuffer (6 banks of 84 columns, bit 0 = top pixel of the bank); [show] sends
 * it to the display RAM. A blank screen usually means that the contrast (LCD voltage VOP) is too low, a solid black
 * one that it is too high; adjust the contrast first, then the bias. `VLCD = 3.06 V + VOP * 0.06 V`.
 *
 * @param connection display connection (CS, D/C, RES)
 * @param contrast LCD voltage VOP, 0..90 (60 is about 6.7 V, common module practice)
 * @param bias bias system BS, 0..7
 * @param tempCoefficient VLCD temperature coefficient, 0..3
 * @throws IllegalArgumentException if a setting is out of range
 * @throws IOException if a transfer fails
 */
open class PCD8544Minimal(connection: DisplayConn, contrast: Int = 60, bias: Int = 3, tempCoefficient: Int = 0) {

    companion object {
        const val WIDTH = 84
        const val HEIGHT = 48
        /** Number of 8-pixel banks. */
        const val PAGES = 6

        const val CMD_FUNCTION = 0x20     // | PD << 2 | V << 1 | H
        const val CMD_EXTENDED = 0x21     // function set with H = 1
        const val CMD_POWER_DOWN = 0x24   // function set with PD = 1
        const val CMD_BLANK = 0x08
        const val CMD_ALL_ON = 0x09
        const val CMD_NORMAL = 0x0C
        const val CMD_INVERSE = 0x0D
        const val CMD_TEMP = 0x04         // | TC (H = 1)
        const val CMD_BIAS = 0x10         // | BS (H = 1)
        const val CMD_VOP = 0x80          // | VOP (H = 1)
        const val CMD_Y = 0x40            // | bank (H = 0)
        const val CMD_X = 0x80            // | column (H = 0)

        @JvmStatic
        protected fun check(value: Int, max: Int, name: String): Int {
            require(value in 0..max) { "$name must be 0..$max" }
            return value
        }
    }

    protected var vop = check(contrast, 90, "contrast")
    protected var biasSystem = check(bias, 7, "bias")
    protected var tempBits = check(tempCoefficient, 3, "tempCoefficient")
    protected var displayEnabled = true
    protected var inverted = false
    protected var allPixelsOn = false
    protected val canvas = MonoFramebuffer(WIDTH, HEIGHT)
    protected val bus: MonoOledBus = MonoOledSpiBus(connection, WIDTH)

    init {
        bus.hardwareReset()
        sendSettings()
        writeBlank()
        command(CMD_NORMAL)
    }

    /** Zero the framebuffer. Call [show] to update the panel. */
    fun clear() = canvas.clear()

    /**
     * Set or clear one pixel in the framebuffer. Out-of-range coordinates are ignored.
     *
     * @param x column, 0..83
     * @param y row, 0..47
     * @param on true to set the pixel, false to clear it
     */
    @JvmOverloads
    fun setPixel(x: Int, y: Int, on: Boolean = true) = canvas.setPixel(x, y, on)

    /** Write the whole framebuffer to the display RAM (address 0, 0, then 504 data bytes). */
    fun show() {
        setAddress(0)
        bus.writeData(canvas.data, 0, WIDTH * PAGES)
    }

    protected fun command(vararg values: Int) {
        bus.writeCommands(ByteArray(values.size) { values[it].toByte() })
    }

    protected fun sendSettings() {
        command(CMD_EXTENDED, CMD_TEMP or tempBits, CMD_BIAS or biasSystem, CMD_VOP or vop, CMD_FUNCTION)
    }

    protected fun setAddress(page: Int) = command(CMD_Y or page, CMD_X)

    protected fun writeBlank() {
        setAddress(0)
        bus.writeData(ByteArray(WIDTH * PAGES), 0, WIDTH * PAGES)
    }

    /** Display control byte of the cached state: blank wins over all-on, which wins over inverse. */
    protected fun mode(): Int = when {
        !displayEnabled -> CMD_BLANK
        allPixelsOn -> CMD_ALL_ON
        inverted -> CMD_INVERSE
        else -> CMD_NORMAL
    }
}
