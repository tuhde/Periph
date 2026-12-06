package it.uhde.periph.chips.temperature

import groovy.transform.CompileStatic

import it.uhde.periph.connection.Register
import it.uhde.periph.connection.RegisterConnection

import java.io.IOException

/**
 * STDS75 digital temperature sensor and thermal watchdog (STMicroelectronics) — minimal interface.
 *
 * <p>Selectable 9–12-bit resolution (0.5&nbsp;°C down to 0.0625&nbsp;°C, default 9 bit,
 * ±2&nbsp;°C from −25 to +100&nbsp;°C), continuous conversion (150&nbsp;ms at 9 bit up to
 * 1200&nbsp;ms at 12 bit). Registers are addressed through a 1-byte
 * pointer; {@code TEMP}, {@code THYS} and {@code TOS} are 16-bit big-endian, {@code CONF} is one
 * byte. Eight addresses ({@code 0x48}–{@code 0x4F}) via {@code A2}/{@code A1}/{@code A0}.
 *
 * <p>The constructor makes no bus access: the power-on default (9-bit, continuous conversion, comparator
 * mode, active low, fault tolerance 1, {@code TOS} 80&nbsp;°C, {@code THYS} 75&nbsp;°C) already serves the primary
 * use case.
 */
@CompileStatic
class STDS75Minimal {

    /** Default 7-bit I²C address ({@code A2} = {@code A1} = {@code A0} = GND). Valid range 0x48–0x4F. */
    public static final int DEFAULT_ADDRESS = 0x48

    // Register pointers.
    protected static final int REG_TEMP  = 0x00
    protected static final int REG_CONF  = 0x01
    protected static final int REG_THYS = 0x02
    protected static final int REG_TOS   = 0x03

    protected static final double TEMP_LSB_C = 1.0d / 256

    protected final RegisterConnection connection

    /**
     * Construct the driver (no bus access).
     *
     * @param connection configured I²C connection pointing at the device (0x48–0x4F)
     */
    STDS75Minimal(RegisterConnection connection) {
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
     * Read the signed 16-bit {@code TEMP} register value.
     *
     * @return signed value (raw / 256 = °C)
     * @throws IOException on bus error
     */
    protected int readRawCount() throws IOException {
        return Register.toSigned(readWord(REG_TEMP), 16)
    }

    /**
     * Read the temperature (two's-complement {@code TEMP} word / 256; the LSB follows the
     * resolution, 0.5&nbsp;°C at the default 9 bit).
     *
     * @return temperature in °C
     * @throws IOException on bus error
     */
    double readTemperature() throws IOException {
        return readRawCount() * TEMP_LSB_C
    }
}
