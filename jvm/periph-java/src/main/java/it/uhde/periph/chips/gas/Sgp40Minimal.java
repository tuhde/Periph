package it.uhde.periph.chips.gas;

import it.uhde.periph.connection.Connection;

import java.io.IOException;

/**
 * SGP40 MOx VOC sensor (Sensirion) — minimal interface: {@link #init()} reads the serial number
 * (presence check), {@link #read()} returns the raw signal and the VOC Index.
 *
 * <p>The SGP40 speaks a command protocol on I²C (fixed address {@code 0x59}): a 16-bit command is
 * written MSB first, optionally followed by parameter words each with a CRC-8 (polynomial
 * {@code 0x31}, init {@code 0xFF}); commands themselves carry no CRC. The response is read in a
 * separate transaction after the measurement duration as 16-bit words, each followed by a CRC-8.
 * There is no register file, so the driver uses a plain {@link Connection}.
 *
 * <p>No measurement is started by {@link #init()}; the hotplate starts with the first
 * {@link #read()}. Call {@link #read()} once per second (the caller owns the cadence). Defaults:
 * compensation 50 %RH / 25 °C, {@link GasIndexAlgorithm} with default tuning. The constructor does
 * no bus access.
 */
public class Sgp40Minimal {

    /** SGP40 error: CRC mismatch, short read or a missing general-call connection. */
    public static class Sgp40Exception extends IOException {
        /** @param message description */
        public Sgp40Exception(String message) { super(message); }
    }

    /**
     * One VOC measurement.
     *
     * @param vocRaw   {@code SRAW_VOC} ticks (0–65535)
     * @param vocIndex VOC Index: 0 during the initial blackout, otherwise 1–500
     */
    public record Measurement(int vocRaw, int vocIndex) {}

    /**
     * Sensirion Gas Index Algorithm (VOC variant, default tuning): index 100 is the typical indoor
     * level, the learning time is 12 h and the first 46 samples (initial blackout) return 0.
     *
     * <p>Port of Sensirion's open-source reference implementation
     * (https://github.com/Sensirion/gas-index-algorithm, version 3.2.0):
     * Copyright (c) 2022, Sensirion AG. All rights reserved. BSD 3-Clause License — redistribution
     * and use in source and binary forms, with or without modification, are permitted provided that
     * the copyright notice, the list of conditions and the disclaimer of the BSD 3-Clause License
     * are retained; the name of Sensirion AG may not be used to endorse derived products without
     * permission. Feed one raw sample per second to {@link #process(int)}.
     */
    public static final class GasIndexAlgorithm {
        private static final double INITIAL_BLACKOUT = 45.0;
        private static final double INDEX_GAIN = 230.0;
        private static final double SRAW_STD_INITIAL = 50.0;
        private static final double SRAW_STD_BONUS = 220.0;
        private static final double TAU_INITIAL_MEAN = 20.0;
        private static final double INIT_DURATION_MEAN = 3600.0 * 0.75;
        private static final double INIT_TRANSITION_MEAN = 0.01;
        private static final double TAU_INITIAL_VARIANCE = 2500.0;
        private static final double INIT_DURATION_VARIANCE = 3600.0 * 1.45;
        private static final double INIT_TRANSITION_VARIANCE = 0.01;
        private static final double GATING_THRESHOLD = 340.0;
        private static final double GATING_THRESHOLD_INITIAL = 510.0;
        private static final double GATING_THRESHOLD_TRANSITION = 0.09;
        private static final double GATING_MAX_DURATION_MINUTES = 60.0 * 3.0;
        private static final double GATING_MAX_RATIO = 0.3;
        private static final double SIGMOID_L = 500.0;
        private static final double SIGMOID_K = -0.0065;
        private static final double SIGMOID_X0 = 213.0;
        private static final double INDEX_OFFSET = 100.0;
        private static final double LP_TAU_FAST = 20.0;
        private static final double LP_TAU_SLOW = 500.0;
        private static final double LP_ALPHA = -0.2;
        private static final int SRAW_MINIMUM = 20000;
        private static final double TAU_MEAN_HOURS = 12.0;
        private static final double TAU_VARIANCE_HOURS = 12.0;
        private static final double GAMMA_SCALING = 64.0;
        private static final double ADDITIONAL_GAMMA_MEAN_SCALING = 8.0;
        private static final double FIX16_MAX = 32767.0;
        private static final double INTERVAL = 1.0;

