package it.uhde.periph.chips.temperature

import groovy.transform.CompileStatic


import it.uhde.periph.connection.EdgeHandler;
import it.uhde.periph.connection.EdgeTrigger;
import it.uhde.periph.connection.InputPin;
import it.uhde.periph.connection.Register;
import it.uhde.periph.connection.RegisterConnection;

import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.IntConsumer;

/**
 * TMP007 full interface — extends {@link TMP007Minimal} with the conversion rate, transient
 * correction, power-down and reset, raw counts, thermopile voltage, status flags, the four
 * temperature limits, the alert mode, the (volatile) calibration coefficients and the ALERT
 * interrupt API.
 *
 * <p>Every configuration change is a read-modify-write on the chip's {@code CONFIG} or
 * {@code STATUS_MASK} register. The nonvolatile memory store command is deliberately not supported.
 *
 * <p>{@link #onInterrupt(IntConsumer)} uses {@code connection.intPin()} on the falling edge
 * ({@code ALERT} is active low) if wired, otherwise a polling thread (one conversion time per
 * poll) that reports an enabled flag.
 */
@CompileStatic
class TMP007Full extends TMP007Minimal {

    /** Interrupt source: conversion ready ({@code CRTF}). */
    public static final int SOURCE_CONVERSION_READY = 0x4000;
    /** Interrupt source: object temperature above the high limit ({@code OHF}). */
    public static final int SOURCE_OBJECT_HIGH = 0x2000;
    /** Interrupt source: object temperature below the low limit ({@code OLF}, interrupt mode only). */
    public static final int SOURCE_OBJECT_LOW = 0x1000;
    /** Interrupt source: die temperature above the high limit ({@code LHF}). */
    public static final int SOURCE_DIE_HIGH = 0x0800;
    /** Interrupt source: die temperature below the low limit ({@code LLF}, interrupt mode only). */
    public static final int SOURCE_DIE_LOW = 0x0400;
    /** Interrupt source: data invalid ({@code nDVF}). */
    public static final int SOURCE_DATA_INVALID = 0x0200;
    /** Interrupt source: memory corrupt ({@code MCRPT}). */
    public static final int SOURCE_MEMORY_CORRUPT = 0x0100;

    private static final double VOLTAGE_LSB_V = 156.25e-9;
    private static final double LIMIT_LSB_C = 0.5;
    private static final int CONFIG_RST = 0x8000;
    private static final int CONFIG_MOD = 0x1000;
    private static final int CONFIG_CR_MASK = 0x0E00;
    private static final int CONFIG_CR_SHIFT = 9;
    private static final int CONFIG_TC = 0x0040;
    private static final int CONFIG_COMP = 0x0020;
    private static final int STATUS_ALRTEN = 0x8000;
    private static final int SOURCE_MASK = 0x7F00;
    private static final double[] CONVERSION_TIMES = [0.26, 0.51, 1.01, 2.01, 4.01, 1.0, 4.0, 4.0] as double[];

    private static final String[] COEFF_NAMES = ["S0", "A1", "A2", "B0", "B1", "B2", "C2", "TC0", "TC1"] as String[]
    private static final int[] COEFF_REGS = [0x0A, 0x0B, 0x0C, 0x0D, 0x0E, 0x0F, 0x10, 0x11, 0x12] as int[]
    private static final double[] COEFF_LSB = [4.5475e-18, 3.815e-06, 5.96e-08, 1.5625e-07, 6.1035e-10,
            9.5367e-12, 4.768e-02, 5e-06, 3.125e-02] as double[]
    private static final boolean[] COEFF_SIGNED = [false, true, true, true, true, true, true, true, true] as boolean[]
    private static final int[] COEFF_SHIFT = [0, 0, 0, 0, 0, 0, 4, 0, 0] as int[]
    private static final int[] COEFF_BITS = [16, 16, 16, 16, 16, 16, 12, 16, 16] as int[]

    private final EdgeHandler edgeHandler = { -> handleEdge() } as EdgeHandler
    private volatile IntConsumer callback;
    private InputPin intPin;
    private volatile boolean polling;
    private Thread pollThread;

    /**
     * Construct the driver and check the device ID.
     *
     * @param connection configured I²C connection pointing at the device (0x40–0x47)
     * @throws IOException on bus error or if the device ID is not 0x0078
     */
    public TMP007Full(RegisterConnection connection) throws IOException {
        super(connection);
    }

