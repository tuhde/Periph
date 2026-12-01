package it.uhde.periph.chips.gas

import groovy.transform.CompileStatic

import it.uhde.periph.connection.Connection

import java.io.IOException

/**
 * SGP30 — full driver: extends {@link Sgp30Minimal} with single values, the raw H₂/ethanol
 * signals, baseline read-out and restore, absolute-humidity compensation (direct or from relative
 * humidity and temperature), the self-test, feature set, serial ID, the general-call soft reset
 * and raw command access.
 */
@CompileStatic
public class Sgp30Full extends Sgp30Minimal {

    /**
     * Raw H₂ and ethanol signals.
     *
     * @param h2      H₂ signal, raw ticks
     * @param ethanol ethanol signal, raw ticks
     */
    static record RawSignals(int h2, int ethanol) {}

    /**
     * Algorithm baseline words.
     *
     * @param co2eq CO₂eq baseline
     * @param tvoc  TVOC baseline
     */
    static record Baseline(int co2eq, int tvoc) {}

    /**
     * Creates the driver; no bus access.
     *
     * @param connection plain I²C connection bound to {@code 0x58}
     */
    public Sgp30Full(Connection connection) {
        super(connection)
    }

    private static void check(boolean ok, String message) {
        if (!ok) throw new IllegalArgumentException(message)
    }

    /**
     * Measures and returns the CO₂ equivalent (one air-quality measurement).
     *
     * @return CO₂eq in ppm (400–60000)
     * @throws IOException on a bus error or CRC mismatch
     */
    public int readCo2eq() throws IOException { return read().co2eqPpm(); }

    /**
     * Measures and returns the total VOC (one air-quality measurement).
     *
     * @return TVOC in ppb (0–60000)
     * @throws IOException on a bus error or CRC mismatch
     */
    public int readTvoc() throws IOException { return read().tvocPpb(); }

    /**
     * Reads the raw signals ({@code Measure_raw_signals}, {@code 0x2050}, 25 ms)
     * {@code ln(c / c_ref) = (s_ref - s_out) / 512}.
     *
     * @return H₂ and ethanol signal ticks
     * @throws IOException on a bus error or CRC mismatch
     */
    public synchronized RawSignals readRaw() throws IOException {
        int[] w = readWords(CMD_MEASURE_RAW, 2, RAW_MS)
        return new RawSignals(w[0], w[1])
    }

    /**
     * Reads the algorithm baseline ({@code Get_baseline}, {@code 0x2015}, 10 ms). Store it in
     * non-volatile memory and restore it with {@link #setBaseline(int, int)} after
     * {@link #initAirQuality()}.
     *
     * @return CO₂eq and TVOC baseline words
     * @throws IOException on a bus error or CRC mismatch
     */
    public synchronized Baseline getBaseline() throws IOException {
        int[] w = readWords(CMD_GET_BASELINE, 2, BASELINE_MS)
        return new Baseline(w[0], w[1])
    }

    /**
     * Restores the algorithm baseline ({@code Set_baseline}, {@code 0x201E}, 10 ms); only valid
     * after {@code Init_air_quality}. The chip takes (TVOC, CO₂eq); the driver hides the swap.
     *
     * @param co2eq CO₂eq baseline word from {@link #getBaseline()}
     * @param tvoc  TVOC baseline word from {@link #getBaseline()}
     * @throws IllegalArgumentException if a value is not 0–0xFFFF
     * @throws IOException              on a bus error
     */
    public synchronized void setBaseline(int co2eq, int tvoc) throws IOException {
        check(co2eq >= 0 && co2eq <= 0xFFFF && tvoc >= 0 && tvoc <= 0xFFFF, "baseline values must be 0..0xFFFF")
        command(CMD_SET_BASELINE, tvoc, co2eq)
        delayMs(BASELINE_MS)
    }

    /**
     * Sets the absolute humidity for compensation ({@code Set_humidity}, {@code 0x2061}), sent as
     * {@code round(g/m³ × 256)} (8.8 fixed point); 0 turns the compensation off.
     *
     * @param absoluteHumidityGM3 absolute humidity in g/m³, 0 or 1/256–255.996
     * @throws IllegalArgumentException if the value does not fit the 8.8 word
     * @throws IOException              on a bus error
     */
    public synchronized void setHumidity(double absoluteHumidityGM3) throws IOException {
        check(absoluteHumidityGM3 >= 0, "absoluteHumidityGM3 must be 0..255.996")
        double scaled = Math.floor(absoluteHumidityGM3 * 256.0 + 0.5)
        check(scaled <= 0xFFFF, "absoluteHumidityGM3 must be 0..255.996")
        command(CMD_SET_HUMIDITY, (int) scaled)
        delayMs(HUMIDITY_MS)
    }