        private double uptime, sraw, gasIndex;
        private boolean initialized;
        private double mean, srawOffset, std;
        private double gammaMean, gammaVariance, gammaInitialMean, gammaInitialVariance;
        private double gMean, gVariance, uptimeGamma, uptimeGating, gatingDurationMinutes;
        private double moxStd, moxMean;
        private double a1, a2, x1, x2, x3;
        private boolean lpInitialized;

        /** Creates an initialised algorithm instance. */
        public GasIndexAlgorithm() { reset(); }

        /** Re-initialises all state (drops the learned baseline; the blackout restarts). */
        public void reset() {
            uptime = 0.0;
            sraw = 0.0;
            gasIndex = 0.0;
            initialized = false;
            mean = 0.0;
            srawOffset = 0.0;
            std = SRAW_STD_INITIAL;
            double h = INTERVAL / 3600.0;
            gammaMean = (ADDITIONAL_GAMMA_MEAN_SCALING * GAMMA_SCALING * h) / (TAU_MEAN_HOURS + h);
            gammaVariance = (GAMMA_SCALING * h) / (TAU_VARIANCE_HOURS + h);
            gammaInitialMean = (ADDITIONAL_GAMMA_MEAN_SCALING * GAMMA_SCALING * INTERVAL) / (TAU_INITIAL_MEAN + INTERVAL);
            gammaInitialVariance = (GAMMA_SCALING * INTERVAL) / (TAU_INITIAL_VARIANCE + INTERVAL);
            gMean = 0.0;
            gVariance = 0.0;
            uptimeGamma = 0.0;
            uptimeGating = 0.0;
            gatingDurationMinutes = 0.0;
            moxStd = std;
            moxMean = mean + srawOffset;
            a1 = INTERVAL / (LP_TAU_FAST + INTERVAL);
            a2 = INTERVAL / (LP_TAU_SLOW + INTERVAL);
            lpInitialized = false;
            x1 = 0.0;
            x2 = 0.0;
            x3 = 0.0;
        }

        private static double sigmoid(double k, double x0, double sample) {
            double x = k * (sample - x0);
            if (x < -50.0) return 1.0;
            if (x > 50.0) return 0.0;
            return 1.0 / (1.0 + Math.exp(x));
        }

        private static double sigmoidScaled(double sample) {
            double x = SIGMOID_K * (sample - SIGMOID_X0);
            if (x < -50.0) return SIGMOID_L;
            if (x > 50.0) return 0.0;
            if (sample >= 0.0) {
                // the VOC offset default (100) is not 1, so shift = (L - 5 * offset) / 4 = 0
                double shift = (SIGMOID_L - 5.0 * INDEX_OFFSET) / 4.0;
                return (SIGMOID_L + shift) / (1.0 + Math.exp(x)) - shift;
            }
            return SIGMOID_L / (1.0 + Math.exp(x));
        }

        private void calculateGamma() {
            double limit = FIX16_MAX - INTERVAL;
            if (uptimeGamma < limit) uptimeGamma += INTERVAL;
            if (uptimeGating < limit) uptimeGating += INTERVAL;
            double sigmoidGammaMean = sigmoid(INIT_TRANSITION_MEAN, INIT_DURATION_MEAN, uptimeGamma);
            double gammaMeanNow = gammaMean + (gammaInitialMean - gammaMean) * sigmoidGammaMean;
            double gatingThresholdMean = GATING_THRESHOLD + (GATING_THRESHOLD_INITIAL - GATING_THRESHOLD)
                    * sigmoid(INIT_TRANSITION_MEAN, INIT_DURATION_MEAN, uptimeGating);
            double sigmoidGatingMean = sigmoid(GATING_THRESHOLD_TRANSITION, gatingThresholdMean, gasIndex);
            gMean = sigmoidGatingMean * gammaMeanNow;
            double sigmoidGammaVariance = sigmoid(INIT_TRANSITION_VARIANCE, INIT_DURATION_VARIANCE, uptimeGamma);
            double gammaVarianceNow = gammaVariance
                    + (gammaInitialVariance - gammaVariance) * (sigmoidGammaVariance - sigmoidGammaMean);
            double gatingThresholdVariance = GATING_THRESHOLD + (GATING_THRESHOLD_INITIAL - GATING_THRESHOLD)
                    * sigmoid(INIT_TRANSITION_VARIANCE, INIT_DURATION_VARIANCE, uptimeGating);
            double sigmoidGatingVariance = sigmoid(GATING_THRESHOLD_TRANSITION, gatingThresholdVariance, gasIndex);
            gVariance = sigmoidGatingVariance * gammaVarianceNow;
            gatingDurationMinutes += (INTERVAL / 60.0)
                    * ((1.0 - sigmoidGatingMean) * (1.0 + GATING_MAX_RATIO) - GATING_MAX_RATIO);
            if (gatingDurationMinutes < 0.0) gatingDurationMinutes = 0.0;
            if (gatingDurationMinutes > GATING_MAX_DURATION_MINUTES) uptimeGating = 0.0;
        }

