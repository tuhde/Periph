package it.uhde.periph.chips.temperature

import groovy.transform.CompileStatic
import it.uhde.periph.connection.RegisterConnection

import java.io.IOException

/**
 * MLX90632 far-infrared thermometer (Melexis) — full interface.
 *
 * <p>Extends {@link Mlx90632Minimal} with single temperatures, raw RAM, status flags, emissivity,
 * operating mode, step measurements, measurement type, refresh rate (EEPROM), IDs, reset and raw
 * registers.
 */
@CompileStatic
class Mlx90632Full extends Mlx90632Minimal {

    /** Operating mode ({@code REG_CONTROL} bits 2:1). */
    public enum Mode {
        /** Halt (EEPROM operations). */
        HALT,
        /** Sleeping step mode. */
        SLEEP_STEP,
        /** Step mode. */
        STEP,
        /** Continuous mode (default). */
        CONTINUOUS
    }

    /**
     * Creates the driver; no bus access.
     *
     * @param connection register connection (two register-address bytes) bound to 0x3A or 0x3B
     */
    public Mlx90632Full(RegisterConnection connection) {
        super(connection)
    }

    /**
     * Reads the object temperature (reads the full RAM set).
     *
     * @return object temperature in °C
     * @throws IOException on a bus error or timeout
     */
    public synchronized double readObject() throws IOException {
        return read()[0]
    }

    /**
     * Reads the sensor (ambient) temperature (reads the full RAM set).
     *
     * @return ambient temperature in °C
     * @throws IOException on a bus error or timeout
     */
    public synchronized double readAmbient() throws IOException {
        return read()[1]
    }

    /**
     * Reads the current RAM words without waiting for new data.
     *
     * @return RAM_4–RAM_9 (medical/standard) or RAM_52–RAM_60 (extended range), signed
     * @throws IOException on a bus error
     */
    public synchronized int[] readRaw() throws IOException {
        return ram()
    }

    /**
     * Reports {@code REG_STATUS.new_data}.
     *
     * @return true when new data is ready
     * @throws IOException on a bus error
     */
    public synchronized boolean newData() throws IOException {
        return (readWord(REG_STATUS) & STAT_NEW_DATA) != 0
    }

    /**
     * Clears {@code REG_STATUS.new_data} (read-modify-write).
     *
     * @throws IOException on a bus error
     */
    public synchronized void clearNewData() throws IOException {
        clearNewDataInternal()
    }

    /**
     * Reads {@code REG_STATUS[6:2]}, the table position of the latest measurement.
     *
     * @return cycle position (1 or 2 for the medical/standard table)
     * @throws IOException on a bus error
     */
    public synchronized int cyclePosition() throws IOException {
        return (readWord(REG_STATUS) >> 2) & 0x1F
    }

    /**
     * Sets the driver-side emissivity used in the object formula (not stored in the chip).
     *
     * @param epsilon emissivity, 0.1d–1.0d
     * @throws IllegalArgumentException if out of range
     */
    public synchronized void setEmissivity(double epsilon) {
        if (!(epsilon >= 0.1d && epsilon <= 1.0d)) throw new IllegalArgumentException("emissivity must be 0.1d-1.0d")
        this.@emissivity = epsilon
    }

    /**
     * Returns the emissivity used in the object formula.
     *
     * @return emissivity, 0.1d–1.0d
     */
    public synchronized double getEmissivity() {
        return this.@emissivity
    }

    /**
     * Sets {@code REG_CONTROL.mode}.
     *
     * @param mode operating mode
     * @throws IOException on a bus error
     */
    public synchronized void setMode(Mode mode) throws IOException {
        int c = readWord(REG_CONTROL)
        writeWord(REG_CONTROL, (c & ~CTRL_MODE) | (mode.ordinal() << 1))
    }

    /**
     * Runs a measurement in a step mode: two {@code soc} triggers, each awaited through
     * {@code new_data}.
     *
     * @return {objectC, ambientC} in °C
     * @throws Mlx90632Exception if no new data arrives within 7 s
     * @throws IOException on a bus error
     */
    public synchronized double[] measureOnce() throws IOException {
        int[] set = null
        for (int i = 0; i < 2; i++) {
            clearNewDataInternal()
            writeWord(REG_CONTROL, readWord(REG_CONTROL) | CTRL_SOC)
            set = acquire()
        }
        return compute(set)
    }

