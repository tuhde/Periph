package it.uhde.periph.chips.adc_dac;

import it.uhde.periph.connection.InputPin;
import it.uhde.periph.connection.RegisterConnection;

import java.io.IOException;
import java.util.function.IntConsumer;

/**
 * ADS1014 full interface — extends {@link ADS1014Minimal} with PGA gain, data rate, continuous
 * conversion, the programmable comparator and the Level-2 {@code ALERT/RDY} interrupt API.
 *
 * <p>{@link #onInterrupt(IntConsumer)} uses {@code connection.intPin()} if wired (edge direction
 * follows the configured {@code COMP_POL}), otherwise a 5&nbsp;ms polling thread that reports each
 * change of {@link #pollInterrupt()}.
 */
public class ADS1014Full extends ADS1014Minimal {
    /** PGA full-scale ±6.144&nbsp;V. */
    public static final int PGA_6_144 = 0;
    /** PGA full-scale ±4.096&nbsp;V. */
    public static final int PGA_4_096 = 1;
    /** PGA full-scale ±2.048&nbsp;V (default). */
    public static final int PGA_2_048 = 2;
    /** PGA full-scale ±1.024&nbsp;V. */
    public static final int PGA_1_024 = 3;
    /** PGA full-scale ±0.512&nbsp;V. */
    public static final int PGA_0_512 = 4;
    /** PGA full-scale ±0.256&nbsp;V. */
    public static final int PGA_0_256 = 5;
    /** Data rate 128&nbsp;SPS. */
    public static final int DR_128  = 0;
    /** Data rate 250&nbsp;SPS. */
    public static final int DR_250  = 1;
    /** Data rate 490&nbsp;SPS. */
    public static final int DR_490  = 2;
    /** Data rate 920&nbsp;SPS. */
    public static final int DR_920  = 3;
    /** Data rate 1600&nbsp;SPS (default). */
    public static final int DR_1600 = 4;
    /** Data rate 2400&nbsp;SPS. */
    public static final int DR_2400 = 5;
    /** Data rate 3300&nbsp;SPS. */
    public static final int DR_3300 = 6;
    /** Traditional comparator. */
    public static final int COMP_TRADITIONAL = 0;
    /** Window comparator. */
    public static final int COMP_WINDOW      = 1;
    /** {@code ALERT/RDY} active low (default). */
    public static final int ACTIVE_LOW       = 0;
    /** {@code ALERT/RDY} active high. */
    public static final int ACTIVE_HIGH      = 1;
    /** Assert after 1 out-of-range conversion. */
    public static final int QUEUE_1          = 0;
    /** Assert after 2 consecutive out-of-range conversions. */
    public static final int QUEUE_2          = 1;
    /** Assert after 4 consecutive out-of-range conversions. */
    public static final int QUEUE_4          = 2;

    /**
     * Construct the driver. Performs no I²C traffic.
     *
     * @param connection configured I²C connection pointing at the device (0x48–0x4B)
     */
    public ADS1014Full(RegisterConnection connection) {
        super(connection);
    }

    /**
     * Run a single-shot conversion and return volts at the current gain.
     *
     * @return voltage AIN0 − AIN1 in V
     * @throws IOException on bus error
     */
    @Override
    public double readVoltage() throws IOException {
        return readRaw() * doLsb();
    }

    /**
     * Start continuous conversion ({@code MODE} = 0) at the current data rate.
     *
     * @throws IOException on bus error
     */
    public void startContinuous() throws IOException {
        doStartContinuous(0);
    }

    /**
     * Select the full-scale range used by all following reads. Thresholds must be rewritten after
     * a gain change.
     *
     * @param pga {@link #PGA_6_144} … {@link #PGA_0_256}
     * @throws IllegalArgumentException if {@code pga} is outside 0–5 (6 and 7 alias ±0.256&nbsp;V)
     * @throws IOException on bus error
     */
    public void setGain(int code) throws IOException {
        doSetGain(code);
    }

    /**
     * Read the configured PGA code.
     *
     * @return PGA code 0–5
     */
    public int getGain() {
        return pga;
    }

    /**
     * Full-scale range of the current gain.
     *
     * @return ±FSR in volts (6.144, 4.096, 2.048, 1.024, 0.512 or 0.256)
     */
    public double fullScale() {
        return doFullScale();
    }