    private void updateConfig(int clear, int set) throws IOException {
        // Any CONFIG write restarts the conversion.
        writeWord(REG_CONFIG, (readWord(REG_CONFIG) & ~(clear | CONFIG_RST) & 0xFFFF) | set);
        ready = false;
    }

    /**
     * Set the conversion rate / averaging ({@code CR}) and restart the conversion.
     *
     * @param rate 0..7: 0 = 1 avg 0.26&nbsp;s, 1 = 2 avg 0.51&nbsp;s, 2 = 4 avg 1.01&nbsp;s (default),
     *             3 = 8 avg 2.01&nbsp;s, 4 = 16 avg 4.01&nbsp;s, 5 = 1 avg per 1&nbsp;s, 6 = 2 avg per
     *             4&nbsp;s, 7 = 4 avg per 4&nbsp;s
     * @throws IOException              on bus error
     * @throws IllegalArgumentException if rate is not 0–7
     */
    public void setConversionRate(int rate) throws IOException {
        if (rate < 0 || rate > 7) throw new IllegalArgumentException("rate must be 0..7");
        updateConfig(CONFIG_CR_MASK, rate << CONFIG_CR_SHIFT);
    }

    /**
     * Seconds per result for the configured conversion rate (reads {@code CONFIG}).
     *
     * @return 0.26 / 0.51 / 1.01 / 2.01 / 4.01 / 1.0 / 4.0 / 4.0 s
     * @throws IOException on bus error
     */
    public double conversionTime() throws IOException {
        return CONVERSION_TIMES[(readWord(REG_CONFIG) & CONFIG_CR_MASK) >> CONFIG_CR_SHIFT];
    }

    /**
     * Enable or disable the transient correction and output filter ({@code TC}).
     *
     * @param enable true to enable (default), false to disable
     * @throws IOException on bus error
     */
    public void setTransientCorrection(boolean enable) throws IOException {
        updateConfig(CONFIG_TC, enable ? CONFIG_TC : 0);
    }

    /**
     * Enter power-down ({@code MOD} = 0); the registers keep their values.
     *
     * @throws IOException on bus error
     */
    public void powerDown() throws IOException {
        updateConfig(CONFIG_MOD, 0);
    }

    /**
     * Resume conversions ({@code MOD} = 1); the first result follows after one conversion time.
     *
     * @throws IOException on bus error
     */
    public void powerUp() throws IOException {
        updateConfig(0, CONFIG_MOD);
    }

    /**
     * Software reset ({@code RST}): restores the power-on registers, waits 50&nbsp;ms and re-checks the device ID.
     *
     * @throws IOException on bus error or a wrong device ID
     */
    public void reset() throws IOException {
        writeWord(REG_CONFIG, CONFIG_RST);
        sleepMs(50);
        ready = false;
        if (readWord(REG_DEVICE_ID) != DEVICE_ID) throw new IOException("TMP007: unexpected device ID");
    }

    /**
     * Read the thermopile voltage.
     *
     * @return sensor voltage in V (156.25&nbsp;nV/LSB, ±5.12&nbsp;mV)
     * @throws IOException on bus error
     */
    public double sensorVoltage() throws IOException {
        return Register.toSigned(readWord(REG_SENSOR_VOLTAGE), 16) * VOLTAGE_LSB_V;
    }

    /**
     * Read the raw object temperature count.
     *
     * @return signed 14-bit count (0.03125&nbsp;°C/LSB)
     * @throws IOException on bus error
     */
    public int objectTemperatureRaw() throws IOException {
        return Register.toSigned(readWord(REG_TOBJ), 16) >> 2;
    }

    /**
     * Read the raw die temperature count.
     *
     * @return signed 14-bit count (0.03125&nbsp;°C/LSB)
     * @throws IOException on bus error
     */
    public int dieTemperatureRaw() throws IOException {
        return Register.toSigned(readWord(REG_TDIE), 16) >> 2;
    }

    /**
     * Report a finished conversion ({@code CRTF}); reading {@code STATUS} clears it.
     *
     * @return true if a new result is available
     * @throws IOException on bus error
     */
    public boolean dataReady() throws IOException {
        return (readWord(REG_STATUS) & STATUS_CRTF) != 0;
    }

    /**
     * Report whether the object temperature is valid ({@code TOBJ} bit 0, {@code nDV} = 0).
     *
     * @return true if valid
     * @throws IOException on bus error
     */
    public boolean dataValid() throws IOException {
        return (readWord(REG_TOBJ) & 0x0001) == 0;
    }

