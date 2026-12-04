package it.uhde.periph.chips.temperature

import it.uhde.periph.connection.RegisterConnection

/**
 * MLX90632 far-infrared thermometer (Melexis) — full interface.
 *
 * Extends [Mlx90632Minimal] with single temperatures, raw RAM, status flags,
 * emissivity, operating mode, step measurements, measurement type, refresh
 * rate (EEPROM), IDs, reset and raw registers.
 *
 * @param connection register connection (two register-address bytes) bound to 0x3A or 0x3B
 */
open class Mlx90632Full(connection: RegisterConnection) : Mlx90632Minimal(connection) {

    /** Operating mode (`REG_CONTROL` bits 2:1). */
    enum class Mode {
        /** Halt (EEPROM operations). */
        HALT,
        /** Sleeping step mode. */
        SLEEP_STEP,
        /** Step mode. */
        STEP,
        /** Continuous mode (default). */
        CONTINUOUS,
    }

    /** Reads the object temperature in °C (reads the full RAM set). */
    @Synchronized
    fun readObject(): Double = read()[0]

    /** Reads the sensor (ambient) temperature in °C (reads the full RAM set). */
    @Synchronized
    fun readAmbient(): Double = read()[1]

    /**
     * Reads the current RAM words without waiting for new data.
     *
     * @return RAM_4–RAM_9 (medical/standard) or RAM_52–RAM_60 (extended range), signed
     */
    @Synchronized
    fun readRaw(): IntArray = ram()

    /** Reports `REG_STATUS.new_data`: true when new data is ready. */
    @Synchronized
    fun newData(): Boolean = readWord(REG_STATUS) and STAT_NEW_DATA != 0

    /** Clears `REG_STATUS.new_data` (read-modify-write). */
    @Synchronized
    fun clearNewData() = clearNewDataInternal()

    /** Reads `REG_STATUS[6:2]`, the table position of the latest measurement (1 or 2). */
    @Synchronized
    fun cyclePosition(): Int = (readWord(REG_STATUS) shr 2) and 0x1F

    /**
     * Sets the driver-side emissivity used in the object formula (not stored in the chip).
     *
     * @param epsilon emissivity, 0.1–1.0
     * @throws IllegalArgumentException if out of range
     */
    @Synchronized
    fun setEmissivity(epsilon: Double) {
        require(epsilon in 0.1..1.0) { "emissivity must be 0.1-1.0" }
        emissivity = epsilon
    }

    /** Returns the emissivity used in the object formula (0.1–1.0). */
    @Synchronized
    fun getEmissivity(): Double = emissivity

    /**
     * Sets `REG_CONTROL.mode`.
     *
     * @param mode operating mode
     */
    @Synchronized
    fun setMode(mode: Mode) {
        writeWord(REG_CONTROL, (readWord(REG_CONTROL) and CTRL_MODE.inv()) or (mode.ordinal shl 1))
    }

    /**
     * Runs a measurement in a step mode: two `soc` triggers, each awaited through `new_data`.
     *
     * @return {objectC, ambientC} in °C
     * @throws Mlx90632Exception if no new data arrives within 7 s
     */
    @Synchronized
    fun measureOnce(): DoubleArray {
        var set: Pair<Int, IntArray>? = null
        repeat(2) {
            clearNewDataInternal()
            writeWord(REG_CONTROL, readWord(REG_CONTROL) or CTRL_SOC)
            set = acquire()
        }
        return compute(set!!)
    }

    /**
     * Switches between the medical/standard and the extended-range measurement:
     * addressed reset, halt with the new `meas_select`, then the previous mode is
     * restored. Extended range exists only on the medical version; lasts until the
     * next reset.
     *
     * @param extendedRange true for the extended range
     */
    @Synchronized
    fun setMeasurementType(extendedRange: Boolean) {
        val mode = readWord(REG_CONTROL) and CTRL_MODE
        writeWord(REG_I2C_CMD, CMD_RESET)
        sleeper(1)
        initDevice()
        val meas = if (extendedRange) MEAS_EXTENDED else 0
        writeWord(REG_CONTROL, (readWord(REG_CONTROL) and (CTRL_MODE or CTRL_MEAS).inv()) or (meas shl 4))
        writeWord(REG_CONTROL, (readWord(REG_CONTROL) and CTRL_MODE.inv()) or mode)
        extended = extendedRange
    }

