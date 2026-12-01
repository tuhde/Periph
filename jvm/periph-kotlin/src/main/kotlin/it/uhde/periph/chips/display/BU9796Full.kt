package it.uhde.periph.chips.display

import it.uhde.periph.connection.Connection

/**
 * BU9796 full interface — extends [BU9796Minimal] with display on/off,
 * contrast (EVR), duty/bias, frame frequency, inversion mode, all-pixel
 * control, software reset, register read-back and shadow-RAM pixel read.
 *
 * @param connection configured I²C connection bound to 0x3E
 */
class BU9796Full(connection: Connection) : BU9796Minimal(connection) {

    /** All-pixel mode for [allPixels] (APCTL). */
    enum class AllPixels(internal val bits: Int) {
        /** Show the display RAM. */
        NORMAL(0),

        /** All pixels on (APON). */
        ON(2),

        /** All pixels off (APOFF). */
        OFF(1),
    }

    private companion object {
        val RATES = intArrayOf(80, 71, 64, 50, 233, 197, 160, 122)
    }

    private fun command(vararg cmds: Int) {
        connection.write(ByteArray(cmds.size) { cmds[it].toByte() })
    }

    private fun modeset(): Int {
        val frsel = if (RATES.indexOf(hz) >= 4) 1 else 0
        return MODESET or (frsel shl 1) or (if (duty8) 0 else 1)
    }

    /** Display on (ICSET P0, keeps the waveform bit), then wait two frames. */
    fun displayOn() {
        display = true
        command(icset())
        frameWait(hz)
    }

    /** Display off (ICSET P0 = 0, keeps the waveform bit). */
    fun displayOff() {
        display = false
        command(icset())
    }

    /**
     * Set the electrical volume register (EVRSET).
     *
     * @param evr 0–31; 0 drives V0 = VLCD, 31 about 0.49 × VLCD
     * @throws IllegalArgumentException if evr is outside 0–31
     */
    fun setContrast(evr: Int) {
        require(evr in 0..31) { "evr must be 0-31" }
        command(EVRSET or evr)
    }

    /**
     * Select duty and bias (MODESET P0).
     *
     * @param duty8 true = 1/8 duty and 1/4 bias, false = 1/4 duty and 1/3 bias
     */
    fun setDuty(duty8: Boolean) {
        this.duty8 = duty8
        command(modeset())
    }

    /**
     * Set the frame frequency (DISCTL P3 P2 + MODESET FRSEL).
     *
     * @param hz 80, 71, 64 or 50 (normal mode) or 233, 197, 160 or 122 (200 Hz mode)
     * @throws IllegalArgumentException on any other value
     */
    fun setFrameRate(hz: Int) {
        val i = RATES.indexOf(hz)
        require(i >= 0) { "hz must be one of 80, 71, 64, 50, 233, 197, 160, 122" }
        this.hz = hz
        command(DISCTL or ((i % 4) shl 2), modeset())
    }

    /**
     * Select the LCD drive waveform (ICSET P2, keeps the display bit).
     *
     * @param line true = line inversion, false = frame inversion (reset)
     */
    fun setInversion(line: Boolean) {
        frameInversion = !line
        command(icset())
    }

    /**
     * Force all pixels on or off, or return to RAM display (APCTL).
     *
     * @param mode [AllPixels.NORMAL], [AllPixels.ON] or [AllPixels.OFF]
     */
    fun allPixels(mode: AllPixels) {
        command(APCTL or mode.bits)
    }

    /**
     * Software reset (ICSET P1, 0xF2): display off, EVR 0, 80 Hz, frame
     * inversion, 1/8 duty. The DDRAM and the shadow RAM keep their contents;
     * call [update] and [displayOn] afterwards.
     */
    fun softwareReset() {
        command(ICSET_RESET)
        resetState()
    }

    /**
     * Read REG1 or REG2 in read mode (ADSET 0x8F / 0x90, then a separate read).
     *
     * @param which 1 (FRSEL, duty, reset condition, EVR) or 2 (frame frequency, waveform, display, APON, APOFF)
     * @return the register byte, 0–255
     * @throws IllegalArgumentException if which is not 1 or 2
     */
    fun readRegister(which: Int): Int {
        require(which == 1 || which == 2) { "which must be 1 or 2" }
        command(ADSET_READ or (if (which == 1) 0x0F else 0x10))
        return connection.read(1)[0].toInt() and 0xFF
    }

    /**
     * Return one segment from the shadow RAM (no bus access).
     *
     * @param seg segment column, 0–14
     * @param com common line, 0–7
     * @return true if the segment is set
     * @throws IllegalArgumentException if seg or com is out of range
     */
    fun getPixel(seg: Int, com: Int): Boolean {
        checkSegCom(seg, com)
        return shadow[seg].toInt() and (1 shl com) != 0
    }
}
