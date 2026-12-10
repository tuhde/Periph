package it.uhde.periph.chips.display

import it.uhde.periph.connection.Connection
import java.io.IOException

/**
 * SH1107 OLED controller-driver — full driver.
 *
 * Extends [SH1107Minimal] with drawing primitives, contrast, sleep, invert, all-on test, flip, hardware scroll
 * (display start line), display offset, multiplex ratio, clock / oscillator, pre-charge, VCOM level, DC-DC
 * control, addressing mode, status and RAM reads (I2C only) and raw commands.
 *
 * @param bus transport (use the public constructor with a [Connection])
 * @param width visible columns, 1..128
 * @param height rows, a multiple of 8, 8..128
 * @param internalDcdc true for the internal charge pump, false for an external VPP
 */
open class SH1107Full protected constructor(
    bus: MonoOledBus,
    width: Int,
    height: Int,
    internalDcdc: Boolean,
) : SH1107Minimal(bus, width, height, internalDcdc) {

    /** Construct on an I2C connection at 0x3C or 0x3D and run the initialisation sequence (about 150 ms). */
    constructor(
        connection: Connection,
        width: Int = 128,
        height: Int = HEIGHT,
        internalDcdc: Boolean = true,
    ) : this(MonoOledI2cBus(connection), width, height, internalDcdc)

    // ---- framebuffer ----------------------------------------------------------------------

    /** Return a framebuffer pixel; out-of-range coordinates read as false. */
    fun getPixel(x: Int, y: Int): Boolean {
        return canvas.getPixel(x, y)
    }

    /** Set (or clear) the whole framebuffer. */
    fun fill(on: Boolean) {
        canvas.fill(on)
    }

    /** Draw a Bresenham line into the framebuffer. */
    fun drawLine(x0: Int, y0: Int, x1: Int, y1: Int, on: Boolean) {
        canvas.drawLine(x0, y0, x1, y1, on)
    }

    /** Draw a rectangle outline or a filled rectangle into the framebuffer. */
    fun drawRect(x: Int, y: Int, w: Int, h: Int, on: Boolean, fill: Boolean) {
        canvas.drawRect(x, y, w, h, on, fill)
    }

    /**
     * Copy a column-major bitmap (8 pixels per byte, bit 0 = top) into the framebuffer. [columns] holds
     * [heightPages] groups of columns, page by page: byte `p * n + c` is column `c` of page row `p`
     * (n = size / heightPages). The bitmap is clipped to the framebuffer; [y] must be a multiple of 8.
     *
     * @throws IllegalArgumentException if y is not a multiple of 8
     */
    fun blit(x: Int, y: Int, columns: ByteArray, heightPages: Int) {
        canvas.blit(x, y, columns, heightPages)
    }

    /**
     * Write one framebuffer page to the display RAM (cheaper partial update). Out-of-range pages are ignored.
     *
     * @throws IOException if a transfer fails
     */
    fun showPage(page: Int) {
        if (page in 0 until pages) showPage0(page)
    }

    // ---- display control ------------------------------------------------------------------

    /** Set the segment output current (contrast), 0..255 (reset 0x80). */
    fun setContrast(value: Int) = command(CMD_CONTRAST, value and 0xFF)

    /** Switch the display on or off (RAM and settings are kept). */
    fun setDisplay(on: Boolean) = command(CMD_DISPLAY or (if (on) 1 else 0))

    /** Display off; the DC-DC stops, RAM and settings are kept and stay writable. */
    fun sleep() = setDisplay(false)

    /** Display on, then wait 100 ms for VPP when the internal DC-DC is used. */
    fun wake() {
        setDisplay(true)
        sleepMs(if (useDcdc) 100 else 50)
    }

    /** Invert the displayed image without changing RAM. */
    fun setInvert(on: Boolean) = command(CMD_INVERT or (if (on) 1 else 0))

    /** Force all pixels on (test mode, RAM unchanged). */
    fun setAllOn(on: Boolean) = command(CMD_ALL_ON or (if (on) 1 else 0))

    /** Mirror columns (segment re-map) and/or rows (COM scan direction); the framebuffer is unchanged. */
    fun setFlip(horizontal: Boolean, vertical: Boolean) {
        adc = if (horizontal) 1 else 0
        scan = if (vertical) 1 else 0
        command(CMD_SEG_REMAP or adc, CMD_SCAN or (scan shl 3))
    }

    /** Set the RAM line shown at COM0 (hardware vertical scroll), 0..127. */
    fun setStartLine(line: Int) = command(CMD_START_LINE, line and 0x7F)

    /** Shift the COM mapping, 0..127. */
    fun setDisplayOffset(offset: Int) = command(CMD_OFFSET, offset and 0x7F)

    /** Set the multiplex ratio, 1..128. */
    fun setMultiplex(ratio: Int) = command(CMD_MULTIPLEX, (ratio - 1) and 0x7F)

    /** Set the clock divide ratio (1..16) and oscillator setting (0..15, 5 = nominal). */
    fun setClock(divide: Int, osc: Int) = command(CMD_CLOCK, ((osc and 0x0F) shl 4) or ((divide - 1) and 0x0F))

    /** Set the pre-charge (0..15, 0 = none) and discharge (1..15) periods in display clocks. */
    fun setPrecharge(precharge: Int, discharge: Int) =
        command(CMD_PRECHARGE, ((discharge and 0x0F) shl 4) or (precharge and 0x0F))

    /** Set the VCOM deselect level, 0..255 (reset 0x35; beta = 0.430 + 0.006415 x value up to 0x3F). */
    fun setVcomDeselect(value: Int) = command(CMD_VCOM, value and 0xFF)

    /**
     * Switch the internal DC-DC on or off (external VPP) and set its switching frequency (freq 0..7,
     * 0.6 .. 1.3 x SF); call with the display off.
     *
     * @throws IllegalArgumentException if [freq] is out of range
     */
    fun setDcdc(on: Boolean, freq: Int = 0) {
        require(freq in 0..7) { "freq must be 0..7" }
        useDcdc = on
        command(CMD_DCDC, 0x80 or (freq shl 1) or (if (on) 1 else 0))
    }

    /** Select page (false, reset) or vertical (true) addressing; [show] then uses the matching write procedure. */
    fun setAddressingMode(vertical: Boolean) {
        this.vertical = vertical
        command(CMD_ADDRESSING or (if (vertical) 1 else 0))
    }

    // ---- reads and raw access -------------------------------------------------------------

    /**
     * Read the status byte (I2C only): bit 7 BUSY, bit 6 = 1 when the display is off, bits 5..0 the chip ID 0x07.
     *
     * @throws UnsupportedOperationException on SPI (write-only)
     */
    fun readStatus(): Int {
        if (!bus.canRead()) throw UnsupportedOperationException("the SPI interface is write-only")
        return bus.readStatus()
    }

    /**
     * Read [n] bytes (at most 30) of display RAM (I2C only); the dummy byte after an address change is discarded.
     *
     * @throws UnsupportedOperationException on SPI (write-only)
     */
    fun readPage(page: Int, column: Int, n: Int): ByteArray {
        if (!bus.canRead()) throw UnsupportedOperationException("the SPI interface is write-only")
        bus.writeCommands(addressBytes(page, column))
        return bus.readRam(n)
    }

    /** Send raw bytes as one command stream. */
    fun sendCommand(vararg bytes: Int) = command(*bytes)
}
