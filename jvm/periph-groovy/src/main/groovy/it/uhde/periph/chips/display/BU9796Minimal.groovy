package it.uhde.periph.chips.display

import groovy.transform.CompileStatic

import it.uhde.periph.connection.Connection

import java.io.IOException
import java.util.Arrays

/**
 * BU9796 (BU97960MUV) — low duty LCD segment driver, ROHM (minimal driver).
 *
 * <p>1/8 duty (SEG0–SEG14 × COM0–COM7, up to 120 segments, 1/4 bias) or 1/4
 * duty (up to 76 segments, 1/3 bias) with a 15-byte display RAM, a 32-step
 * electrical volume register (EVR) for the contrast and a selectable frame
 * frequency. Fixed I²C address 0x3E.
 *
 * <p>Every command byte carries a C bit (bit 7): 1 = another command
 * follows, 0 = display data follows. The driver keeps a 15-byte shadow of the
 * display RAM (one byte per DDRAM address, bit n = COMn in 1/8 duty).
 *
 * <p>The constructor runs the datasheet start sequence: software reset,
 * 80 Hz, EVR 0, 1/8 duty and 1/4 bias, all 15 RAM bytes cleared, then display
 * on (frame inversion) and a two-frame wait.
 */
@CompileStatic
class BU9796Minimal {

    /** Fixed 7-bit I²C address. */
    public static final int DEFAULT_ADDRESS = 0x3E
    /** Segment columns (display RAM bytes). */
    public static final int SEGMENTS = 15
    /** Common lines in 1/8 duty. */
    public static final int COMMONS = 8

    /** Scale for every wait in percent (default 100; unit tests set 0 to skip the sleeps). */
    public static volatile int waitPercent = 100

    protected static final int ICSET = 0xF0
    protected static final int ICSET_RESET = 0xF2
    protected static final int ICSET_FRAME_INV = 0x04
    protected static final int ICSET_DISPLAY_ON = 0x01
    protected static final int DISCTL = 0xE2
    protected static final int EVRSET = 0xC0
    protected static final int MODESET = 0xFC
    protected static final int APCTL = 0xF8
    protected static final int ADSET_READ = 0x80

    protected final Connection connection
    protected final byte[] shadow = new byte[SEGMENTS]
    protected boolean display = true
    protected boolean frameInversion = true
    protected boolean duty8 = true
    protected int hz = 80

    /**
     * Construct the driver and run the start sequence.
     *
     * @param connection I²C connection bound to address 0x3E
     * @throws IOException on bus error
     */
    public BU9796Minimal(Connection connection) throws IOException {
        this.connection = connection
        byte[] seq = new byte[5 + SEGMENTS]
        seq[0] = (byte) ICSET_RESET
        seq[1] = (byte) DISCTL
        seq[2] = (byte) EVRSET
        seq[3] = (byte) MODESET
        seq[4] = 0x00
        connection.write(seq)
        connection.write([(byte) icset()] as byte[])
        frameWait(hz)
    }

    /** Two nominal frames: covers one frame at the slowest oscillator spread. */
    protected static void frameWait(int hz) {
        long scaled = ((long) (2000 + hz - 1).intdiv(hz) * waitPercent).intdiv(100)
        if (scaled <= 0) return
        try {
            Thread.sleep(scaled)
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt()
        }
    }

    protected int icset() {
        return ICSET | (frameInversion ? ICSET_FRAME_INV : 0) | (display ? ICSET_DISPLAY_ON : 0)
    }

    protected void resetState() {
        display = false
        frameInversion = true
        duty8 = true
        hz = 80
    }

    protected void writeData(int address, int len) throws IOException {
        byte[] buf = new byte[1 + len]
        buf[0] = (byte) address // ADSET with C = 0: display data follows
        System.arraycopy(shadow, address, buf, 1, len)
        connection.write(buf)
    }

    protected static void checkSegCom(int seg, int com) {
        if (seg < 0 || seg >= SEGMENTS) throw new IllegalArgumentException("seg must be 0-14")
        if (com < 0 || com >= COMMONS) throw new IllegalArgumentException("com must be 0-7")
    }

    /**
     * Zero all 15 RAM bytes (all segments off) and the shadow RAM.
     *
     * @throws IOException on bus error
     */
    public void clear() throws IOException {
        Arrays.fill(shadow, (byte) 0)
        writeData(0, SEGMENTS)
    }

    /**
     * Write display data starting at a DDRAM address (ADSET + data); the bytes
     * are also copied into the shadow RAM.
     *
     * @param address DDRAM address, 0–14
     * @param data bytes (1/8 duty: one per segment column, bit n = COMn); address + length ≤ 15
     * @throws IllegalArgumentException if the range exceeds the RAM
     * @throws IOException on bus error
     */
    public void writeRaw(int address, byte[] data) throws IOException {
        if (address < 0 || address >= SEGMENTS || address + data.length > SEGMENTS) {
            throw new IllegalArgumentException("address + data.length must be within 0-15")
        }
        System.arraycopy(data, 0, shadow, address, data.length)
        writeData(address, data.length)
    }

    /**
     * Set or clear one segment in the shadow RAM and write its column.
     *
     * @param seg segment column, 0–14
     * @param com common line, 0–7
     * @param on true lights the segment, false clears it
     * @throws IllegalArgumentException if seg or com is out of range
     * @throws IOException on bus error
     */
    public void setSegment(int seg, int com, boolean on) throws IOException {
        checkSegCom(seg, com)
        int bit = 1 << com
        shadow[seg] = (byte) (on ? (shadow[seg] | bit) : (shadow[seg] & ~bit))
        writeData(seg, 1)
    }

    /**
     * Light one segment (same as {@code setSegment(seg, com, true)}).
     *
     * @param seg segment column, 0–14
     * @param com common line, 0–7
     * @throws IOException on bus error
     */
    public void setSegment(int seg, int com) throws IOException {
        setSegment(seg, com, true)
    }

    /**
     * Write the whole 15-byte shadow RAM in one transaction.
     *
     * @throws IOException on bus error
     */
    public void update() throws IOException {
        writeData(0, SEGMENTS)
    }
}
