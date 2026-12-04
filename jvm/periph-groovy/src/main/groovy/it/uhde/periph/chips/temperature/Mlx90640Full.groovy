package it.uhde.periph.chips.temperature

import it.uhde.periph.connection.RegisterConnection

import java.io.IOException
import java.util.ArrayList
import groovy.transform.CompileStatic
import java.util.Arrays
import java.util.List

/**
 * MLX90640 32 × 24 far-infrared thermal array (Melexis) — full interface.
 *
 * <p>Extends {@link Mlx90640Minimal} with subpages, single pixels, raw RAM, new_data handling,
 * refresh rate, resolution, reading pattern, subpage mode, emissivity, reflected temperature,
 * step mode, bad pixels, the I²C address (EEPROM) and raw registers.
 */
@CompileStatic
class Mlx90640Full extends Mlx90640Minimal {

    /** Subpage selection (control register 1 bits 6:3 and 0). */
    public enum SubpageMode {
        /** Toggle between subpage 0 and 1 (default). */
        ALTERNATE,
        /** Repeat subpage 0 only. */
        SUBPAGE0,
        /** Repeat subpage 1 only. */
        SUBPAGE1
    }

    /** One subpage: its number and 768 temperatures of which only that subpage's pixels are valid. */
    public static final class Subpage {
        /** Subpage number, 0 or 1. */
        public final int subpage
        /** 768 temperatures in °C; pixels of the other subpage are NaN. */
        public final double[] values

        Subpage(int subpage, double[] values) {
            this.subpage = subpage
            this.values = values
        }
    }

    /**
     * Creates the driver; no bus access.
     *
     * @param connection register connection (two register-address bytes), default address 0x33
     */
    public Mlx90640Full(RegisterConnection connection) {
        super(connection)
    }

    /**
     * Reads and computes one subpage.
     *
     * @return the subpage number and its temperatures in °C
     * @throws Mlx90640Exception if no subpage arrives within three refresh periods
     * @throws IOException       on a bus error
     */
    public synchronized Subpage readSubpage() throws IOException {
        double[] values = new double[PIXELS]
        Arrays.fill(values, Double.NaN)
        int[][] ram = new int[1][0]
        int[] sc = acquire(ram)
        compute(sc[0], ram[0], sc[1], values)
        return new Subpage(sc[0], values)
    }

    /**
     * Returns one pixel of the latest frame (reads a frame if none was read yet).
     *
     * @param row    row 0–23
     * @param column column 0–31
     * @return pixel temperature in °C (NaN for a failed pixel)
     * @throws IllegalArgumentException if row or column is out of range
     * @throws IOException              on a bus error or timeout
     */
    public synchronized double readPixel(int row, int column) throws IOException {
        if (row < 0 || row >= ROWS || column < 0 || column >= COLUMNS) {
            throw new IllegalArgumentException("row must be 0-23 and column 0-31")
        }
        if (this.@frame == null) readFrame()
        return this.@frame[row * COLUMNS + column]
    }

    /**
     * Reads the RAM block 0x0400–0x073F without waiting for new data.
     *
     * @return 832 signed 16-bit words
     * @throws IOException on a bus error
     */
    public synchronized int[] readRaw() throws IOException {
        return readRam()
    }

    /**
     * Reports new_data in the status register.
     *
     * @return true when a new subpage is available
     * @throws IOException on a bus error
     */
    public synchronized boolean dataReady() throws IOException {
        return (readWord(REG_STATUS) & STAT_NEW_DATA) != 0
    }

    /**
     * Clears new_data in the status register.
     *
     * @throws IOException on a bus error
     */
    public synchronized void clearDataReady() throws IOException {
        clearNewData()
    }

    private void updateControl(int mask, int value) throws IOException {
        writeWord(REG_CONTROL1, (readWord(REG_CONTROL1) & ~mask & 0xFFFF) | value)
    }

    /**
     * Sets the subpage refresh rate (control register 1 bits 9:7, not the EEPROM).
     *
     * @param hertz 0.5, 1, 2, 4, 8, 16, 32 or 64
     * @throws IllegalArgumentException if the rate is not supported
     * @throws IOException              on a bus error
     */
    public synchronized void setRefreshRate(double hertz) throws IOException {
        for (int c = 0; c < 8; c++) {
            if (Math.abs(0.5d * (1 << c) - hertz) < 1e-6d) {
                updateControl(CTRL_RATE_MASK, c << 7)
                return
            }
        }
        throw new IllegalArgumentException("refresh rate must be 0.5, 1, 2, 4, 8, 16, 32 or 64 Hz")
    }

    /**
     * Reads the subpage refresh rate.
     *
     * @return refresh rate in Hz (0.5–64)
     * @throws IOException on a bus error
     */
    public synchronized double getRefreshRate() throws IOException {
        return 0.5d * (1 << ((readWord(REG_CONTROL1) & CTRL_RATE_MASK) >> 7))
    }

    /**
     * Sets the ADC resolution; the driver corrects for it in the calculation.
     *
     * @param bits 16, 17, 18 or 19
     * @throws IllegalArgumentException if bits is outside 16–19
     * @throws IOException              on a bus error
     */
    public synchronized void setResolution(int bits) throws IOException {
        if (bits < 16 || bits > 19) throw new IllegalArgumentException("resolution must be 16-19 bits")
        updateControl(CTRL_RES_MASK, (bits - 16) << 10)
    }