    private fun writeEeprom(address: Int, value: Int) {
        for (v in intArrayOf(0x0000, value)) {
            writeWord(REG_I2C_CMD, CMD_EE_UNLOCK)
            writeWord(address, v)
            waitEeprom()
        }
    }

    /**
     * Writes the medical/standard refresh rate to `EE_MEAS_1`/`EE_MEAS_2` (EEPROM).
     * Words already holding the rate are not rewritten; the device is halted
     * during the erase/write and its mode restored.
     *
     * @param hertz 0.5, 1, 2, 4, 8, 16, 32 or 64
     * @param allowEepromWrite must be true; guards against accidental EEPROM writes
     * @throws IllegalArgumentException if the rate is not supported
     * @throws IllegalStateException if [allowEepromWrite] is false
     */
    @Synchronized
    @JvmOverloads
    fun setRefreshRate(hertz: Double, allowEepromWrite: Boolean = false) {
        val code = (0 until 8).lastOrNull { Math.abs(0.5 * (1 shl it) - hertz) < 1e-6 }
            ?: throw IllegalArgumentException("refresh rate must be 0.5, 1, 2, 4, 8, 16, 32 or 64 Hz")
        check(allowEepromWrite) { "setRefreshRate writes the EEPROM; pass allowEepromWrite = true" }
        val control = readWord(REG_CONTROL)
        writeWord(REG_CONTROL, control and CTRL_MODE.inv())
        try {
            for (address in intArrayOf(EE_MEAS_1, EE_MEAS_2)) {
                val old = readWord(address)
                val nv = (old and REFRESH_MASK.inv()) or (code shl 8)
                if (nv != old) writeEeprom(address, nv)
            }
        } finally {
            writeWord(REG_CONTROL, control)
        }
    }

    /** Reads the medical/standard refresh rate in Hz (0.5–64) from `EE_MEAS_1`. */
    @Synchronized
    fun getRefreshRate(): Double = 0.5 * (1 shl ((readWord(EE_MEAS_1) and REFRESH_MASK) shr 8))

    /** Reads `EE_PRODUCT_CODE` (sensor version and field of view). */
    @Synchronized
    fun productCode(): Int = readWord(EE_PRODUCT_CODE)

    /** Reads the unique chip ID {id0, id1, id2} (three 16-bit words). */
    @Synchronized
    fun chipId(): IntArray = readWords(EE_ID0, 3)

    /**
     * Addressed reset (`0x3005` ← `0x0006`), wait, then re-initialise; mode and
     * measurement type return to their EEPROM defaults.
     */
    @Synchronized
    fun softReset() {
        writeWord(REG_I2C_CMD, CMD_RESET)
        sleeper(1)
        initDevice()
    }

    /**
     * Reads a raw 16-bit word (diagnostics).
     *
     * @param address 16-bit register address
     * @return register value (unsigned 16 bit)
     */
    @Synchronized
    fun readRegister(address: Int): Int = readWord(address)

    /**
     * Writes a raw 16-bit word (diagnostics); the EEPROM region 0x2400–0x24FF is refused.
     *
     * @param address 16-bit register address
     * @param value 16-bit value
     * @throws IllegalArgumentException if the address is in the EEPROM region or the value is not 16 bit
     */
    @Synchronized
    fun writeRegister(address: Int, value: Int) {
        require(address !in EE_FIRST..EE_LAST) { "writeRegister refuses the EEPROM region 0x2400-0x24FF" }
        require(value in 0..0xFFFF) { "value must be 0-0xFFFF" }
        writeWord(address, value)
    }
}
