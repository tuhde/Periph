package it.uhde.periph.chips.temperature

import it.uhde.periph.connection.RegisterConnection

/**
 * MLX90640 32 × 24 far-infrared thermal array (Melexis) — full interface.
 *
 * Extends [Mlx90640Minimal] with subpages, single pixels, raw RAM, new_data
 * handling, refresh rate, resolution, reading pattern, subpage mode,
 * emissivity, reflected temperature, step mode, bad pixels, the I²C address
 * (EEPROM) and raw registers.
 *
 * @param connection register connection (two register-address bytes), default address 0x33
 */
open class Mlx90640Full(connection: RegisterConnection) : Mlx90640Minimal(connection) {

    /** Subpage selection (control register 1 bits 6:3 and 0). */
    enum class SubpageMode {
        /** Toggle between subpage 0 and 1 (default). */
        ALTERNATE,
        /** Repeat subpage 0 only. */
        SUBPAGE0,
        /** Repeat subpage 1 only. */
        SUBPAGE1,
    }

    /**
     * One subpage.
     *
     * @property subpage subpage number, 0 or 1
     * @property values 768 temperatures in °C; pixels of the other subpage are NaN
     */
    class Subpage(val subpage: Int, val values: DoubleArray)

    /**
     * Reads and computes one subpage.
     *
     * @throws Mlx90640Exception if no subpage arrives within three refresh periods
     */
    @Synchronized
    fun readSubpage(): Subpage {
        val values = DoubleArray(PIXELS) { Double.NaN }
        val (subpage, ram, control) = acquire()
        compute(subpage, ram, control, values)
        return Subpage(subpage, values)
    }

    /**
     * Returns one pixel of the latest frame (reads a frame if none was read yet).
     *
     * @param row row 0–23
     * @param column column 0–31
     * @return pixel temperature in °C (NaN for a failed pixel)
     * @throws IllegalArgumentException if row or column is out of range
     */
    @Synchronized
    fun readPixel(row: Int, column: Int): Double {
        require(row in 0 until ROWS && column in 0 until COLUMNS) { "row must be 0-23 and column 0-31" }
        val f = frame ?: run { readFrame(); frame!! }
        return f[row * COLUMNS + column]
    }

    /**
     * Reads the RAM block 0x0400–0x073F without waiting for new data.
     *
     * @return 832 signed 16-bit words
     */
    @Synchronized
    fun readRaw(): IntArray = readRam()

    /** Reports new_data in the status register: true when a new subpage is available. */
    @Synchronized
    fun dataReady(): Boolean = readWord(REG_STATUS) and STAT_NEW_DATA != 0

    /** Clears new_data in the status register. */
    @Synchronized
    fun clearDataReady() = clearNewData()

    private fun updateControl(mask: Int, value: Int) {
        writeWord(REG_CONTROL1, (readWord(REG_CONTROL1) and mask.inv() and 0xFFFF) or value)
    }

    /**
     * Sets the subpage refresh rate (control register 1 bits 9:7, not the EEPROM).
     *
     * @param hertz 0.5, 1, 2, 4, 8, 16, 32 or 64
     * @throws IllegalArgumentException if the rate is not supported
     */
    @Synchronized
    fun setRefreshRate(hertz: Double) {
        val code = (0 until 8).firstOrNull { Math.abs(0.5 * (1 shl it) - hertz) < 1e-6 }
            ?: throw IllegalArgumentException("refresh rate must be 0.5, 1, 2, 4, 8, 16, 32 or 64 Hz")
        updateControl(CTRL_RATE_MASK, code shl 7)
    }

    /** Reads the subpage refresh rate in Hz (0.5–64). */
    @Synchronized
    fun getRefreshRate(): Double = 0.5 * (1 shl ((readWord(REG_CONTROL1) and CTRL_RATE_MASK) shr 7))

    /**
     * Sets the ADC resolution; the driver corrects for it in the calculation.
     *
     * @param bits 16, 17, 18 or 19
     * @throws IllegalArgumentException if bits is outside 16–19
     */
    @Synchronized
    fun setResolution(bits: Int) {
        require(bits in 16..19) { "resolution must be 16-19 bits" }
        updateControl(CTRL_RES_MASK, (bits - 16) shl 10)
    }

    /** Reads the ADC resolution in bits (16–19). */
    @Synchronized
    fun getResolution(): Int = 16 + ((readWord(REG_CONTROL1) and CTRL_RES_MASK) shr 10)