        private void estimatorProcess(double rawSample) {
            if (!initialized) {
                initialized = true;
                srawOffset = rawSample;
                mean = 0.0;
                return;
            }
            if (mean >= 100.0 || mean <= -100.0) {
                srawOffset += mean;
                mean = 0.0;
            }
            double s = rawSample - srawOffset;
            calculateGamma();
            double delta = (s - mean) / GAMMA_SCALING;
            double c = delta < 0.0 ? std - delta : std + delta;
            double scaling = 1.0;
            if (c > 1440.0) scaling = (c / 1440.0) * (c / 1440.0);
            std = Math.sqrt(scaling * (GAMMA_SCALING - gVariance))
                    * Math.sqrt(std * (std / (GAMMA_SCALING * scaling)) + (gVariance * delta / scaling) * delta);
            mean += (gMean * delta) / ADDITIONAL_GAMMA_MEAN_SCALING;
        }

        private double lowpass(double sample) {
            if (!lpInitialized) {
                x1 = sample;
                x2 = sample;
                x3 = sample;
                lpInitialized = true;
            }
            x1 = (1.0 - a1) * x1 + a1 * sample;
            x2 = (1.0 - a2) * x2 + a2 * sample;
            double delta = Math.abs(x1 - x2);
            double tau = (LP_TAU_SLOW - LP_TAU_FAST) * Math.exp(LP_ALPHA * delta) + LP_TAU_FAST;
            double a3 = INTERVAL / (INTERVAL + tau);
            x3 = (1.0 - a3) * x3 + a3 * sample;
            return x3;
        }

        /**
         * Feeds one raw sample (one per second) and returns the VOC Index.
         *
         * @param rawTicks {@code SRAW_VOC} ticks (0–65535)
         * @return 0 during the initial blackout (first 46 samples), otherwise 1–500
         */
        public int process(int rawTicks) {
            if (uptime <= INITIAL_BLACKOUT) {
                uptime += INTERVAL;
            } else {
                int s = rawTicks;
                if (s > 0 && s < 65000) {
                    if (s < SRAW_MINIMUM + 1) s = SRAW_MINIMUM + 1;
                    else if (s > SRAW_MINIMUM + 32767) s = SRAW_MINIMUM + 32767;
                    sraw = s - SRAW_MINIMUM;
                }
                double model = ((sraw - moxMean) / (-1.0 * (moxStd + SRAW_STD_BONUS))) * INDEX_GAIN;
                gasIndex = sigmoidScaled(model);
                gasIndex = lowpass(gasIndex);
                if (gasIndex < 0.5) gasIndex = 0.5;
                if (sraw > 0.0) {
                    estimatorProcess(sraw);
                    moxStd = std;
                    moxMean = mean + srawOffset;
                }
            }
            return (int) (gasIndex + 0.5);
        }
    }

    /** Fixed 7-bit I²C address. */
    public static final int ADDRESS = 0x59;

    protected static final int CMD_MEASURE_RAW = 0x260F;
    protected static final int CMD_SELF_TEST = 0x280E;
    protected static final int CMD_HEATER_OFF = 0x3615;
    protected static final int CMD_GET_SERIAL_NUMBER = 0x3682;
    protected static final int GENERAL_CALL_RESET = 0x06;
    protected static final int SELF_TEST_PASSED = 0xD4;

    protected static final int DEFAULT_RH_TICKS = 0x8000;
    protected static final int DEFAULT_T_TICKS = 0x6666;

    protected static final long MEASURE_MS = 30;
    protected static final long SELF_TEST_MS = 320;
    protected static final long SHORT_MS = 1;
    protected static final long RESET_MS = 1;

