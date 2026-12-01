package it.uhde.periph.chips.light
import groovy.transform.CompileStatic

import it.uhde.periph.connection.RegisterConnection
import java.io.IOException
/**
 * VEML6075 UVA and UVB light sensor (Vishay) — minimal interface.
 *
 * <p>Measures UVA (peak 365 nm) and UVB (peak 330 nm) as 16-bit counts plus two compensation
 * channels (UVcomp1 visible, UVcomp2 infrared) used to subtract the visible/IR contribution
 * from the UV index. The I²C address is fixed at 0x10; every command code selects a 16-bit
 * register transferred low byte first. There is no interrupt output.
 *
 * <p>UV index (Vishay application note 84339):
 * {@code uvaComp = uva − a·uvcomp1 − b·uvcomp2}, {@code uvbComp = uvb − c·uvcomp1 − d·uvcomp2},
 * {@code uvIndex = (uvaComp·uvaResponse + uvbComp·uvbResponse) / 2}. The default coefficients
 * (a 2.22, b 1.33, c 2.95, d 1.74, uvaResponse 0.001461, uvbResponse 0.002591) apply to the
 * open-air sensor at 100 ms and the normal dynamic setting; the responses are scaled by
 * 100 / integration time. The high-dynamic setting is not compensated.
 *
 * <p>The constructor checks ID &amp; 0x0FFF = 0x0026, writes UV_CONF ← 0x0010 (100 ms, normal
 * dynamic, continuous, powered on) and waits 110 ms for the first measurement.
 */
@CompileStatic
class Veml6075Minimal {

    /** 7-bit I²C address (fixed). */
    public static final int DEFAULT_ADDRESS = 0x10
    /** Value of the ID register under {@link #DEVICE_ID_MASK}. */
    public static final int DEVICE_ID = 0x0026
    /** Mask applied to the ID register before the comparison. */
    public static final int DEVICE_ID_MASK = 0x0FFF
    /** Scale for every wait in percent (default 100; unit tests set 0 to skip the sleeps). */
    public static volatile int waitPercent = 100
    protected static final int REG_UV_CONF = 0x00
    protected static final int REG_UVA_DATA = 0x07
    protected static final int REG_UVB_DATA = 0x09
    protected static final int REG_UVCOMP1_DATA = 0x0A
    protected static final int REG_UVCOMP2_DATA = 0x0B
    protected static final int REG_ID = 0x0C
    protected static final int DEFAULT_UV_CONF = 0x0010
    protected static final double RESPONSE_IT_MS = 100.0
    /**
     * Result of {@link #read()}.
     *
     * @param uva     raw UVA counts (0–65535)
     * @param uvb     raw UVB counts (0–65535)
     * @param uvIndex compensated, dimensionless UV index
     */
    static record Reading(int uva, int uvb, double uvIndex) {}

    /**
     * The four raw data channels in counts.
     *
     * @param uva     UVA_DATA (peak 365 nm)
     * @param uvb     UVB_DATA (peak 330 nm)
     * @param uvcomp1 UVCOMP1_DATA, visible response
     * @param uvcomp2 UVCOMP2_DATA, infrared response
     */
    static record Channels(int uva, int uvb, int uvcomp1, int uvcomp2) {}

    protected final RegisterConnection connection
    protected int itMs = 100
    protected double a = 2.22
    protected double b = 1.33
    protected double c = 2.95
    protected double d = 1.74
    protected double uvaResponse = 0.001461
    protected double uvbResponse = 0.002591
    /**
     * Construct the driver and run the initialization sequence: check ID &amp; 0x0FFF = 0x0026,
     * write UV_CONF ← 0x0010 and wait one integration time (110 ms).
     *
     * @param connection I²C register connection bound to the device (0x10)
     * @throws IOException on bus error or an unexpected ID
     */
    public Veml6075Minimal(RegisterConnection connection) throws IOException {
        this.connection = connection
        if ((readWord(REG_ID) & DEVICE_ID_MASK) != DEVICE_ID) {
            throw new IOException("VEML6075: unexpected device ID")
        }
        writeWord(REG_UV_CONF, DEFAULT_UV_CONF)
        sleepMeasurement(itMs)
    }

    protected static void sleepMeasurement(int itMs) {
        // One integration time plus a 10 % margin for the internal oscillator.
        long scaled = ((long) (itMs + itMs.intdiv(10)) * waitPercent).intdiv(100)
        if (scaled <= 0) return
        try {
            Thread.sleep(scaled)
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt()
        }
    }

    protected int readWord(int cmd) throws IOException {
        byte[] buf = connection.read(cmd, 2)
        return (buf[0] & 0xFF) | ((buf[1] & 0xFF) << 8)
    }

    protected void writeWord(int cmd, int value) throws IOException {
        connection.write(cmd, [(byte) value, (byte) (value >> 8)] as byte[])
    }

    protected Channels readChannels() throws IOException {
        return new Channels(readWord(REG_UVA_DATA), readWord(REG_UVB_DATA),
                readWord(REG_UVCOMP1_DATA), readWord(REG_UVCOMP2_DATA))
    }

    protected double uvIndex(Channels ch) {
        double scale = RESPONSE_IT_MS / itMs
        double uvaComp = ch.uva() - a * ch.uvcomp1() - b * ch.uvcomp2()
        double uvbComp = ch.uvb() - c * ch.uvcomp1() - d * ch.uvcomp2()
        return (uvaComp * uvaResponse * scale + uvbComp * uvbResponse * scale) / 2
    }

    /**
     * Read UVA, UVB and the compensated UV index.
     *
     * @return raw UVA/UVB counts and the dimensionless UV index
     * @throws IOException on bus error
     */
    public Reading read() throws IOException {
        Channels ch = readChannels()
        return new Reading(ch.uva(), ch.uvb(), uvIndex(ch))
    }
}
