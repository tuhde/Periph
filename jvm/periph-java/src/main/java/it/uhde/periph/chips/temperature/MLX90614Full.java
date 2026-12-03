package it.uhde.periph.chips.temperature;

import it.uhde.periph.connection.OutputPin;
import it.uhde.periph.connection.RegisterConnection;

import java.io.IOException;

/**
 * MLX90614 full interface — extends {@link MLX90614Minimal} with ambient and second-zone
 * temperatures, raw IR data, RAM/EEPROM access, emissivity, filters, gain, slave address, PWM
 * range, flags, device ID, sleep and wake.
 *
 * <p>EEPROM changes take effect after the next power cycle.
 */
public class MLX90614Full extends MLX90614Minimal {

    /** Flags bit 7: EEPROM write/erase in progress. */
    public static final int FLAG_EEBUSY = 0x80;
    /** Flags bit 5: EEPROM double error. */
    public static final int FLAG_EE_DEAD = 0x20;
    /** Flags bit 4: POR initialization complete. */
    public static final int FLAG_INIT = 0x10;

    private static final int EE_TOMAX = 0x00;
    private static final int EE_TOMIN = 0x01;
    private static final int EE_EMISSIVITY = 0x04;
    private static final int EE_CONFIG1 = 0x05;
    private static final int EE_ADDRESS = 0x0E;
    private static final int EE_ID = 0x1C;
    private static final int CONFIG_DUAL = 0x0040;

    /** EEPROM erase/write wait in ms; package-private so unit tests can shorten it. */
    static long eepromWaitMs = 10;
    /** Wake pulse low time and wait for valid data in ms; package-private for unit tests. */
    static long wakeLowMs = 40, wakeValidMs = 250;

    private final OutputPin wakePin;

    /**
     * Construct the driver for the default address 0x5A without a wake pin (no bus access).
     *
     * @param connection I²C register connection bound to the device
     */
    public MLX90614Full(RegisterConnection connection) {
        this(connection, DEFAULT_ADDRESS, null);
    }

    /**
     * Construct the driver (no bus access).
     *
     * @param connection I²C register connection bound to the device
     * @param address    7-bit slave address the connection uses
     * @param wakePin    output wired to SDA, used by {@link #wake()}; {@code null} if none
     */
    public MLX90614Full(RegisterConnection connection, int address, OutputPin wakePin) {
        super(connection, address);
        this.wakePin = wakePin;
    }

