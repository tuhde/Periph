package it.uhde.periph.chips.temperature

import groovy.transform.CompileStatic

import it.uhde.periph.connection.Register
import it.uhde.periph.connection.RegisterConnection

import java.io.IOException

/**
 * LM75B digital temperature sensor and thermal watchdog (NXP) — minimal interface.
 *
 * <p>11-bit two's-complement temperature (0.125&nbsp;°C per LSB, ±2&nbsp;°C from −25 to
 * +100&nbsp;°C), one conversion every 100&nbsp;ms. Registers are addressed through a 1-byte
 * pointer; {@code Temp}, {@code Thyst} and {@code Tos} are 16-bit big-endian, {@code Conf} is one
 * byte. Eight addresses ({@code 0x48}–{@code 0x4F}) via {@code A2}/{@code A1}/{@code A0}.
 *
 * <p>The constructor makes no bus access: the power-on default (normal mode, comparator OS active
 * low, fault queue 1, {@code Tos} 80&nbsp;°C, {@code Thyst} 75&nbsp;°C) already serves the primary
 * use case.
 */
@CompileStatic
class LM75BMinimal {

    /** Default 7-bit I²C address ({@code A2} = {@code A1} = {@code A0} = GND). Valid range 0x48–0x4F. */
    public static final int DEFAULT_ADDRESS = 0x48

    // Register pointers.
    protected static final int REG_TEMP  = 0x00
    protected static final int REG_CONF  = 0x01
    protected static final int REG_THYST = 0x02
    protected static final int REG_TOS   = 0x03

    protected static final double TEMP_LSB_C = 0.125

    protected final RegisterConnection connection

    /**
     * Construct the driver (no bus access).
     *
     * @param connection configured I²C connection pointing at the device (0x48–0x4F)
     */
    LM75BMinimal(RegisterConnection connection) {
        this.connection = connection
    }

    /**
     * Read a 16-bit big-endian register.
     *
     * @param reg register pointer
     * @return unsigned register value
     * @throws IOException on bus error
     */
    protected int readWord(int reg) throws IOException {
        byte[] b = connection.read(reg, 2)
        return ((b[0] & 0xFF) << 8) | (b[1] & 0xFF)
    }

    /**
     * Write a 16-bit big-endian register.
     *
     * @param reg   register pointer
     * @param value 16-bit value
     * @throws IOException on bus error
     */
    protected void writeWord(int reg, int value) throws IOException {
        connection.write(reg, [(byte) (value >> 8), (byte) value] as byte[])
    }

    /**
     * Read the signed 11-bit {@code Temp} count (D10…D0 in bits 15:5).
     *
     * @return signed count (0.125&nbsp;°C per LSB)
     * @throws IOException on bus error
     */
    protected int readRawCount() throws IOException {
        return Register.toSigned(readWord(REG_TEMP) >> 5, 11)
    }

    /**
     * Read the temperature (11-bit two's complement, 0.125&nbsp;°C per LSB).
     *
     * @return temperature in °C
     * @throws IOException on bus error
     */
    double readTemperature() throws IOException {
        return readRawCount() * TEMP_LSB_C
    }
}
