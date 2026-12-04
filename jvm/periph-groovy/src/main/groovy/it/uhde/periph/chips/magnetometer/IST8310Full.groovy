package it.uhde.periph.chips.magnetometer

import groovy.transform.CompileStatic
import it.uhde.periph.connection.OutputPin
import it.uhde.periph.connection.RegisterConnection

import java.io.IOException

/**
 * IST8310 full driver — raw data, status flags, averaging, software and hardware reset,
 * hard-iron offset and heading. Extends {@link IST8310Minimal}.
 */
@CompileStatic
class IST8310Full extends IST8310Minimal {

    private final OutputPin rstPin
    private final double[] offset = [0d, 0d, 0d] as double[]

    /**
     * Creates the driver; no bus access. A given RSTN pin is driven high.
     *
     * @param connection register connection bound to 0x0C–0x0F
     * @param rstPin optional OutputPin on RSTN (active low), used by {@link #resetPin()}; may be {@code null}
     */
    IST8310Full(RegisterConnection connection, OutputPin rstPin = null) {
        super(connection)
        this.rstPin = rstPin
        if (rstPin != null) rstPin.set(true)
    }

    /**
     * Measures the field with the software offset subtracted.
     *
     * @return {x, y, z} in µT
     * @throws IOException on a bus error or a timeout
     */
    @Override
    synchronized double[] readField() throws IOException {
        double[] f = super.readField()
        return [f[0] - offset[0], f[1] - offset[1], f[2] - offset[2]] as double[]
    }

    /**
     * Measures and returns the raw signed counts (3.3 LSB/µT).
     *
     * @return {x, y, z} counts
     * @throws IOException on a bus error or a timeout
     */
    synchronized int[] readRaw() throws IOException {
        return measureRaw()
    }

    /**
     * Compass heading from a fresh measurement (sensor plane level).
     *
     * @param declinationDeg magnetic declination added to the heading, degrees
     * @return heading in degrees, 0–360
     * @throws IOException on a bus error or a timeout
     */
    double heading(double declinationDeg = 0.0d) throws IOException {
        double[] f = readField()
        return (Math.toDegrees(Math.atan2(f[1], f[0])) + declinationDeg + 360.0d) % 360.0d
    }

    /**
     * Reports whether a measurement is ready (STAT1 bit 0).
     *
     * @return DRDY
     * @throws IOException on a bus error
     */
    synchronized boolean dataReady() throws IOException {
        return (readByte(REG_STAT1) & STAT1_DRDY) != 0
    }

    /**
     * Reports whether data was overwritten before being read (STAT1 bit 1).
     *
     * @return DOR
     * @throws IOException on a bus error
     */
    synchronized boolean dataOverrun() throws IOException {
        return (readByte(REG_STAT1) & STAT1_DOR) != 0
    }

    private static int avgCode(int samples) {
        switch (samples) {
            case 1: return 0
            case 2: return 1
            case 4: return 2
            case 8: return 3
            case 16: return 4
            default: return -1
        }
    }

    /**
     * Sets the samples averaged per measurement (AVGCNTL).
     *
     * @param xzSamples samples on X and Z: 1, 2, 4, 8 or 16
     * @param ySamples samples on Y: 1, 2, 4, 8 or 16
     * @throws IllegalArgumentException on any other count
     * @throws IOException on a bus error
     */
    synchronized void setAveraging(int xzSamples, int ySamples) throws IOException {
        int xz = avgCode(xzSamples)
        int y = avgCode(ySamples)
        if (xz < 0 || y < 0) throw new IllegalArgumentException("averaging must be 1, 2, 4, 8 or 16 samples")
        writeByte(REG_AVGCNTL, (y << 3) | xz)
    }

    /**
     * Software reset (CNTL2 SRST), waits 50 ms and re-applies the Minimal defaults.
     *
     * @throws IOException on a bus error
     */
    synchronized void softReset() throws IOException {
        writeByte(REG_CNTL2, CNTL2_SRST)
        delayMs(RESET_MS)
        applyDefaults()
    }

    /**
     * Pulses RSTN low, waits 50 ms and re-applies the Minimal defaults.
     *
     * @throws IllegalStateException if no RSTN pin was given
     * @throws IOException on a bus error
     */
    synchronized void resetPin() throws IOException {
        if (rstPin == null) throw new IllegalStateException("resetPin() requires an RSTN pin")
        rstPin.set(false)
        delayMs(1)
        rstPin.set(true)
        delayMs(RESET_MS)
        applyDefaults()
    }

    /**
     * Reads the device ID.
     *
     * @return WAI (0x10)
     * @throws IOException on a bus error
     */
    synchronized int whoAmI() throws IOException {
        return readByte(REG_WAI)
    }

    /**
     * Sets the software hard-iron offset subtracted by {@link #readField()}.
     *
     * @param x X offset in µT
     * @param y Y offset in µT
     * @param z Z offset in µT
     */
    synchronized void setOffset(double x, double y, double z) {
        offset[0] = x
        offset[1] = y
        offset[2] = z
    }

    /**
     * The software hard-iron offset.
     *
     * @return {x, y, z} in µT
     */
    synchronized double[] getOffset() {
        return offset.clone()
    }

    /**
     * Min/max hard-iron calibration; rotate the board while it runs. The midpoint per axis is
     * stored as the offset.
     *
     * @param seconds duration of the calibration
     * @return the stored {x, y, z} offset in µT
     * @throws IOException on a bus error
     */
    synchronized double[] calibrate(double seconds = 10.0d) throws IOException {
        offset[0] = 0d
        offset[1] = 0d
        offset[2] = 0d
        double[] lo = null
        double[] hi = null
        long end = elapsedMs + (long) (seconds * 1000)
        while (true) {
            try {
                double[] f = toUt(measureRaw())
                if (lo == null) {
                    lo = f.clone()
                    hi = f.clone()
                } else {
                    for (int i = 0; i < 3; i++) {
                        lo[i] = Math.min(lo[i], f[i])
                        hi[i] = Math.max(hi[i], f[i])
                    }
                }
            } catch (IST8310Exception ignored) {
                // skip timed-out samples
            }
            if (elapsedMs >= end) break
            delayMs(10)
        }
        if (lo != null) {
            for (int i = 0; i < 3; i++) offset[i] = (lo[i] + hi[i]) / 2
        }
        return offset.clone()
    }
}