    /**
     * Reads the ADC resolution.
     *
     * @return resolution in bits (16–19)
     * @throws IOException on a bus error
     */
    public synchronized int getResolution() throws IOException {
        return 16 + ((readWord(REG_CONTROL1) & CTRL_RES_MASK) >> 10)
    }

    /**
     * Selects the reading pattern.
     *
     * @param chess true for the chess pattern (factory calibration), false for the interleaved
     *              mode (offset correction applied, lower accuracy)
     * @throws IOException on a bus error
     */
    public synchronized void setChessMode(boolean chess) throws IOException {
        updateControl(CTRL_CHESS, chess ? CTRL_CHESS : 0)
    }

    /**
     * Selects alternating subpages or a repeated single subpage.
     *
     * @param mode subpage mode
     * @throws IOException on a bus error
     */
    public synchronized void setSubpageMode(SubpageMode mode) throws IOException {
        int value = CTRL_SUBPAGES
        if (mode == SubpageMode.SUBPAGE0) value |= CTRL_REPEAT
        if (mode == SubpageMode.SUBPAGE1) value |= CTRL_REPEAT | (1 << 4)
        updateControl(CTRL_SUBPAGES | CTRL_REPEAT | CTRL_SELECT_MASK, value)
    }

    /**
     * Sets the emissivity used in the calculation (driver-side).
     *
     * @param epsilon emissivity, 0.1–1.0
     * @throws IllegalArgumentException if out of range
     */
    public synchronized void setEmissivity(double epsilon) {
        if (!(epsilon >= 0.1d && epsilon <= 1.0d)) throw new IllegalArgumentException("emissivity must be 0.1-1.0")
        this.@emissivity = epsilon
    }

    /**
     * Returns the emissivity used in the calculation.
     *
     * @return emissivity, 0.1–1.0
     */
    public synchronized double getEmissivity() {
        return this.@emissivity
    }

    /**
     * Sets the reflected temperature Tr.
     *
     * @param celsius Tr in °C, or null for Ta − 8 °C (the default)
     */
    public synchronized void setReflectedTemperature(Double celsius) {
        this.@tr = celsius
    }

    /**
     * Starts a measurement in step mode (sets start_of_measurement).
     *
     * @throws IOException on a bus error
     */
    public synchronized void stepMeasurement() throws IOException {
        writeWord(REG_STATUS, (readWord(REG_STATUS) | STAT_START) & ~STAT_NEW_DATA & 0xFFFF)
    }

    /**
     * Lists the failed (EEPROM word 0x0000) and outlier pixels.
     *
     * @return frame indices (row * 32 + column, 0–767)
     */
    public synchronized List<Integer> badPixels() {
        List<Integer> bad = new ArrayList<>()
        for (int p = 0; p < PIXELS; p++) if (isBad(p)) bad.add(p)
        return bad
    }

    /**
     * Replaces failed and outlier pixels in {@link #readFrame()} by the mean of their valid
     * horizontal and vertical neighbours.
     *
     * @param on true to enable (default off)
     */
    public synchronized void correctBadPixels(boolean on) {
        this.@correct = on
    }

    /**
     * Programs a new I²C address into EEPROM 0x240F (effective after a power cycle): erase
     * (0x0000), wait 5 ms, write, wait 5 ms. The EEPROM allows about 10 write cycles.
     *
     * @param address          new 7-bit address, 0x01–0x7F
     * @param allowEepromWrite must be true; guards against accidental EEPROM writes
     * @throws IllegalArgumentException if the address is out of range
     * @throws IllegalStateException    if allowEepromWrite is false
     * @throws IOException              on a bus error
     */
    public synchronized void setI2cAddress(int address, boolean allowEepromWrite) throws IOException {
        if (address < 0x01 || address > 0x7F) throw new IllegalArgumentException("address must be 0x01-0x7F")
        if (!allowEepromWrite) throw new IllegalStateException("setI2cAddress writes the EEPROM; pass allowEepromWrite = true")
        int old = readWord(EE_I2C_ADDRESS)
        writeWord(EE_I2C_ADDRESS, 0x0000)
        delayMs(EEPROM_WRITE_MS)
        writeWord(EE_I2C_ADDRESS, (old & 0xFF00) | address)
        delayMs(EEPROM_WRITE_MS)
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
     * Writes a raw 16-bit word (diagnostics); the EEPROM region 0x2400–0x273F is refused.
     *
     * @param address 16-bit register address
     * @param value   16-bit value
     * @throws IllegalArgumentException if the address is in the EEPROM region or the value is not 16 bit
     * @throws IOException              on a bus error
     */
    public synchronized void writeRegister(int address, int value) throws IOException {
        if (address >= EE_BASE && address <= EE_LAST) {
            throw new IllegalArgumentException("writeRegister refuses the EEPROM region 0x2400-0x273F")
        }
        if (value < 0 || value > 0xFFFF) throw new IllegalArgumentException("value must be 0-0xFFFF")
        writeWord(address, value)
    }
}