    /**
     * Read the {@code STATUS} register (clears latched interrupt-mode flags).
     *
     * @return register value ({@code ALRTF}, {@code CRTF}, {@code OHF}, {@code OLF}, {@code LHF},
     *         {@code LLF}, {@code nDVF}, {@code MCRPT}, {@code DOF} in bits 15..7)
     * @throws IOException on bus error
     */
    public int readStatus() throws IOException {
        return readWord(REG_STATUS);
    }

    private static int encodeLimit(double celsius) {
        double c = Math.max(-256.0, Math.min(255.5, celsius));
        long counts = c >= 0 ? (long) Math.floor(c / LIMIT_LSB_C + 0.5) : -(long) Math.floor(-c / LIMIT_LSB_C + 0.5);
        return (int) ((counts & 0x3FF) << 6);
    }

    private double getLimit(int reg) throws IOException {
        return (Register.toSigned(readWord(reg), 16) >> 6) * LIMIT_LSB_C;
    }

    /**
     * Set the object temperature limits ({@code OLF} / {@code OHF} sources).
     *
     * @param low  low limit in °C
     * @param high high limit in °C; both rounded to 0.5&nbsp;°C and clamped to −256…+255.5&nbsp;°C
     * @throws IOException on bus error
     */
    public void setObjectLimits(double low, double high) throws IOException {
        writeWord(REG_TOBJ_LOW, encodeLimit(low));
        writeWord(REG_TOBJ_HIGH, encodeLimit(high));
    }

    /**
     * Read the object temperature limits.
     *
     * @return {@code {low, high}} in °C
     * @throws IOException on bus error
     */
    public double[] getObjectLimits() throws IOException {
        return [getLimit(REG_TOBJ_LOW), getLimit(REG_TOBJ_HIGH)] as double[];
    }

    /**
     * Set the die temperature limits ({@code LLF} / {@code LHF} sources).
     *
     * @param low  low limit in °C
     * @param high high limit in °C; both rounded to 0.5&nbsp;°C and clamped to −256…+255.5&nbsp;°C
     * @throws IOException on bus error
     */
    public void setDieLimits(double low, double high) throws IOException {
        writeWord(REG_TDIE_LOW, encodeLimit(low));
        writeWord(REG_TDIE_HIGH, encodeLimit(high));
    }

    /**
     * Read the die temperature limits.
     *
     * @return {@code {low, high}} in °C
     * @throws IOException on bus error
     */
    public double[] getDieLimits() throws IOException {
        return [getLimit(REG_TDIE_LOW), getLimit(REG_TDIE_HIGH)] as double[];
    }

    /**
     * Select the alert mode ({@code INT/COMP}). In interrupt mode the flags latch until
     * {@code STATUS} is read; in comparator mode they follow the condition and {@code OLF}/{@code LLF} read 0.
     *
     * @param comparator true for comparator mode, false for interrupt mode
     * @throws IOException on bus error
     */
    public void setAlertMode(boolean comparator) throws IOException {
        updateConfig(CONFIG_COMP, comparator ? CONFIG_COMP : 0);
    }

    /**
     * Read the device ID register.
     *
     * @return 0x0078
     * @throws IOException on bus error
     */
    public int deviceId() throws IOException {
        return readWord(REG_DEVICE_ID);
    }

    /**
     * Read the calibration coefficients.
     *
     * @return map with the keys {@code S0, A1, A2, B0, B1, B2, C2, TC0, TC1}
     * @throws IOException on bus error
     */
    public Map<String, Double> getCoefficients() throws IOException {
        Map<String, Double> result = new LinkedHashMap<>();
        for (int i = 0; i < COEFF_NAMES.length; i++) {
            int word = readWord(COEFF_REGS[i]) >> COEFF_SHIFT[i];
            int counts = COEFF_SIGNED[i] ? Register.toSigned(word, COEFF_BITS[i]) : word;
            result.put(COEFF_NAMES[i], counts * COEFF_LSB[i]);
        }
        return result;
    }

    /**
     * Write calibration coefficients to the volatile registers (lost at reset; the nonvolatile
     * store command is deliberately not supported).
     *
     * @param coefficients any of {@code S0, A1, A2, B0, B1, B2, C2, TC0, TC1}
     * @throws IOException              on bus error
     * @throws IllegalArgumentException on an unknown coefficient name
     */
    public void setCoefficients(Map<String, Double> coefficients) throws IOException {
        for (String name : coefficients.keySet()) {
            if (coefficientIndex(name) < 0) throw new IllegalArgumentException("unknown coefficient " + name);
        }
        for (Map.Entry<String, Double> e : coefficients.entrySet()) {
            int i = coefficientIndex(e.getKey());
            long counts = Math.round(e.getValue() / COEFF_LSB[i]);
            int bits = COEFF_BITS[i];
            long lo = COEFF_SIGNED[i] ? -(1L << (bits - 1)) : 0;
            long hi = COEFF_SIGNED[i] ? (1L << (bits - 1)) - 1 : (1L << bits) - 1;
            counts = Math.max(lo, Math.min(hi, counts));
            writeWord(COEFF_REGS[i], (int) (((counts & ((1L << bits) - 1)) << COEFF_SHIFT[i]) & 0xFFFF));
        }
    }

