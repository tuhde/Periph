package it.uhde.periph.chips.temperature;

import it.uhde.periph.connection.RegisterConnection;

import java.io.IOException;

/**
 * MLX90614 infra-red thermometer (Melexis) — minimal interface.
 *
 * <p>Object temperature −70…+380&nbsp;°C and ambient −40…+125&nbsp;°C with 0.02&nbsp;°C
 * resolution. Every transfer is an SMBus word with a PEC (CRC-8, polynomial {@code 0x07}):
 * read = {@code [SA+W][cmd][Sr][SA+R][LSB][MSB][PEC]}. The driver computes and verifies the PEC
 * itself, so it needs the 7-bit slave address the connection is bound to. Keep the bus at
 * 100&nbsp;kHz or less.
 *
 * <p>The constructor makes no bus access; the factory EEPROM settings (emissivity 1.0, filters,
 * SMBus mode) are used as they are.
 */
public class MLX90614Minimal {

    /** Factory-default 7-bit slave address. */
    public static final int DEFAULT_ADDRESS = 0x5A;

    protected static final int CMD_RAM = 0x00;
    protected static final int CMD_EEPROM = 0x20;
    protected static final int CMD_FLAGS = 0xF0;
    protected static final int CMD_SLEEP = 0xFF;
    protected static final int RAM_TA = 0x06;
    protected static final int RAM_TOBJ1 = 0x07;
    protected static final int RAM_TOBJ2 = 0x08;

    protected final RegisterConnection connection;
    protected final int address;

    /**
     * Construct the driver for the default address 0x5A (no bus access).
     *
     * @param connection I²C register connection bound to the device (1-byte register address)
     */
    public MLX90614Minimal(RegisterConnection connection) {
        this(connection, DEFAULT_ADDRESS);
    }

    /**
     * Construct the driver (no bus access).
     *
     * @param connection I²C register connection bound to the device (1-byte register address)
     * @param address    7-bit slave address the connection uses (for the PEC)
     */
    public MLX90614Minimal(RegisterConnection connection, int address) {
        this.connection = connection;
        this.address = address & 0x7F;
    }

    /**
     * SMBus PEC: CRC-8, polynomial x^8 + x^2 + x + 1, init 0.
     *
     * @param data bytes of the transfer (unsigned values 0–255)
     * @return PEC byte
     */
    public static int crc8(int... data) {
        int crc = 0;
        for (int b : data) {
            crc ^= b & 0xFF;
            for (int i = 0; i < 8; i++) {
                crc = (crc & 0x80) != 0 ? ((crc << 1) ^ 0x07) & 0xFF : (crc << 1) & 0xFF;
            }
        }
        return crc;
    }

    /**
     * Read one word with PEC verification.
     *
     * @param command command byte
     * @return unsigned 16-bit word
     * @throws IOException on bus error or PEC mismatch
     */
    protected int readWord(int command) throws IOException {
        byte[] b = connection.read(command, 3);
        int lsb = b[0] & 0xFF, msb = b[1] & 0xFF, pec = b[2] & 0xFF;
        int saW = address << 1;
        if (crc8(saW, command, saW | 1, lsb, msb) != pec
                && !(command == CMD_FLAGS && crc8(saW | 1, command, lsb, msb) == pec)) {
            throw new IOException("MLX90614 PEC mismatch");
        }
        return lsb | (msb << 8);
    }

    /**
     * Write one word with PEC.
     *
     * @param command command byte
     * @param value   16-bit value
     * @throws IOException on bus error
     */
    protected void writeWord(int command, int value) throws IOException {
        int lsb = value & 0xFF, msb = (value >> 8) & 0xFF;
        connection.write(command, new byte[]{(byte) lsb, (byte) msb, (byte) crc8(address << 1, command, lsb, msb)});
    }

    /**
     * Read a RAM temperature word and convert it.
     *
     * @param ram RAM address
     * @return temperature in °C
     * @throws IOException on bus error, PEC mismatch or set error flag
     */
    protected double readTemperature(int ram) throws IOException {
        int w = readWord(CMD_RAM | ram);
        if ((w & 0x8000) != 0) throw new IOException("MLX90614 temperature error flag set");
        return w * 0.02 - 273.15;
    }

    /**
     * Read the object temperature of IR zone 1 ({@code TOBJ1}).
     *
     * @return temperature in °C
     * @throws IOException on bus error, PEC mismatch or set error flag (bit 15)
     */
    public double readObjectTemperature() throws IOException {
        return readTemperature(RAM_TOBJ1);
    }
}