    private static void sleepMs(long ms) throws IOException {
        if (ms <= 0) return;
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("interrupted", e);
        }
    }

    /**
     * Read the ambient (die) temperature ({@code TA}).
     *
     * @return temperature in °C
     * @throws IOException on bus error, PEC mismatch or set error flag
     */
    public double readAmbientTemperature() throws IOException {
        return readTemperature(RAM_TA);
    }

    /**
     * Read the object temperature of IR zone 2 ({@code TOBJ2}, dual-zone parts).
     *
     * @return temperature in °C
     * @throws IOException on single-zone parts (CONFIG1 bit 6 clear) or a read error
     */
    public double readObject2Temperature() throws IOException {
        if ((getConfig() & CONFIG_DUAL) == 0) throw new IOException("MLX90614 is a single-zone part");
        return readTemperature(RAM_TOBJ2);
    }

    /**
     * Read the raw data of an IR channel, sign-magnitude decoded.
     *
     * @param channel 1 or 2
     * @return signed raw value
     * @throws IOException on bus error or PEC mismatch
     */
    public int readRawIr(int channel) throws IOException {
        if (channel != 1 && channel != 2) throw new IllegalArgumentException("channel must be 1 or 2");
        int w = readWord(CMD_RAM | (channel == 1 ? 0x04 : 0x05));
        return (w & 0x8000) != 0 ? -(w & 0x7FFF) : w;
    }

    /**
     * Read one 16-bit RAM word.
     *
     * @param address RAM address 0x00–0x1F
     * @return word value
     * @throws IOException on bus error or PEC mismatch
     */
    public int readRam(int address) throws IOException {
        if (address < 0 || address > 0x1F) throw new IllegalArgumentException("address must be 0x00..0x1F");
        return readWord(CMD_RAM | address);
    }

    /**
     * Read one 16-bit EEPROM word.
     *
     * @param address EEPROM address 0x00–0x1F
     * @return word value
     * @throws IOException on bus error or PEC mismatch
     */
    public int readEeprom(int address) throws IOException {
        if (address < 0 || address > 0x1F) throw new IllegalArgumentException("address must be 0x00..0x1F");
        return readWord(CMD_EEPROM | address);
    }

    /**
     * Write one EEPROM word: erase, wait 10&nbsp;ms, verify, write, wait 10&nbsp;ms, verify.
     * Refuses {@code 0x0F}, {@code 0x19} (factory calibration) and {@code 0x1C}–{@code 0x1F}
     * (device ID). Effective after the next power cycle.
     *
     * @param address EEPROM address 0x00–0x1F
     * @param value   word value 0–65535
     * @throws IOException on bus error or a read-back mismatch
     */
    public void writeEeprom(int address, int value) throws IOException {
        if (address < 0 || address > 0x1F || address == 0x0F || address == 0x19 || address >= 0x1C) {
            throw new IllegalArgumentException("EEPROM address not writable");
        }
        if (value < 0 || value > 0xFFFF) throw new IllegalArgumentException("value must be 0..65535");
        int command = CMD_EEPROM | address;
        for (int v : new int[]{0x0000, value}) {
            writeWord(command, v);
            sleepMs(eepromWaitMs);
            if (readWord(command) != v) throw new IOException("MLX90614 EEPROM read-back mismatch");
        }
    }

    /**
     * Read the emissivity (EEPROM 0x04 / 65535).
     *
     * @return emissivity 0.0–1.0
     * @throws IOException on bus error or PEC mismatch
     */
    public double getEmissivity() throws IOException {
        return readEeprom(EE_EMISSIVITY) / 65535.0;
    }

    /**
     * Write the emissivity as {@code round(65535 × ε)}.
     *
     * @param epsilon emissivity 0.1–1.0
     * @throws IOException on bus error or a read-back mismatch
     */
    public void setEmissivity(double epsilon) throws IOException {
        if (!(epsilon >= 0.1 && epsilon <= 1.0)) throw new IllegalArgumentException("epsilon must be 0.1..1.0");
        writeEeprom(EE_EMISSIVITY, (int) Math.round(65535 * epsilon));
    }

    /**
     * Read CONFIG1 (EEPROM 0x05).
     *
     * @return CONFIG1 word
     * @throws IOException on bus error or PEC mismatch
     */
    public int getConfig() throws IOException {
        return readEeprom(EE_CONFIG1);
    }

    /**
     * Set the FIR and IIR filters; only CONFIG1 bits 10:8 and 2:0 change.
     *
     * @param fir FIR length 128, 256, 512 or 1024
     * @param iir IIR code 0–7
     * @throws IOException on bus error or a read-back mismatch
     */
    public void setFilters(int fir, int iir) throws IOException {
        int code;
        switch (fir) {
            case 128: code = 4; break;
            case 256: code = 5; break;
            case 512: code = 6; break;
            case 1024: code = 7; break;
            default: throw new IllegalArgumentException("fir must be 128, 256, 512 or 1024");
        }
        if (iir < 0 || iir > 7) throw new IllegalArgumentException("iir must be 0..7");
        writeEeprom(EE_CONFIG1, (getConfig() & ~0x0707 & 0xFFFF) | (code << 8) | iir);
    }

    /**
     * Set the amplifier gain; only CONFIG1 bits 13:11 change.
     *
     * @param code gain code 0–7
     * @throws IOException on bus error or a read-back mismatch
     */
    public void setGain(int code) throws IOException {
        if (code < 0 || code > 7) throw new IllegalArgumentException("code must be 0..7");
        writeEeprom(EE_CONFIG1, (getConfig() & ~0x3800 & 0xFFFF) | (code << 11));
    }

    /**
     * Read the SMBus slave address (EEPROM 0x0E bits 6:0).
     *
     * @return 7-bit address
     * @throws IOException on bus error or PEC mismatch
     */
    public int getAddress() throws IOException {
        return readEeprom(EE_ADDRESS) & 0x7F;
    }

    /**
     * Write a new slave address; the MSB of the word is kept. Used after the next power cycle;
     * this driver keeps the current address.
     *
     * @param newAddress 7-bit address 0x01–0x7F
     * @throws IOException on bus error or a read-back mismatch
     */
    public void setAddress(int newAddress) throws IOException {
        if (newAddress < 0x01 || newAddress > 0x7F) throw new IllegalArgumentException("address must be 0x01..0x7F");
        writeEeprom(EE_ADDRESS, (readEeprom(EE_ADDRESS) & 0xFF00) | newAddress);
    }

    /**
     * Read the object temperature range TOMIN/TOMAX (PWM scaling).
     *
     * @return {@code {toMinC, toMaxC}} in °C
     * @throws IOException on bus error or PEC mismatch
     */
    public double[] getRange() throws IOException {
        double lo = readEeprom(EE_TOMIN) / 100.0 - 273.15;
        double hi = readEeprom(EE_TOMAX) / 100.0 - 273.15;
        return new double[]{lo, hi};
    }

    /**
     * Write the object temperature range as {@code 100 × (T + 273.15)}.
     *
     * @param toMinC lower limit in °C
     * @param toMaxC upper limit in °C
     * @throws IOException on bus error or a read-back mismatch
     */
    public void setRange(double toMinC, double toMaxC) throws IOException {
        long lo = Math.round((toMinC + 273.15) * 100);
        long hi = Math.round((toMaxC + 273.15) * 100);
        if (!(lo >= 0 && lo <= hi && hi <= 0xFFFF)) throw new IllegalArgumentException("invalid temperature range");
        writeEeprom(EE_TOMIN, (int) lo);
        writeEeprom(EE_TOMAX, (int) hi);
    }

    /**
     * Read the flags word (command 0xF0): {@link #FLAG_EEBUSY}, {@link #FLAG_EE_DEAD},
     * {@link #FLAG_INIT}.
     *
     * @return flags
     * @throws IOException on bus error or PEC mismatch
     */
    public int readFlags() throws IOException {
        return readWord(CMD_FLAGS);
    }

    /**
     * Read the 64-bit device ID from EEPROM 0x1C–0x1F (ID_0 lowest).
     *
     * @return ID
     * @throws IOException on bus error or PEC mismatch
     */
    public long readId() throws IOException {
        long id = 0;
        for (int i = 0; i < 4; i++) id |= ((long) readEeprom(EE_ID + i)) << (16 * i);
        return id;
    }

    /**
     * Enter sleep mode (command 0xFF + PEC, about 2.5&nbsp;µA). Only {@link #wake()} or a power
     * cycle brings the chip back.
     *
     * @throws IOException on bus error
     */
    public void sleep() throws IOException {
        connection.write(new byte[]{(byte) CMD_SLEEP, (byte) crc8(address << 1, CMD_SLEEP)});
    }

    /**
     * Leave sleep mode: pull SDA low for 40&nbsp;ms through the wake pin, then wait 250&nbsp;ms
     * for valid data.
     *
     * @throws IOException if no wake pin was given
     */
    public void wake() throws IOException {
        if (wakePin == null) throw new IOException("MLX90614 wake needs a wake pin (or a power cycle)");
        wakePin.set(false);
        sleepMs(wakeLowMs);
        wakePin.set(true);
        sleepMs(wakeValidMs);
    }
}