    private static int coefficientIndex(String name) {
        for (int i = 0; i < COEFF_NAMES.length; i++) if (COEFF_NAMES[i].equals(name)) return i;
        return -1;
    }

    private static void checkSource(int source) {
        if (source <= 0 || (source & ~SOURCE_MASK) != 0) {
            throw new IllegalArgumentException("source must be a combination of SOURCE_* constants");
        }
    }

    /**
     * Enable interrupt sources in {@code STATUS_MASK} and the ALERT pin ({@code ALRTEN}).
     *
     * @param source one or more {@code SOURCE_*} constants (bit-or)
     * @throws IOException              on bus error
     * @throws IllegalArgumentException if source contains other bits
     */
    public void enableInterrupt(int source) throws IOException {
        checkSource(source);
        writeWord(REG_STATUS_MASK, readWord(REG_STATUS_MASK) | STATUS_ALRTEN | source);
    }

    /**
     * Disable interrupt sources in {@code STATUS_MASK}.
     *
     * @param source one or more {@code SOURCE_*} constants (bit-or)
     * @throws IOException              on bus error
     * @throws IllegalArgumentException if source contains other bits
     */
    public void disableInterrupt(int source) throws IOException {
        checkSource(source);
        writeWord(REG_STATUS_MASK, readWord(REG_STATUS_MASK) & ~source & 0xFFFF);
    }

    /**
     * Read {@code STATUS} (clears latched interrupt-mode flags).
     *
     * @return the {@code STATUS} word; test it against the {@code SOURCE_*} masks
     * @throws IOException on bus error
     */
    public int pollInterrupt() throws IOException {
        return readWord(REG_STATUS);
    }

    /**
     * Subscribe to ALERT events using {@code connection.intPin()} (or polling if none). Enable the
     * wanted sources first with {@link #enableInterrupt(int)}.
     *
     * @param callback called with the {@code STATUS} word
     * @throws IOException on bus error
     */
    public void onInterrupt(IntConsumer callback) throws IOException {
        onInterrupt(callback, connection.intPin());
    }

    /**
     * Subscribe to ALERT events, overriding which {@link InputPin} delivers edges.
     *
     * @param callback called with the {@code STATUS} word
     * @param intPin   ALERT pin to arm on the falling edge, or {@code null} to force the polling fallback
     * @throws IOException on bus error
     */
    public void onInterrupt(IntConsumer callback, InputPin intPin) throws IOException {
        offInterrupt();
        this.callback = callback;
        if (intPin != null) {
            this.intPin = intPin;
            intPin.onEdge(edgeHandler, EdgeTrigger.FALLING);
        } else {
            startPolling();
        }
    }

    /** Unsubscribe and stop delivery; the interrupt sources stay as configured. */
    public void offInterrupt() {
        callback = null;
        if (intPin != null) {
            intPin.offEdge(edgeHandler);
            intPin = null;
        }
        stopPolling();
    }

    private void startPolling() {
        polling = true;
        pollThread = new Thread(() -> {
            while (polling) {
                long period = 1000;
                try {
                    int status = pollInterrupt();
                    IntConsumer cb = callback;
                    if ((status & readWord(REG_STATUS_MASK) & SOURCE_MASK) != 0 && cb != null) cb.accept(status);
                    period = Math.max(10, Math.round(conversionTime() * 1000));
                } catch (IOException ignored) {
                    // bus error; retry on the next tick
                }
                try {
                    Thread.sleep(period);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return;
                }
            }
        }, "tmp007-poll");
        pollThread.setDaemon(true);
        pollThread.start();
    }

    private void stopPolling() {
        polling = false;
        if (pollThread != null) {
            pollThread.interrupt();
            pollThread = null;
        }
    }

    private void handleEdge() {
        try {
            int status = pollInterrupt();
            IntConsumer cb = callback;
            if (cb != null) cb.accept(status);
        } catch (IOException ignored) {
            // bus error; wait for the next edge rather than propagating
        }
    }
}