    protected final Connection connection;
    protected final GasIndexAlgorithm algorithm = new GasIndexAlgorithm();
    protected int rhTicks = DEFAULT_RH_TICKS;
    protected int tTicks = DEFAULT_T_TICKS;

    /**
     * Creates the driver; no bus access.
     *
     * @param connection plain I²C connection bound to {@code 0x59}
     */
    public Sgp40Minimal(Connection connection) {
        this.connection = connection;
    }

    /**
     * Sensirion CRC-8 (polynomial 0x31, init 0xFF; {@code crc8({0xBE, 0xEF}, 0, 2) == 0x92}).
     *
     * @param data   bytes
     * @param offset first byte
     * @param length number of bytes
     * @return the CRC
     */
    public static int crc8(byte[] data, int offset, int length) {
        int crc = 0xFF;
        for (int i = offset; i < offset + length; i++) {
            crc ^= data[i] & 0xFF;
            for (int b = 0; b < 8; b++) crc = (crc & 0x80) != 0 ? ((crc << 1) ^ 0x31) & 0xFF : (crc << 1) & 0xFF;
        }
        return crc;
    }

    /**
     * Converts relative humidity and temperature to the two 16-bit compensation ticks.
     *
     * @param humidityRh   relative humidity, %RH (clamped to 0–100)
     * @param temperatureC temperature, °C (clamped to -45–130)
     * @return {@code {rhTicks, tTicks}} — {@code round(RH × 65535 / 100)} and
     *         {@code round((T + 45) × 65535 / 175)}
     */
    public static int[] compensationTicks(double humidityRh, double temperatureC) {
        double rh = Math.min(Math.max(humidityRh, 0.0), 100.0);
        double t = Math.min(Math.max(temperatureC, -45.0), 130.0);
        return new int[] {(int) Math.floor(rh * 65535.0 / 100.0 + 0.5), (int) Math.floor((t + 45.0) * 65535.0 / 175.0 + 0.5)};
    }

    /**
     * Waits {@code ms} milliseconds (overridable in tests).
     *
     * @param ms milliseconds
     * @throws IOException when interrupted
     */
    protected void sleep(long ms) throws IOException {
        if (ms <= 0) return;
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("interrupted", e);
        }
    }

    protected final void command(int cmd, int... words) throws IOException {
        byte[] b = new byte[2 + 3 * words.length];
        b[0] = (byte) (cmd >> 8);
        b[1] = (byte) cmd;
        for (int i = 0; i < words.length; i++) {
            b[2 + 3 * i] = (byte) (words[i] >> 8);
            b[3 + 3 * i] = (byte) words[i];
            b[4 + 3 * i] = (byte) crc8(b, 2 + 3 * i, 2);
        }
        connection.write(b);
    }

    protected final int[] readWords(int cmd, int count, long delayMs, int... params) throws IOException {
        command(cmd, params);
        sleep(delayMs);
        byte[] b = connection.read(3 * count);
        if (b == null || b.length != 3 * count) throw new Sgp40Exception("SGP40 short read");
        int[] words = new int[count];
        for (int i = 0; i < count; i++) {
            if (crc8(b, 3 * i, 2) != (b[3 * i + 2] & 0xFF)) throw new Sgp40Exception("SGP40 CRC mismatch");
            words[i] = ((b[3 * i] & 0xFF) << 8) | (b[3 * i + 1] & 0xFF);
        }
        return words;
    }

    protected final int measureRaw(int rh, int t) throws IOException {
        return readWords(CMD_MEASURE_RAW, 1, MEASURE_MS, rh, t)[0];
    }

    /**
     * Reads the serial number (presence check); no measurement is started.
     *
     * @throws IOException on a bus error or a CRC mismatch
     */
    public synchronized void init() throws IOException {
        readWords(CMD_GET_SERIAL_NUMBER, 3, SHORT_MS);
    }

    /**
     * Measures the VOC signal ({@code 0x260F} with the stored compensation, 30 ms) and returns the
     * raw ticks and the VOC Index. Call once per second; the first 46 samples (initial blackout)
     * report a VOC Index of 0. On an error the algorithm is not advanced.
     *
     * @return raw ticks and VOC Index
     * @throws Sgp40Exception on a CRC mismatch or a short read
     * @throws IOException    on a bus error
     */
    public synchronized Measurement read() throws IOException {
        int raw = measureRaw(rhTicks, tTicks);
        return new Measurement(raw, algorithm.process(raw));
    }
}
