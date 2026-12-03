package it.uhde.periph.chips.gas

import it.uhde.periph.connection.Connection

/**
 * SPS30 — full driver: extends [Sps30Minimal] with all ten measured values, the data-ready flag,
 * start/stop, the auto-cleaning interval, manual fan cleaning, article code, serial number, reset
 * and raw pointer access.
 *
 * @param connection plain I²C connection bound to address 0x69
 */
open class Sps30Full(connection: Connection) : Sps30Minimal(connection) {

    /**
     * Waits for the next sample and returns all ten values.
     *
     * @return mass (µg/m³) and number (1/cm³) concentrations and the typical particle size (µm)
     */
    @Synchronized
    fun readAll(): Sps30Measurement = readValues()

    /**
     * Waits for the next sample and returns the five number-concentration bins.
     *
     * @return the bins in 1/cm³
     */
    @Synchronized
    fun readNumberConcentration(): Sps30NumberConcentration = readValues().number

    /**
     * Reads the data-ready flag (`0x0202`).
     *
     * @return true if a new measurement is ready
     */
    @Synchronized
    fun dataReady(): Boolean = isReady()

    /** Starts the measurement (`0x0010`, argument `0x03 0x00`); the fan starts. */
    @Synchronized
    fun start() = command(PTR_START_MEASUREMENT, MEASUREMENT_MODE)

    /** Stops the measurement (`0x0104`); the module returns to Idle mode. */
    @Synchronized
    fun stop() = command(PTR_STOP_MEASUREMENT)

    /**
     * Writes the auto-cleaning interval (`0x8004`). Stored permanently in non-volatile memory — call
     * rarely. A read returns the old value until the next start or reset.
     *
     * @param seconds interval in seconds (0–4294967295); 0 disables auto cleaning
     * @throws IllegalArgumentException if seconds is out of range
     */
    @Synchronized
    fun setCleaningInterval(seconds: Long) {
        require(seconds in 0..0xFFFFFFFFL) { "seconds must be 0..4294967295" }
        command(PTR_AUTO_CLEANING_INTERVAL, (seconds ushr 16).toInt() and 0xFFFF, seconds.toInt() and 0xFFFF)
    }

    /**
     * Reads the auto-cleaning interval (`0x8004`).
     *
     * @return interval in seconds (0 = disabled; default 604800)
     */
    @Synchronized
    fun getCleaningInterval(): Long {
        val b = readBytes(PTR_AUTO_CLEANING_INTERVAL, 2)
        return b.fold(0L) { acc, x -> (acc shl 8) or (x.toLong() and 0xFF) }
    }

    /**
     * Starts a manual fan cleaning (`0x5607`) and waits 10 s. Only valid in measurement mode; the
     * values are not updated while the fan runs at maximum speed.
     */
    @Synchronized
    fun startFanCleaning() {
        writePointer(PTR_START_FAN_CLEANING)
        sleep(FAN_CLEANING_MS)
    }

    /**
     * Reads the article code (`0xD025`).
     *
     * @return up to 32 ASCII characters
     */
    @Synchronized
    fun articleCode(): String = readString(PTR_ARTICLE_CODE)

    /**
     * Reads the serial number (`0xD033`).
     *
     * @return up to 32 ASCII characters
     */
    @Synchronized
    fun serialNumber(): String = readString(PTR_SERIAL_NUMBER)

    /** Software reset (`0xD304`); waits 100 ms and leaves the module in Idle mode. */
    @Synchronized
    fun reset() {
        writePointer(PTR_RESET)
        sleep(RESET_MS)
    }

    /**
     * Raw read: sets a 16-bit pointer and reads one CRC-checked word.
     *
     * @param pointer 16-bit pointer address
     * @return the two data bytes (CRC removed)
     * @throws IllegalArgumentException if pointer is not 0–0xFFFF
     */
    @Synchronized
    fun readWord(pointer: Int): ByteArray {
        require(pointer in 0..0xFFFF) { "pointer must be 0..0xFFFF" }
        return readBytes(pointer, 1)
    }

    /**
     * Raw write: a 16-bit pointer followed by data words, each with its CRC appended by the driver;
     * waits 20 ms.
     *
     * @param pointer 16-bit pointer address
     * @param data data bytes without CRCs, an even number (may be empty)
     * @throws IllegalArgumentException if pointer is not 0–0xFFFF or data has an odd length
     */
    @Synchronized
    @JvmOverloads
    fun writeCommand(pointer: Int, data: ByteArray = ByteArray(0)) {
        require(pointer in 0..0xFFFF) { "pointer must be 0..0xFFFF" }
        require(data.size % 2 == 0) { "data must hold whole 16-bit words" }
        val w = IntArray(data.size / 2) { ((data[2 * it].toInt() and 0xFF) shl 8) or (data[2 * it + 1].toInt() and 0xFF) }
        command(pointer, *w)
    }
}
