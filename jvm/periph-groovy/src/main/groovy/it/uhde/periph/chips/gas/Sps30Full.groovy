package it.uhde.periph.chips.gas
import groovy.transform.CompileStatic

import it.uhde.periph.connection.Connection

import java.io.IOException

/**
 * SPS30 — full driver: extends {@link Sps30Minimal} with all ten measured values, the data-ready
 * flag, start/stop, the auto-cleaning interval, manual fan cleaning, article code, serial number,
 * reset and raw pointer access.
 */
@CompileStatic
public class Sps30Full extends Sps30Minimal {

    /**
     * Creates the driver; no bus access.
     *
     * @param connection plain I²C connection bound to {@code 0x69}
     */
    public Sps30Full(Connection connection) {
        super(connection)
    }

    /**
     * Waits for the next sample and returns all ten values.
     *
     * @return mass (µg/m³) and number (1/cm³) concentrations and the typical particle size (µm)
     * @throws IOException on a bus error, a CRC mismatch or a data-ready timeout
     */
    public synchronized Measurement readAll() throws IOException {
        return readValues()
    }

    /**
     * Waits for the next sample and returns the five number-concentration bins.
     *
     * @return the bins in 1/cm³
     * @throws IOException on a bus error, a CRC mismatch or a data-ready timeout
     */
    public synchronized NumberConcentration readNumberConcentration() throws IOException {
        return readValues().number()
    }

    /**
     * Reads the data-ready flag ({@code 0x0202}).
     *
     * @return true if a new measurement is ready
     * @throws IOException on a bus error or a CRC mismatch
     */
    public synchronized boolean dataReady() throws IOException {
        return isReady()
    }

    /**
     * Starts the measurement ({@code 0x0010}, argument {@code 0x03 0x00}); the fan starts.
     *
     * @throws IOException on a bus error
     */
    public synchronized void start() throws IOException {
        command(PTR_START_MEASUREMENT, MEASUREMENT_MODE)
    }

    /**
     * Stops the measurement ({@code 0x0104}); the module returns to Idle mode.
     *
     * @throws IOException on a bus error
     */
    public synchronized void stop() throws IOException {
        command(PTR_STOP_MEASUREMENT)
    }

    /**
     * Writes the auto-cleaning interval ({@code 0x8004}). Stored permanently in non-volatile memory
     * — call rarely. A read returns the old value until the next start or reset.
     *
     * @param seconds interval in seconds (0–4294967295); 0 disables auto cleaning
     * @throws IllegalArgumentException if seconds is out of range
     * @throws IOException              on a bus error
     */
    public synchronized void setCleaningInterval(long seconds) throws IOException {
        if (seconds < 0 || seconds > 0xFFFFFFFFL) throw new IllegalArgumentException("seconds must be 0..4294967295")
        command(PTR_AUTO_CLEANING_INTERVAL, (int) (seconds >>> 16) & 0xFFFF, (int) seconds & 0xFFFF)
    }

    /**
     * Reads the auto-cleaning interval ({@code 0x8004}).
     *
     * @return interval in seconds (0 = disabled; default 604800)
     * @throws IOException on a bus error or a CRC mismatch
     */
    public synchronized long getCleaningInterval() throws IOException {
        byte[] b = readBytes(PTR_AUTO_CLEANING_INTERVAL, 2)
        return ((long) (b[0] & 0xFF) << 24) | ((b[1] & 0xFF) << 16) | ((b[2] & 0xFF) << 8) | (b[3] & 0xFF)
    }

    /**
     * Starts a manual fan cleaning ({@code 0x5607}) and waits 10 s. Only valid in measurement mode
     * the values are not updated while the fan runs at maximum speed.
     *
     * @throws IOException on a bus error
     */
    public synchronized void startFanCleaning() throws IOException {
        writePointer(PTR_START_FAN_CLEANING)
        delayMs(FAN_CLEANING_MS)
    }

    /**
     * Reads the article code ({@code 0xD025}).
     *
     * @return up to 32 ASCII characters
     * @throws IOException on a bus error or a CRC mismatch
     */
    public synchronized String articleCode() throws IOException {
        return readString(PTR_ARTICLE_CODE)
    }

    /**
     * Reads the serial number ({@code 0xD033}).
     *
     * @return up to 32 ASCII characters
     * @throws IOException on a bus error or a CRC mismatch
     */
    public synchronized String serialNumber() throws IOException {
        return readString(PTR_SERIAL_NUMBER)
    }

    /**
     * Software reset ({@code 0xD304}); waits 100 ms and leaves the module in Idle mode.
     *
     * @throws IOException on a bus error
     */
    public synchronized void reset() throws IOException {
        writePointer(PTR_RESET)
        delayMs(RESET_MS)
    }

    /**
     * Raw read: sets a 16-bit pointer and reads one CRC-checked word.
     *
     * @param pointer 16-bit pointer address
     * @return the two data bytes (CRC removed)
     * @throws IllegalArgumentException if pointer is not 0–0xFFFF
     * @throws IOException              on a bus error or a CRC mismatch
     */
    public synchronized byte[] readWord(int pointer) throws IOException {
        if (pointer < 0 || pointer > 0xFFFF) throw new IllegalArgumentException("pointer must be 0..0xFFFF")
        return readBytes(pointer, 1)
    }

    /**
     * Raw write: a 16-bit pointer followed by data words, each with its CRC appended by the driver
     * waits 20 ms.
     *
     * @param pointer 16-bit pointer address
     * @param data    data bytes without CRCs, an even number (may be empty)
     * @throws IllegalArgumentException if pointer is not 0–0xFFFF or data has an odd length
     * @throws IOException              on a bus error
     */
    public synchronized void writeCommand(int pointer, byte... data) throws IOException {
        if (pointer < 0 || pointer > 0xFFFF) throw new IllegalArgumentException("pointer must be 0..0xFFFF")
        if (data.length % 2 != 0) throw new IllegalArgumentException("data must hold whole 16-bit words")
        int[] w = new int[data.length.intdiv(2)]
        for (int i = 0; i < w.length; i++) w[i] = ((data[2 * i] & 0xFF) << 8) | (data[2 * i + 1] & 0xFF)
        command(pointer, w)
    }
}
