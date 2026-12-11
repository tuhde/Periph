package it.uhde.periph.chips.adc_dac

import groovy.transform.CompileStatic

import it.uhde.periph.connection.RegisterConnection

import java.io.IOException

/**
 * ADS1013 full interface — extends {@link ADS1013Minimal} with data-rate selection and
 * continuous conversion.
 */
@CompileStatic
class ADS1013Full extends ADS1013Minimal {
    /** Data rate 128&nbsp;SPS. */
    public static final int DR_128  = 0
    /** Data rate 250&nbsp;SPS. */
    public static final int DR_250  = 1
    /** Data rate 490&nbsp;SPS. */
    public static final int DR_490  = 2
    /** Data rate 920&nbsp;SPS. */
    public static final int DR_920  = 3
    /** Data rate 1600&nbsp;SPS (default). */
    public static final int DR_1600 = 4
    /** Data rate 2400&nbsp;SPS. */
    public static final int DR_2400 = 5
    /** Data rate 3300&nbsp;SPS. */
    public static final int DR_3300 = 6

    /**
     * Construct the driver; makes no bus traffic.
     *
     * @param connection I²C register connection pointing at the device
     */
    public ADS1013Full(RegisterConnection connection) {
        super(connection)
    }

    /**
     * Run a single-shot conversion and return volts at the fixed ±2.048 V range.
     *
     * @return voltage AIN0 − AIN1 in V
     * @throws IOException on bus error
     */
    @Override
    public double readVoltage() throws IOException {
        return readRaw() * doLsb()
    }

    /**
     * Start continuous conversion at the current data rate ({@code MODE} ← 0).
     *
     * @throws IOException on bus error
     */
    public void startContinuous() throws IOException {
        doStartContinuous(0)
    }

    /** @return ±FSR of the current gain in volts */
    public double fullScale() {
        return doFullScale()
    }

    /** @return size of one code in volts ({@code fullScale() / 32768}) */
    public double lsb() {
        return doLsb()
    }

    /**
     * Set the data rate used by all following conversions.
     *
     * @param rate {@code DR_8}…{@code DR_860} (0–7)
     * @throws IOException on bus error
     */
    public void setDataRate(int rate) throws IOException {
        doSetDataRate(rate)
    }

    /** @return the configured {@code DR} code (0–7) */
    public int getDataRate() {
        return dr
    }

    /** @return the configured data rate in samples per second */
    public int dataRateSps() {
        return rates[dr]
    }

    /**
     * Read the most recent completed result without touching Config.
     *
     * @return signed 16-bit code
     * @throws IOException on bus error
     */
    public int readContinuousRaw() throws IOException {
        return doReadContinuousRaw()
    }

    /**
     * Read the most recent continuous result in volts.
     *
     * @return voltage in V
     * @throws IOException on bus error
     */
    public double readContinuous() throws IOException {
        return doReadContinuousRaw() * doLsb()
    }

    /**
     * Return to single-shot / power-down mode ({@code MODE} ← 1).
     *
     * @throws IOException on bus error
     */
    public void stopContinuous() throws IOException {
        doStopContinuous()
    }

    /**
     * @return {@code true} while {@code CONFIG.OS} reads 0 (single-shot mode only)
     * @throws IOException on bus error
     */
    public boolean isConverting() throws IOException {
        return doIsConverting()
    }

    /**
     * @return the raw 16-bit {@code CONFIG} register
     * @throws IOException on bus error
     */
    public int readConfig() throws IOException {
        return readReg(REG_CONFIG)
    }

    /**
     * Write the reset values back to CONFIG and clear the cached
     * settings. Not an I²C general-call reset.
     *
     * @throws IOException on bus error
     */
    public void reset() throws IOException {
        doReset(false)
    }
}