    /**
     * Size of one conversion code.
     *
     * @return {@code fullScale() / 2048} in volts
     */
    public double lsb() {
        return doLsb();
    }

    /**
     * Select the conversion data rate.
     *
     * @param dr {@link #DR_128} … {@link #DR_3300}
     * @throws IllegalArgumentException if {@code dr} is outside 0–6 (7 aliases 3300&nbsp;SPS)
     * @throws IOException on bus error
     */
    public void setDataRate(int rate) throws IOException {
        doSetDataRate(rate);
    }

    /**
     * Read the configured data-rate code.
     *
     * @return {@code DR} code 0–6
     */
    public int getDataRate() {
        return dr;
    }

    /**
     * Current data rate.
     *
     * @return 128, 250, 490, 920, 1600, 2400 or 3300 samples per second
     */
    public int dataRateSps() {
        return rates[dr];
    }

    /**
     * Read the most recent completed result without touching Config (valid at least 1/DR after
     * {@link #startContinuous()}).
     *
     * @return 12-bit two's-complement code, −2048…2047
     * @throws IOException on bus error
     */
    public int readContinuousRaw() throws IOException {
        return doReadContinuousRaw();
    }

    /**
     * Read the most recent completed result in volts.
     *
     * @return {@code readContinuousRaw() × lsb()}
     * @throws IOException on bus error
     */
    public double readContinuous() throws IOException {
        return doReadContinuousRaw() * doLsb();
    }

    /**
     * Stop continuous conversion ({@code MODE} = 1, single-shot / power-down).
     *
     * @throws IOException on bus error
     */
    public void stopContinuous() throws IOException {
        doStopContinuous();
    }

    /**
     * Report whether a single-shot conversion is running ({@code OS} = 0; only meaningful in
     * single-shot mode).
     *
     * @return {@code true} while converting
     * @throws IOException on bus error
     */
    public boolean isConverting() throws IOException {
        return doIsConverting();
    }

    /**
     * Read the raw CONFIG register.
     *
     * @return 16-bit CONFIG value
     * @throws IOException on bus error
     */
    public int readConfig() throws IOException {
        return readReg(REG_CONFIG);
    }

    /**
     * Write the reset values back ({@code CONFIG} 0x8583, {@code LO_THRESH} 0x8000,
     * {@code HI_THRESH} 0x7FFF) and clear the cached settings. Not an I²C general-call reset.
     *
     * @throws IOException on bus error
     */
    public void reset() throws IOException {
        doReset(true);
    }

    /**
     * Configure the comparator and route it to {@code ALERT/RDY}: traditional, active low,
     * non-latching, one-sample queue.
     *
     * @throws IOException on bus error
     */
    public void configureComparator() throws IOException {
        doConfigureComparator(COMP_TRADITIONAL, ACTIVE_LOW, false, QUEUE_1);
    }

    /**
     * Configure the comparator and enable it as the {@code ALERT/RDY} source.
     *
     * @param mode     {@link #COMP_TRADITIONAL} or {@link #COMP_WINDOW}
     * @param polarity {@link #ACTIVE_LOW} or {@link #ACTIVE_HIGH}
     * @param latch    hold the alert until {@code CONVERSION} is read
     * @param queue    {@link #QUEUE_1}, {@link #QUEUE_2} or {@link #QUEUE_4} consecutive
     *                 out-of-range conversions
     * @throws IllegalArgumentException if an argument is out of range
     * @throws IOException on bus error
     */
    public void configureComparator(int mode, int polarity, boolean latch, int queue) throws IOException {
        doConfigureComparator(mode, polarity, latch, queue);
    }

    /**
     * Disable the comparator ({@code COMP_QUE} = 11); {@code ALERT/RDY} goes high-impedance.
     *
     * @throws IOException on bus error
     */
    public void disableComparator() throws IOException {
        doDisableComparator();
    }

    /**
     * Write the comparator low threshold ({@code LO_THRESH} = {@code raw << 4}).
     *
     * @param raw 12-bit two's-complement code, −2048…2047 (not range-checked; the register
     *            keeps the low 12 bits)
     * @throws IOException on bus error
     */
    public void setLowThresholdRaw(int raw) throws IOException {
        doSetLowThresholdRaw(raw);
    }

