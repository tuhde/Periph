package it.uhde.periph.chips.gas
import groovy.transform.CompileStatic

import it.uhde.periph.connection.Connection

import java.io.IOException

/**
 * SGP40 — full driver: extends {@link Sgp40Minimal} with raw and index reads that take live
 * humidity/temperature, algorithm reset, stored compensation, the self-test, heater off, the
 * serial number, the general-call soft reset and raw command access.
 */
@CompileStatic
public class Sgp40Full extends Sgp40Minimal {

    /**
     * Creates the driver; no bus access.
     *
     * @param connection plain I²C connection bound to {@code 0x59}
     */
    public Sgp40Full(Connection connection) {
        super(connection)
    }

    /**
     * Reads one raw {@code SRAW_VOC} signal ({@code 0x260F}, 30 ms) with the stored compensation
     * (default 50 %RH / 25 °C). The Gas Index Algorithm is not advanced.
     *
     * @return raw ticks (0–65535)
     * @throws IOException on a bus error or CRC mismatch
     */
    public synchronized int readRaw() throws IOException {
        return measureRaw(rhTicks, tTicks)
    }

    /**
     * Reads one raw signal with live humidity and temperature for this measurement only. The
     * algorithm is not advanced.
     *
     * @param humidityRh   relative humidity, %RH (0–100)
     * @param temperatureC temperature, °C (-45–130)
     * @return raw ticks (0–65535)
     * @throws IOException on a bus error or CRC mismatch
     */
    public synchronized int readRaw(double humidityRh, double temperatureC) throws IOException {
        int[] t = compensationTicks(humidityRh, temperatureC)
        return measureRaw(t[0], t[1])
    }

    /**
     * Reads one raw sample with the stored compensation and returns the VOC Index (advances the
     * algorithm once).
     *
     * @return VOC Index — 0 during the initial blackout, otherwise 1–500
     * @throws IOException on a bus error or CRC mismatch
     */
    public synchronized int readVocIndex() throws IOException {
        return algorithm.process(measureRaw(rhTicks, tTicks))
    }

    /**
     * Reads one raw sample with live humidity and temperature and returns the VOC Index (advances
     * the algorithm once).
     *
     * @param humidityRh   relative humidity, %RH (0–100)
     * @param temperatureC temperature, °C (-45–130)
     * @return VOC Index — 0 during the initial blackout, otherwise 1–500
     * @throws IOException on a bus error or CRC mismatch
     */
    public synchronized int readVocIndex(double humidityRh, double temperatureC) throws IOException {
        return algorithm.process(readRaw(humidityRh, temperatureC))
    }

    /** Re-initialises the Gas Index Algorithm (drops the learned baseline; the blackout restarts). */
    public synchronized void resetAlgorithm() {
        algorithm.reset()
    }

    /**
     * Stores the compensation used by later {@code read}, {@code readRaw} and {@code readVocIndex}
     * calls.
     *
     * @param humidityRh   relative humidity, %RH (0–100)
     * @param temperatureC temperature, °C (-45–130)
     */
    public synchronized void setCompensation(double humidityRh, double temperatureC) {
        int[] t = compensationTicks(humidityRh, temperatureC)
        rhTicks = t[0]
        tTicks = t[1]
    }

    /** Restores the default compensation (50 %RH, 25 °C). */
    public synchronized void clearCompensation() {
        rhTicks = DEFAULT_RH_TICKS
        tTicks = DEFAULT_T_TICKS
    }

    /**
     * Runs the hotplate/MOX self-test ({@code 0x280E}, 320 ms).
     *
     * @return true if the result byte is {@code 0xD4} (all tests passed)
     * @throws IOException on a bus error or CRC mismatch
     */
    public synchronized boolean selfTest() throws IOException {
        return (readWords(CMD_SELF_TEST, 1, SELF_TEST_MS)[0] >> 8) == SELF_TEST_PASSED
    }

    /**
     * Turns the hotplate off ({@code 0x3615}); the next measurement restarts it (allow warm-up).
     *
     * @throws IOException on a bus error
     */
    public synchronized void heaterOff() throws IOException {
        command(CMD_HEATER_OFF)
        delayMs(SHORT_MS)
    }

    /**
     * Reads the 48-bit serial number ({@code 0x3682}).
     *
     * @return {@code word0 << 32 | word1 << 16 | word2}
     * @throws IOException on a bus error or CRC mismatch
     */
    public synchronized long serialNumber() throws IOException {
        int[] w = readWords(CMD_GET_SERIAL_NUMBER, 3, SHORT_MS)
        return ((long) w[0] << 32) | ((long) w[1] << 16) | w[2]
    }

    /**
     * Sends the general-call soft reset ({@code 0x06} to address {@code 0x00}), waits 1 ms and
     * clears the algorithm state. The reset reaches every device on the bus that supports the
     * general call — use a dedicated bus.
     *
     * @param generalCall plain connection bound to I²C address {@code 0x00}
     * @throws Sgp40Exception if no general-call connection is given
     * @throws IOException    on a bus error
     */
    public synchronized void softReset(Connection generalCall) throws IOException {
        if (generalCall == null) throw new Sgp40Exception("SGP40 soft reset needs a connection bound to address 0x00")
        generalCall.write(new byte[] {(byte) GENERAL_CALL_RESET})
        delayMs(RESET_MS)
        algorithm.reset()
    }

    /**
     * Raw read: writes a 16-bit command, waits 30 ms and reads one CRC-checked word.
     *
     * @param code    16-bit command code
     * @return the response word
     * @throws IllegalArgumentException if command is not 0–0xFFFF
     * @throws IOException              on a bus error or CRC mismatch
     */
    public synchronized int readWord(int code) throws IOException {
        if (code < 0 || code > 0xFFFF) throw new IllegalArgumentException("command must be 0..0xFFFF")
        return readWords(code, 1, MEASURE_MS)[0]
    }

    /**
     * Raw write: a 16-bit command followed by parameter words, each with its CRC appended by the
     * driver; waits 1 ms.
     *
     * @param code    16-bit command code
     * @param data    parameter bytes without CRCs, an even number (at most 8)
     * @throws IllegalArgumentException if command is not 0–0xFFFF or data has an odd or too long length
     * @throws IOException              on a bus error
     */
    public synchronized void writeCommand(int code, byte[] data) throws IOException {
        if (code < 0 || code > 0xFFFF) throw new IllegalArgumentException("command must be 0..0xFFFF")
        byte[] d = data == null ? new byte[0] : data
        if (d.length % 2 != 0 || d.length > 8) throw new IllegalArgumentException("data must hold 0..4 whole 16-bit words")
        int[] words = new int[d.length.intdiv(2)]
        for (int i = 0; i < words.length; i++) words[i] = ((d[2 * i] & 0xFF) << 8) | (d[2 * i + 1] & 0xFF)
        command(code, words)
        delayMs(SHORT_MS)
    }
}