    /**
     * Switches between the medical/standard and the extended-range measurement: addressed reset,
     * halt with the new {@code meas_select}, then the previous mode is restored. Extended range
     * exists only on the medical version; lasts until the next reset.
     *
     * @param extendedRange true for the extended range
     * @throws IOException on a bus error
     */
    public synchronized void setMeasurementType(boolean extendedRange) throws IOException {
        int mode = readWord(REG_CONTROL) & CTRL_MODE
        writeWord(REG_I2C_CMD, CMD_RESET)
        delayMs(1)
        initDevice()
        int meas = extendedRange ? MEAS_EXTENDED : 0
        writeWord(REG_CONTROL, (readWord(REG_CONTROL) & ~(CTRL_MODE | CTRL_MEAS)) | (meas << 4))
        writeWord(REG_CONTROL, (readWord(REG_CONTROL) & ~CTRL_MODE) | mode)
        extended = extendedRange
    }

    private void writeEeprom(int address, int value) throws IOException {
        for (int v : ([0x0000, value] as int[])) {
            writeWord(REG_I2C_CMD, CMD_EE_UNLOCK)
            writeWord(address, v)
            waitEeprom()
        }
    }

    /**
     * Writes the medical/standard refresh rate to {@code EE_MEAS_1}/{@code EE_MEAS_2} (EEPROM).
     * Words already holding the rate are not rewritten; the device is halted during the
     * erase/write and its mode restored.
     *
     * @param hertz            0.5d, 1, 2, 4, 8, 16, 32 or 64
     * @param allowEepromWrite must be true; guards against accidental EEPROM writes
     * @throws IllegalArgumentException if the rate is not supported
     * @throws IllegalStateException    if {@code allowEepromWrite} is false
     * @throws IOException              on a bus error or EEPROM timeout
     */
    public synchronized void setRefreshRate(double hertz, boolean allowEepromWrite) throws IOException {
        int code = -1
        for (int c = 0; c < 8; c++) if (Math.abs(0.5d * (1 << c) - hertz) < 1e-6d) code = c
        if (code < 0) throw new IllegalArgumentException("refresh rate must be 0.5d, 1, 2, 4, 8, 16, 32 or 64 Hz")
        if (!allowEepromWrite) throw new IllegalStateException("setRefreshRate writes the EEPROM; pass allowEepromWrite = true")
        int control = readWord(REG_CONTROL)
        writeWord(REG_CONTROL, control & ~CTRL_MODE)
        try {
            for (int address : ([EE_MEAS_1, EE_MEAS_2] as int[])) {
                int old = readWord(address)
                int nv = (old & ~REFRESH_MASK) | (code << 8)
                if (nv != old) writeEeprom(address, nv)
            }
        } finally {
            writeWord(REG_CONTROL, control)
        }
    }

    /**
     * Reads the medical/standard refresh rate from {@code EE_MEAS_1}.
     *
     * @return refresh rate in Hz (0.5d–64)
     * @throws IOException on a bus error
     */
    public synchronized double getRefreshRate() throws IOException {
        return 0.5d * (1 << ((readWord(EE_MEAS_1) & REFRESH_MASK) >> 8))
    }

    /**
     * Reads {@code EE_PRODUCT_CODE} (sensor version and field of view).
     *
     * @return product code (16 bit)
     * @throws IOException on a bus error
     */
    public synchronized int productCode() throws IOException {
        return readWord(EE_PRODUCT_CODE)
    }

    /**
     * Reads the unique chip ID.
     *
     * @return {id0, id1, id2}, three 16-bit words
     * @throws IOException on a bus error
     */
    public synchronized int[] chipId() throws IOException {
        return readWords(EE_ID0, 3)
    }

    /**
     * Addressed reset ({@code 0x3005} ← {@code 0x0006}), wait, then re-initialise; mode and
     * measurement type return to their EEPROM defaults.
     *
     * @throws IOException on a bus error or EEPROM timeout
     */
    public synchronized void softReset() throws IOException {
        writeWord(REG_I2C_CMD, CMD_RESET)
        delayMs(1)
        initDevice()
    }

    /**
     * Reads a raw 16-bit word (diagnostics).
     *
     * @param address 16-bit register address
     * @return register value (unsigned 16 bit)
     * @throws IOException on a bus error
     */
    public synchronized int readRegister(int address) throws IOException {
        return readWord(address)
    }

    /**
     * Writes a raw 16-bit word (diagnostics); the EEPROM region 0x2400–0x24FF is refused.
     *
     * @param address 16-bit register address
     * @param value   16-bit value
     * @throws IllegalArgumentException if the address is in the EEPROM region or the value is not 16 bit
     * @throws IOException              on a bus error
     */
    public synchronized void writeRegister(int address, int value) throws IOException {
        if (address >= EE_FIRST && address <= EE_LAST) {
            throw new IllegalArgumentException("writeRegister refuses the EEPROM region 0x2400-0x24FF")
        }
        if (value < 0 || value > 0xFFFF) throw new IllegalArgumentException("value must be 0-0xFFFF")
        writeWord(address, value)
    }
}