    /**
     * Write the comparator high threshold ({@code HI_THRESH} = {@code raw << 4}).
     *
     * @param raw 12-bit two's-complement code, −2048…2047 (not range-checked; the register
     *            keeps the low 12 bits)
     * @throws IOException on bus error
     */
    public void setHighThresholdRaw(int raw) throws IOException {
        doSetHighThresholdRaw(raw);
    }

    /**
     * Write both comparator thresholds from volts (converted with {@link #lsb()}, clamped to the
     * code range).
     *
     * @param low  low threshold in volts
     * @param high high threshold in volts
     * @throws IllegalArgumentException if {@code high <= low}
     * @throws IOException on bus error
     */
    public void setThresholds(double low, double high) throws IOException {
        doSetThresholds(low, high);
    }

    /**
     * Read both thresholds back.
     *
     * @return {@code {low, high}} as sign-extended 12-bit codes
     * @throws IOException on bus error
     */
    public int[] getThresholdsRaw() throws IOException {
        return doGetThresholdsRaw();
    }

    /**
     * Release a latched comparator output by reading {@code CONVERSION}.
     *
     * @throws IOException on bus error
     */
    public void clearAlert() throws IOException {
        doClearAlert();
    }

    /**
     * Route one source to {@code ALERT/RDY}; the other is disabled.
     *
     * <p>{@link #SOURCE_CONVERSION_READY} writes {@code HI_THRESH} = 0x8000 and {@code LO_THRESH}
     * = 0x0000 and sets {@code COMP_QUE} = 00. {@link #SOURCE_COMPARATOR} restores the thresholds
     * last set through the driver and the configured queue.
     *
     * @param source {@link #SOURCE_CONVERSION_READY} or {@link #SOURCE_COMPARATOR}
     * @throws IllegalArgumentException for an unknown source, or for {@link #SOURCE_COMPARATOR}
     *                                  when the thresholds set through the driver have
     *                                  {@code high <= low}
     * @throws IOException on bus error
     */
    public void enableInterrupt(int src) throws IOException {
        doEnableInterrupt(src);
    }

    /**
     * Release {@code ALERT/RDY} ({@code COMP_QUE} = 11). The two sources share the pin, so it is
     * released whichever source is named.
     *
     * @param source {@link #SOURCE_CONVERSION_READY} or {@link #SOURCE_COMPARATOR}
     * @throws IOException on bus error
     */
    public void disableInterrupt(int src) throws IOException {
        doDisableComparator();
    }

    /**
     * Report whether the enabled source is asserted.
     *
     * <p>The chip has no interrupt-status register. With an {@link InputPin} on the connection,
     * the {@code ALERT/RDY} level is sampled against {@code COMP_POL} (and a latched comparator
     * alert is cleared by reading {@code CONVERSION}). Without a pin,
     * {@link #SOURCE_CONVERSION_READY} falls back to {@code CONFIG.OS} (single-shot only) and
     * {@link #SOURCE_COMPARATOR} returns 0.
     *
     * @return the enabled {@code SOURCE_*} constant if asserted, else 0
     * @throws IOException on bus error
     */
    public int pollInterrupt() throws IOException {
        return doPollInterrupt();
    }

    /**
     * Subscribe to {@code ALERT/RDY} events using {@code connection.intPin()} if wired, otherwise
     * a 5&nbsp;ms polling thread that reports each change of {@link #pollInterrupt()}. Call
     * {@link #enableInterrupt(int)} first.
     *
     * @param callback called with the {@link #pollInterrupt()} value
     * @throws IOException on bus error
     */
    public void onInterrupt(IntConsumer callback) throws IOException {
        doOnInterrupt(callback, connection.intPin());
    }

    /**
     * Subscribe to {@code ALERT/RDY} events, overriding which {@link InputPin} delivers edges.
     * With a pin, the callback runs on every asserting edge — falling for {@link #ACTIVE_LOW},
     * rising for {@link #ACTIVE_HIGH}.
     *
     * @param callback called with the {@link #pollInterrupt()} value
     * @param intPin   {@code ALERT/RDY} pin to arm, or {@code null} to force the polling fallback
     * @throws IOException on bus error
     */
    public void onInterrupt(IntConsumer callback, InputPin intPin) throws IOException {
        doOnInterrupt(callback, intPin);
    }

    /** Unsubscribe and stop delivery. */
    public void offInterrupt() {
        doOffInterrupt();
    }
}