    /**
     * Selects the reading pattern.
     *
     * @param chess true for the chess pattern (factory calibration), false for
     *              the interleaved mode (offset correction applied, lower accuracy)
     */
    @Synchronized
    fun setChessMode(chess: Boolean) = updateControl(CTRL_CHESS, if (chess) CTRL_CHESS else 0)

    /**
     * Selects alternating subpages or a repeated single subpage.
     *
     * @param mode subpage mode
     */
    @Synchronized
    fun setSubpageMode(mode: SubpageMode) {
        val value = when (mode) {
            SubpageMode.ALTERNATE -> CTRL_SUBPAGES
            SubpageMode.SUBPAGE0 -> CTRL_SUBPAGES or CTRL_REPEAT
            SubpageMode.SUBPAGE1 -> CTRL_SUBPAGES or CTRL_REPEAT or (1 shl 4)
        }
        updateControl(CTRL_SUBPAGES or CTRL_REPEAT or CTRL_SELECT_MASK, value)
    }

    /**
     * Sets the emissivity used in the calculation (driver-side).
     *
     * @param epsilon emissivity, 0.1–1.0
     * @throws IllegalArgumentException if out of range
     */
    @Synchronized
    fun setEmissivity(epsilon: Double) {
        require(epsilon in 0.1..1.0) { "emissivity must be 0.1-1.0" }
        emissivity = epsilon
    }

    /** Returns the emissivity used in the calculation (0.1–1.0). */
    @Synchronized
    fun getEmissivity(): Double = emissivity

    /**
     * Sets the reflected temperature Tr.
     *
     * @param celsius Tr in °C, or null for Ta − 8 °C (the default)
     */
    @Synchronized
    fun setReflectedTemperature(celsius: Double?) {
        tr = celsius
    }

    /** Starts a measurement in step mode (sets start_of_measurement). */
    @Synchronized
    fun stepMeasurement() {
        writeWord(REG_STATUS, (readWord(REG_STATUS) or STAT_START) and STAT_NEW_DATA.inv() and 0xFFFF)
    }

    /**
     * Lists the failed (EEPROM word 0x0000) and outlier pixels.
     *
     * @return frame indices (row * 32 + column, 0–767)
     */
    @Synchronized
    fun badPixels(): List<Int> = (0 until PIXELS).filter { isBad(it) }

    /**
     * Replaces failed and outlier pixels in [readFrame] by the mean of their
     * valid horizontal and vertical neighbours.
     *
     * @param on true to enable (default off)
     */
    @Synchronized
    fun correctBadPixels(on: Boolean) {
        correct = on
    }

    /**
     * Programs a new I²C address into EEPROM 0x240F (effective after a power
     * cycle): erase (0x0000), wait 5 ms, write, wait 5 ms. The EEPROM allows
     * about 10 write cycles.
     *
     * @param address new 7-bit address, 0x01–0x7F
     * @param allowEepromWrite must be true; guards against accidental EEPROM writes
     * @throws IllegalArgumentException if the address is out of range
     * @throws IllegalStateException if [allowEepromWrite] is false
     */
    @Synchronized
    fun setI2cAddress(address: Int, allowEepromWrite: Boolean = false) {
        require(address in 0x01..0x7F) { "address must be 0x01-0x7F" }
        check(allowEepromWrite) { "setI2cAddress writes the EEPROM; pass allowEepromWrite = true" }
        val old = readWord(EE_I2C_ADDRESS)
        writeWord(EE_I2C_ADDRESS, 0x0000)
        sleeper(EEPROM_WRITE_MS)
        writeWord(EE_I2C_ADDRESS, (old and 0xFF00) or address)
        sleeper(EEPROM_WRITE_MS)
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
     * Writes a raw 16-bit word (diagnostics); the EEPROM region 0x2400–0x273F is refused.
     *
     * @param address 16-bit register address
     * @param value 16-bit value
     * @throws IllegalArgumentException if the address is in the EEPROM region or the value is not 16 bit
     */
    @Synchronized
    fun writeRegister(address: Int, value: Int) {
        require(address !in EE_BASE..EE_LAST) { "writeRegister refuses the EEPROM region 0x2400-0x273F" }
        require(value in 0..0xFFFF) { "value must be 0-0xFFFF" }
        writeWord(address, value)
    }
}
