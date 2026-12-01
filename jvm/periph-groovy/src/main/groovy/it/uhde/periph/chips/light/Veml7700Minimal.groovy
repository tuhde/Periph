package it.uhde.periph.chips.light
import groovy.transform.CompileStatic

import it.uhde.periph.connection.RegisterConnection
import java.io.IOException
/**
 * VEML7700 high-accuracy ambient light sensor (Vishay) — minimal interface.
 *
 * <p>A 16-bit ALS channel (0 lx to about 140 000 lx, down to 0.0042 lx per count) plus a 16-bit
 * WHITE channel, gain ×1/8 … ×2, integration time 25–800 ms. The I²C address is fixed at 0x10;
 * every command code selects a 16-bit register transferred low byte first. The chip powers up
 * shut down.
 *
 * <p>Conversion (linear): {@code resolution = 0.0042 · (800 / itMs) · (2 / gain)} lx per count,
 * {@code lux = raw · resolution}. The application note's non-linear correction above about
 * 1000 lx is not applied.
 *
 * <p>The constructor checks the ID (low byte 0x81), writes ALS_CONF_0 ← 0x0000 (gain ×1,
 * 100 ms, persistence 1, flags off, powered on) and POWER_SAVING ← 0, then waits two
 * integration times (220 ms).
 */
@CompileStatic
class Veml7700Minimal {

    /** 7-bit I²C address (fixed). */
    public static final int DEFAULT_ADDRESS = 0x10

    /** Low byte of the ID register (device ID). */
    public static final int DEVICE_ID = 0x81

    /** Scale for every wait in percent (default 100; unit tests set 0 to skip the sleeps). */
    public static volatile int waitPercent = 100

    protected static final int REG_ALS_CONF_0 = 0x00
    protected static final int REG_ALS_WH = 0x01
    protected static final int REG_ALS_WL = 0x02
    protected static final int REG_POWER_SAVING = 0x03
    protected static final int REG_ALS = 0x04
    protected static final int REG_WHITE = 0x05
    protected static final int REG_ALS_INT = 0x06
    protected static final int REG_ID = 0x07

    protected final RegisterConnection connection
    protected double gainValue = 1.0d
    protected int itMs = 100
    protected int conf = 0x0000

    /**
     * Construct the driver and run the initialization sequence (see the class description).
     *
     * @param connection I²C register connection bound to the device (0x10)
     * @throws IOException on bus error or an unexpected ID
     */
    public Veml7700Minimal(RegisterConnection connection) throws IOException {
        this.connection = connection
        if ((readWord(REG_ID) & 0xFF) != DEVICE_ID) {
            throw new IOException("VEML7700: unexpected device ID")
        }
        writeWord(REG_ALS_CONF_0, conf)
        writeWord(REG_POWER_SAVING, 0)
        sleepIntegration(itMs, 2)
    }

    /**
     * Resolution for a gain and integration time.
     *
     * @param gain 0.125, 0.25, 1 or 2
     * @param itMs 25, 50, 100, 200, 400 or 800
     * @return lx per ALS count (0.0042 at ×2 / 800 ms)
     */
    public static double resolutionFor(double gain, int itMs) {
        return 0.0042d * (800.0d / itMs) * (2.0d / gain)
    }

    protected static void sleepIntegration(int itMs, int times) {
        // One integration time plus a 10 % margin for the internal oscillator.
        long scaled = ((long) times * (itMs + itMs.intdiv(10)) * waitPercent).intdiv(100)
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

    /**
     * Read the illuminance.
     *
     * @return illuminance in lux (ALS count × resolution, linear; 0.0672 lx per count at the
     *         defaults, full scale about 4400 lx)
     * @throws IOException on bus error
     */
    public double readLux() throws IOException {
        return readWord(REG_ALS) * resolutionFor(gainValue, itMs)
    }
}