    /**
     * Converts relative humidity and temperature to absolute humidity
     * ({@link #absoluteHumidity(double, double)}) and sets it.
     *
     * @param humidityRh   relative humidity, %RH (0–100)
     * @param temperatureC temperature, °C
     * @return the absolute humidity sent, g/m³
     * @throws IOException on a bus error
     */
    public synchronized double setHumidityFromRh(double humidityRh, double temperatureC) throws IOException {
        double ah = absoluteHumidity(humidityRh, temperatureC)
        setHumidity(ah)
        return ah
    }

    /**
     * Sends {@code Init_air_quality} ({@code 0x2003}, 10 ms); restarts the 15 s initialisation
     * phase.
     *
     * @throws IOException on a bus error
     */
    public synchronized void initAirQuality() throws IOException {
        initAirQualityCommand()
    }

    /**
     * Runs the on-chip self-test ({@code Measure_test}, {@code 0x2032}, 220 ms). Production test —
     * it disturbs the running algorithm, so call {@link #initAirQuality()} afterwards.
     *
     * @return true if the result is {@code 0xD400}
     * @throws IOException on a bus error or CRC mismatch
     */
    public synchronized boolean selfTest() throws IOException {
        return readWords(CMD_MEASURE_TEST, 1, TEST_MS)[0] == SELF_TEST_PASSED
    }

    /**
     * Reads the feature-set version ({@code 0x202F}, 10 ms).
     *
     * @return feature-set word, e.g. {@code 0x0020}
     * @throws IOException on a bus error or CRC mismatch
     */
    public synchronized int featureSet() throws IOException {
        return readWords(CMD_GET_FEATURE_SET, 1, FEATURE_MS)[0]
    }

    /**
     * Reads the 48-bit serial ID ({@code 0x3682}, 0.5 ms).
     *
     * @return {@code word0 << 32 | word1 << 16 | word2}
     * @throws IOException on a bus error or CRC mismatch
     */
    public synchronized long serialId() throws IOException {
        int[] w = readWords(CMD_GET_SERIAL_ID, 3, SERIAL_MS)
        return ((long) w[0] << 32) | ((long) w[1] << 16) | w[2]
    }

    /**
     * Sends the general-call soft reset ({@code 0x06} to address {@code 0x00}), waits 1 ms and
     * re-runs {@link #initAirQuality()}. The reset reaches every device on the bus that supports
     * the general call — use a dedicated bus.
     *
     * @param generalCall plain connection bound to I²C address {@code 0x00}
     * @throws Sgp30Exception if no general-call connection is given
     * @throws IOException    on a bus error
     */
    public synchronized void softReset(Connection generalCall) throws IOException {
        if (generalCall == null) throw new Sgp30Exception("SGP30 soft reset needs a connection bound to address 0x00")
        generalCall.write([(byte) GENERAL_CALL_RESET] as byte[])
        delayMs(RESET_MS)
        initAirQualityCommand()
    }

    /**
     * Raw read: writes a 16-bit command, waits 10 ms and reads one CRC-checked word.
     *
     * @param command 16-bit command code
     * @return the response word
     * @throws IllegalArgumentException if command is not 0–0xFFFF
     * @throws IOException              on a bus error or CRC mismatch
     */
    public synchronized int readWord(int command) throws IOException {
        check(command >= 0 && command <= 0xFFFF, "command must be 0..0xFFFF")
        return readWords(command, 1, CMD_MS)[0]
    }

    /**
     * Raw write: a 16-bit command followed by parameter words, each with its CRC appended by the
     * driver; waits 10 ms.
     *
     * @param code    16-bit command code
     * @param data    parameter bytes without CRCs (MSB-first words), an even number
     * @throws IllegalArgumentException if command is not 0–0xFFFF or data has an odd length
     * @throws IOException              on a bus error
     */
    public synchronized void writeCommand(int code, byte[] data) throws IOException {
        check(code >= 0 && code <= 0xFFFF, "command must be 0..0xFFFF")
        byte[] d = data == null ? new byte[0] : data
        check(d.length % 2 == 0, "data must hold whole 16-bit words")
        int[] words = new int[d.length.intdiv(2)]
        for (int i = 0; i < words.length; i++) words[i] = ((d[2 * i] & 0xFF) << 8) | (d[2 * i + 1] & 0xFF)
        command(code, words)
        delayMs(CMD_MS)
    }
}
