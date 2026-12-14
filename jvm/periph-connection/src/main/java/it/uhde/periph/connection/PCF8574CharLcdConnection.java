package it.uhde.periph.connection;

import java.io.IOException;
import java.util.Arrays;

/**
 * Character LCD behind a PCF8574 I2C backpack. Each byte written to the expander sets all
 * eight outputs, so one instruction or data byte is one I2C write transaction of 4 bytes
 * (5 when RS changes).
 */
public class PCF8574CharLcdConnection extends CharLcd4BitConnection {

    /**
     * Expander bit number (0..7) of each LCD signal. R/W is always written 0.
     *
     * @param rs        register select
     * @param rw        read/write
     * @param e         enable
     * @param backlight backlight switch
     * @param d4        data bit 4
     * @param d5        data bit 5
     * @param d6        data bit 6
     * @param d7        data bit 7
     */
    public record Pins(int rs, int rw, int e, int backlight, int d4, int d5, int d6, int d7) {
        /** Wiring of the common backpacks: RS, R/W, E, backlight, D4..D7 on P0..P7. */
        public static final Pins DEFAULT = new Pins(0, 1, 2, 3, 4, 5, 6, 7);
    }

    private final Connection connection;
    private final Pins pins;
    private int rs = -1; // RS level on the expander outputs, -1 = unknown
    private boolean backlight = true;

    /**
     * Create the link with the default wiring.
     *
     * @param connection I2C connection addressed to the expander (0x27 PCF8574, 0x3F PCF8574A)
     */
    public PCF8574CharLcdConnection(Connection connection) {
        this(connection, Pins.DEFAULT);
    }

    /**
     * Create the link with a custom wiring.
     *
     * @param connection I2C connection addressed to the expander
     * @param pins       expander bit of each LCD signal
     */
    public PCF8574CharLcdConnection(Connection connection, Pins pins) {
        this.connection = connection;
        this.pins = pins;
    }

    private int portValue(int nibble, int rsLevel) {
        int v = 0;
        if (rsLevel == 1) v |= 1 << pins.rs();
        if (backlight) v |= 1 << pins.backlight();
        if ((nibble & 1) != 0) v |= 1 << pins.d4();
        if ((nibble & 2) != 0) v |= 1 << pins.d5();
        if ((nibble & 4) != 0) v |= 1 << pins.d6();
        if ((nibble & 8) != 0) v |= 1 << pins.d7();
        return v;
    }

    @Override
    public void write(int value, boolean isData) throws IOException {
        int level = isData ? 1 : 0;
        int e = 1 << pins.e();
        int high = portValue((value >> 4) & 0x0F, level);
        int low = portValue(value & 0x0F, level);
        // The leading high gives RS its setup time before E rises.
        byte[] data = {(byte) high, (byte) (high | e), (byte) high, (byte) (low | e), (byte) low};
        if (level == rs) {
            data = Arrays.copyOfRange(data, 1, data.length);
        }
        rs = level;
        connection.write(data);
    }

    /** Switch the backlight at once, keeping RS and holding E low. */
    @Override
    public void setBacklight(boolean on) throws IOException {
        backlight = on;
        connection.write(new byte[]{(byte) portValue(0, rs)});
    }

    @Override
    public boolean hasBacklight() {
        return true;
    }

    @Override
    protected void idle() throws IOException {
        rs = 0;
        connection.write(new byte[]{(byte) portValue(0, 0)});
    }

    @Override
    protected void strobe(int nibble) throws IOException {
        int v = portValue(nibble, 0);
        connection.write(new byte[]{(byte) (v | 1 << pins.e()), (byte) v});
    }
}
