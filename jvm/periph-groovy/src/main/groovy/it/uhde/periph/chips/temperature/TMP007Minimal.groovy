package it.uhde.periph.chips.temperature

import groovy.transform.CompileStatic


import it.uhde.periph.connection.Register;
import it.uhde.periph.connection.RegisterConnection;

import java.io.IOException;

/**
 * TMP007 contactless infrared thermopile temperature sensor (Texas Instruments) — minimal interface.
 *
 * <p>Measures the thermopile voltage and its own die temperature and computes the object
 * temperature on chip with factory calibration coefficients. Object and die temperature are 14-bit
 * values with 0.03125&nbsp;°C/LSB (range ±256&nbsp;°C). All registers are 16-bit big-endian words
 * behind a 1-byte pointer. Eight addresses ({@code 0x40}–{@code 0x47}) via {@code ADR1}/{@code ADR0}.
 *
 * <p>The constructor verifies the device ID ({@code 0x0078}) and leaves the power-on configuration
 * untouched (conversion on, 4 averages, transient correction on). The first temperature read waits
 * for the first conversion.
 */
@CompileStatic
class TMP007Minimal {

    /** Default 7-bit I²C address ({@code ADR1} = {@code ADR0} = GND). Valid range 0x40–0x47. */
    public static final int DEFAULT_ADDRESS = 0x40;

    protected static final int REG_SENSOR_VOLTAGE = 0x00;
    protected static final int REG_TDIE = 0x01;
    protected static final int REG_CONFIG = 0x02;
    protected static final int REG_TOBJ = 0x03;
    protected static final int REG_STATUS = 0x04;
    protected static final int REG_STATUS_MASK = 0x05;
    protected static final int REG_TOBJ_HIGH = 0x06;
    protected static final int REG_TOBJ_LOW = 0x07;
    protected static final int REG_TDIE_HIGH = 0x08;
    protected static final int REG_TDIE_LOW = 0x09;
    protected static final int REG_DEVICE_ID = 0x1F;

    protected static final int DEVICE_ID = 0x0078;
    protected static final int STATUS_CRTF = 0x4000;
    protected static final double TEMP_LSB_C = 0.03125;

    protected final RegisterConnection connection;
    protected boolean ready;

    /**
     * Construct the driver and check the device ID.
     *
     * @param connection configured I²C connection pointing at the device (0x40–0x47)
     * @throws IOException on bus error or if the device ID is not 0x0078
     */
    public TMP007Minimal(RegisterConnection connection) throws IOException {
        this.connection = connection;
        if (readWord(REG_DEVICE_ID) != DEVICE_ID) throw new IOException("TMP007: unexpected device ID");
    }

    protected int readWord(int reg) throws IOException {
        byte[] b = connection.read(reg, 2);
        return ((b[0] & 0xFF) << 8) | (b[1] & 0xFF);
    }

    protected void writeWord(int reg, int value) throws IOException {
        connection.write(reg, [(byte) (value >> 8), (byte) value] as byte[]);
    }

    protected static void sleepMs(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    /** After power-up, reset or a CONFIG write the first result appears after one conversion time; CRTF flags it. */
    protected void waitReady() throws IOException {
        if (ready) return;
        for (int i = 0; i < 450; i++) {
            if ((readWord(REG_STATUS) & STATUS_CRTF) != 0) break;
            sleepMs(10);
        }
        ready = true;
    }

    /**
     * Read the object temperature; the first call waits for the first conversion.
     *
     * @return object temperature in °C (0.03125&nbsp;°C resolution)
     * @throws IOException           on bus error
     * @throws IllegalStateException if the result is flagged invalid ({@code nDV})
     */
    public double objectTemperature() throws IOException {
        waitReady();
        int word = readWord(REG_TOBJ);
        if ((word & 0x0001) != 0) throw new IllegalStateException("TMP007: object temperature invalid (nDV)");
        return (Register.toSigned(word, 16) >> 2) * TEMP_LSB_C;
    }

    /**
     * Read the die (sensor package) temperature.
     *
     * @return die temperature in °C (0.03125&nbsp;°C resolution)
     * @throws IOException on bus error
     */
    public double dieTemperature() throws IOException {
        waitReady();
        return (Register.toSigned(readWord(REG_TDIE), 16) >> 2) * TEMP_LSB_C;
    }
}
