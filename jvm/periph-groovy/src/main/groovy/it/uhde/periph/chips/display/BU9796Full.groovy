package it.uhde.periph.chips.display

import groovy.transform.CompileStatic

import it.uhde.periph.connection.Connection

import java.io.IOException

/**
 * BU9796 full driver — extends {@link BU9796Minimal} with display on/off,
 * contrast (EVR), duty/bias, frame frequency, inversion mode, all-pixel
 * control, software reset, register read-back and shadow-RAM pixel read.
 */
@CompileStatic
class BU9796Full extends BU9796Minimal {

    /** All-pixel mode for {@link #allPixels}. */
    public enum AllPixels {
        /** Show the display RAM. */
        NORMAL(0),
        /** All pixels on (APON). */
        ON(2),
        /** All pixels off (APOFF). */
        OFF(1)

        final int bits

        AllPixels(int bits) {
            this.bits = bits
        }
    }

    private static final int[] RATES = [80, 71, 64, 50, 233, 197, 160, 122] as int[]

    /**
     * Construct the driver and run the start sequence (see {@link BU9796Minimal}).
     *
     * @param connection I²C connection bound to address 0x3E
     * @throws IOException on bus error
     */
    public BU9796Full(Connection connection) throws IOException {
        super(connection)
    }

    private static int rateIndex(int hz) {
        for (int i = 0; i < RATES.length; i++) if (RATES[i] == hz) return i
        return -1
    }

    private void command(int... cmds) throws IOException {
        byte[] buf = new byte[cmds.length]
        for (int i = 0; i < cmds.length; i++) buf[i] = (byte) cmds[i]
        connection.write(buf)
    }

    private int modeset() {
        int frsel = rateIndex(hz) >= 4 ? 1 : 0
        return MODESET | (frsel << 1) | (duty8 ? 0 : 1)
    }

    /**
     * Display on (ICSET P0, keeps the waveform bit), then wait two frames so a
     * following display off is never sent within one frame.
     *
     * @throws IOException on bus error
     */
    public void displayOn() throws IOException {
        display = true
        command(icset())
        frameWait(hz)
    }

    /**
     * Display off (ICSET P0 = 0, keeps the waveform bit).
     *
     * @throws IOException on bus error
     */
    public void displayOff() throws IOException {
        display = false
        command(icset())
    }

    /**
     * Set the electrical volume register (EVRSET).
     *
     * @param evr 0–31; 0 drives V0 = VLCD, 31 about 0.49 × VLCD
     * @throws IllegalArgumentException if evr is outside 0–31
     * @throws IOException on bus error
     */
    public void setContrast(int evr) throws IOException {
        if (evr < 0 || evr > 31) throw new IllegalArgumentException("evr must be 0-31")
        command(EVRSET | evr)
    }

    /**
     * Select duty and bias (MODESET P0).
     *
     * @param duty8 true = 1/8 duty and 1/4 bias, false = 1/4 duty and 1/3 bias
     * @throws IOException on bus error
     */
    public void setDuty(boolean duty8) throws IOException {
        this.duty8 = duty8
        command(modeset())
    }

    /**
     * Set the frame frequency (DISCTL P3 P2 + MODESET FRSEL).
     *
     * @param hz 80, 71, 64 or 50 (normal mode) or 233, 197, 160 or 122 (200 Hz mode)
     * @throws IllegalArgumentException on any other value
     * @throws IOException on bus error
     */
    public void setFrameRate(int hz) throws IOException {
        int i = rateIndex(hz)
        if (i < 0) throw new IllegalArgumentException("hz must be one of 80, 71, 64, 50, 233, 197, 160, 122")
        this.hz = hz
        command(DISCTL | ((i % 4) << 2), modeset())
    }

    /**
     * Select the LCD drive waveform (ICSET P2, keeps the display bit).
     *
     * @param line true = line inversion, false = frame inversion (reset)
     * @throws IOException on bus error
     */
    public void setInversion(boolean line) throws IOException {
        frameInversion = !line
        command(icset())
    }

    /**
     * Force all pixels on or off, or return to RAM display (APCTL).
     *
     * @param mode {@link AllPixels#NORMAL}, {@link AllPixels#ON} or {@link AllPixels#OFF}
     * @throws IOException on bus error
     */
    public void allPixels(AllPixels mode) throws IOException {
        command(APCTL | mode.bits)
    }

    /**
     * Software reset (ICSET P1, 0xF2): display off, EVR 0, 80 Hz, frame
     * inversion, 1/8 duty. The DDRAM and the shadow RAM keep their contents
     * call {@link #update()} and {@link #displayOn()} afterwards.
     *
     * @throws IOException on bus error
     */
    public void softwareReset() throws IOException {
        command(ICSET_RESET)
        resetState()
    }

    /**
     * Read REG1 or REG2 in read mode (ADSET 0x8F / 0x90, then a separate read).
     *
     * @param which 1 (FRSEL, duty, reset condition, EVR) or 2 (frame frequency, waveform, display, APON, APOFF)
     * @return the register byte, 0–255
     * @throws IllegalArgumentException if which is not 1 or 2
     * @throws IOException on bus error
     */
    public int readRegister(int which) throws IOException {
        if (which != 1 && which != 2) throw new IllegalArgumentException("which must be 1 or 2")
        command(ADSET_READ | (which == 1 ? 0x0F : 0x10))
        return connection.read(1)[0] & 0xFF
    }

    /**
     * Return one segment from the shadow RAM (no bus access).
     *
     * @param seg segment column, 0–14
     * @param com common line, 0–7
     * @return true if the segment is set
     * @throws IllegalArgumentException if seg or com is out of range
     */
    public boolean getPixel(int seg, int com) {
        checkSegCom(seg, com)
        return (shadow[seg] & (1 << com)) != 0
    }
}
