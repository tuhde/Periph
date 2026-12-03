package it.uhde.periph.chips.temperature

import it.uhde.periph.connection.OutputPin
import it.uhde.periph.connection.RegisterConnection
import java.io.IOException

/**
 * MLX90614 full interface — extends [MLX90614Minimal] with ambient and
 * second-zone temperatures, raw IR data, RAM/EEPROM access, emissivity,
 * filters, gain, slave address, PWM range, flags, device ID, sleep and wake.
 *
 * EEPROM changes take effect after the next power cycle.
 *
 * @param connection I²C register connection bound to the device
 * @param address 7-bit slave address the connection uses
 * @param wakePin output wired to SDA, used by [wake]; `null` if none
 */
class MLX90614Full @JvmOverloads constructor(
    connection: RegisterConnection,
    address: Int = DEFAULT_ADDRESS,
    private val wakePin: OutputPin? = null,
) : MLX90614Minimal(connection, address) {

    companion object {
        /** Flags bit 7: EEPROM write/erase in progress. */
        const val FLAG_EEBUSY = 0x80
        /** Flags bit 5: EEPROM double error. */
        const val FLAG_EE_DEAD = 0x20
        /** Flags bit 4: POR initialization complete. */
        const val FLAG_INIT = 0x10

        private const val EE_TOMAX = 0x00
        private const val EE_TOMIN = 0x01
        private const val EE_EMISSIVITY = 0x04
        private const val EE_CONFIG1 = 0x05
        private const val EE_ADDRESS = 0x0E
        private const val EE_ID = 0x1C
        private const val CONFIG_DUAL = 0x0040
        private val FIR_CODES = mapOf(128 to 4, 256 to 5, 512 to 6, 1024 to 7)

        /** EEPROM erase/write wait in ms; unit tests set it to 0. */
        internal var eepromWaitMs = 10L
        /** Wake pulse low time in ms; unit tests set it to 0. */
        internal var wakeLowMs = 40L
        /** Wait for valid data after wake in ms; unit tests set it to 0. */
        internal var wakeValidMs = 250L
    }

    private fun sleepMs(ms: Long) {
        if (ms > 0) Thread.sleep(ms)
    }

    /**
     * Read the ambient (die) temperature (`TA`).
     *
     * @return temperature in °C
     */
    fun readAmbientTemperature(): Double = readTemperature(RAM_TA)

    /**
     * Read the object temperature of IR zone 2 (`TOBJ2`, dual-zone parts).
     *
     * @return temperature in °C
     * @throws IOException on single-zone parts (CONFIG1 bit 6 clear)
     */
    fun readObject2Temperature(): Double {
        if (getConfig() and CONFIG_DUAL == 0) throw IOException("MLX90614 is a single-zone part")
        return readTemperature(RAM_TOBJ2)
    }

    /**
     * Read the raw data of an IR channel, sign-magnitude decoded.
     *
     * @param channel 1 or 2
     * @return signed raw value
     */
    fun readRawIr(channel: Int): Int {
        require(channel == 1 || channel == 2) { "channel must be 1 or 2" }
        val w = readWord(CMD_RAM or if (channel == 1) 0x04 else 0x05)
        return if (w and 0x8000 != 0) -(w and 0x7FFF) else w
    }

    /**
     * Read one 16-bit RAM word.
     *
     * @param address RAM address 0x00–0x1F
     * @return word value
     */
    fun readRam(address: Int): Int {
        require(address in 0..0x1F) { "address must be 0x00..0x1F" }
        return readWord(CMD_RAM or address)
    }

    /**
     * Read one 16-bit EEPROM word.
     *
     * @param address EEPROM address 0x00–0x1F
     * @return word value
     */
    fun readEeprom(address: Int): Int {
        require(address in 0..0x1F) { "address must be 0x00..0x1F" }
        return readWord(CMD_EEPROM or address)
    }

    /**
     * Write one EEPROM word: erase, wait 10 ms, verify, write, wait 10 ms,
     * verify. Refuses `0x0F`, `0x19` (factory calibration) and `0x1C`–`0x1F`
     * (device ID). Effective after the next power cycle.
     *
     * @param address EEPROM address 0x00–0x1F
     * @param value word value 0–65535
     * @throws IOException on a read-back mismatch
     */
    fun writeEeprom(address: Int, value: Int) {
        require(address in 0..0x1F && address != 0x0F && address != 0x19 && address < 0x1C) { "EEPROM address not writable" }
        require(value in 0..0xFFFF) { "value must be 0..65535" }
        val command = CMD_EEPROM or address
        for (v in intArrayOf(0x0000, value)) {
            writeWord(command, v)
            sleepMs(eepromWaitMs)
            if (readWord(command) != v) throw IOException("MLX90614 EEPROM read-back mismatch")
        }
    }

    /**
     * Read the emissivity (EEPROM 0x04 / 65535).
     *
     * @return emissivity 0.0–1.0
     */
    fun getEmissivity(): Double = readEeprom(EE_EMISSIVITY) / 65535.0

    /**
     * Write the emissivity as `round(65535 × ε)`.
     *
     * @param epsilon emissivity 0.1–1.0
     */
    fun setEmissivity(epsilon: Double) {
        require(epsilon in 0.1..1.0) { "epsilon must be 0.1..1.0" }
        writeEeprom(EE_EMISSIVITY, Math.round(65535 * epsilon).toInt())
    }

    /**
     * Read CONFIG1 (EEPROM 0x05).
     *
     * @return CONFIG1 word
     */
    fun getConfig(): Int = readEeprom(EE_CONFIG1)

    /**
     * Set the FIR and IIR filters; only CONFIG1 bits 10:8 and 2:0 change.
     *
     * @param fir FIR length 128, 256, 512 or 1024
     * @param iir IIR code 0–7
     */
    fun setFilters(fir: Int, iir: Int) {
        val code = requireNotNull(FIR_CODES[fir]) { "fir must be 128, 256, 512 or 1024" }
        require(iir in 0..7) { "iir must be 0..7" }
        writeEeprom(EE_CONFIG1, (getConfig() and 0x0707.inv() and 0xFFFF) or (code shl 8) or iir)
    }

    /**
     * Set the amplifier gain; only CONFIG1 bits 13:11 change.
     *
     * @param code gain code 0–7
     */
    fun setGain(code: Int) {
        require(code in 0..7) { "code must be 0..7" }
        writeEeprom(EE_CONFIG1, (getConfig() and 0x3800.inv() and 0xFFFF) or (code shl 11))
    }

    /**
     * Read the SMBus slave address (EEPROM 0x0E bits 6:0).
     *
     * @return 7-bit address
     */
    fun getAddress(): Int = readEeprom(EE_ADDRESS) and 0x7F

    /**
     * Write a new slave address; the MSB of the word is kept. Used after the
     * next power cycle; this driver keeps the current address.
     *
     * @param newAddress 7-bit address 0x01–0x7F
     */
    fun setAddress(newAddress: Int) {
        require(newAddress in 0x01..0x7F) { "address must be 0x01..0x7F" }
        writeEeprom(EE_ADDRESS, (readEeprom(EE_ADDRESS) and 0xFF00) or newAddress)
    }

    /**
     * Read the object temperature range TOMIN/TOMAX (PWM scaling).
     *
     * @return (toMinC, toMaxC) in °C
     */
    fun getRange(): Pair<Double, Double> =
        Pair(readEeprom(EE_TOMIN) / 100.0 - 273.15, readEeprom(EE_TOMAX) / 100.0 - 273.15)

    /**
     * Write the object temperature range as `100 × (T + 273.15)`.
     *
     * @param toMinC lower limit in °C
     * @param toMaxC upper limit in °C
     */
    fun setRange(toMinC: Double, toMaxC: Double) {
        val lo = Math.round((toMinC + 273.15) * 100)
        val hi = Math.round((toMaxC + 273.15) * 100)
        require(lo in 0..hi && hi <= 0xFFFF) { "invalid temperature range" }
        writeEeprom(EE_TOMIN, lo.toInt())
        writeEeprom(EE_TOMAX, hi.toInt())
    }

    /**
     * Read the flags word (command 0xF0): [FLAG_EEBUSY], [FLAG_EE_DEAD], [FLAG_INIT].
     *
     * @return flags
     */
    fun readFlags(): Int = readWord(CMD_FLAGS)

    /**
     * Read the 64-bit device ID from EEPROM 0x1C–0x1F (ID_0 lowest).
     *
     * @return ID
     */
    fun readId(): Long {
        var id = 0L
        for (i in 0 until 4) id = id or (readEeprom(EE_ID + i).toLong() shl (16 * i))
        return id
    }

    /**
     * Enter sleep mode (command 0xFF + PEC, about 2.5 µA). Only [wake] or a
     * power cycle brings the chip back.
     */
    fun sleep() {
        connection.write(byteArrayOf(CMD_SLEEP.toByte(), crc8(busAddress shl 1, CMD_SLEEP).toByte()))
    }

    /**
     * Leave sleep mode: pull SDA low for 40 ms through the wake pin, then
     * wait 250 ms for valid data.
     *
     * @throws IOException if no wake pin was given
     */
    fun wake() {
        val pin = wakePin ?: throw IOException("MLX90614 wake needs a wake pin (or a power cycle)")
        pin.set(false)
        sleepMs(wakeLowMs)
        pin.set(true)
        sleepMs(wakeValidMs)
    }
}
