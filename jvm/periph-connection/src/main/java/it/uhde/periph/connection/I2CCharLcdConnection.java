package it.uhde.periph.connection;

import java.io.IOException;

/**
 * Character LCD controller with a native I2C interface (AiP31068, RW1063, ST7032). Every
 * byte is one I2C write of {@code [control, value]}: control {@code 0x00} = instruction,
 * {@code 0x40} = data. No backlight line.
 */
public class I2CCharLcdConnection implements CharLcdConnection {

    private final Connection connection;

    /**
     * Create the link.
     *
     * @param connection I2C connection addressed to the controller (0x3E AiP31068 / ST7032,
     *                   0x3C..0x3F RW1063), at most 400 kHz
     */
    public I2CCharLcdConnection(Connection connection) {
        this.connection = connection;
    }

    @Override
    public void write(int value, boolean rs) throws IOException {
        connection.write(new byte[]{(byte) (rs ? 0x40 : 0x00), (byte) value});
    }

    /** Wait 50 ms. */
    @Override
    public void resetInterface() {
        delayMs(50);
    }

    @Override
    public int interfaceBits() {
        return 8;
    }

    /** Does nothing: there is no backlight line. */
    @Override
    public void setBacklight(boolean on) {}

    @Override
    public boolean hasBacklight() {
        return false;
    }
}
