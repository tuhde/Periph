package it.uhde.periph.connection;

import java.io.IOException;

/**
 * Character LCD on a 4-bit parallel bus of GPIOs. Tie R/W to GND; leave D0..D3 open.
 */
public class ParallelCharLcdConnection extends CharLcd4BitConnection {

    private final OutputPin rs;
    private final OutputPin e;
    private final OutputPin[] data;
    private final OutputPin backlight;
    private boolean on = true;

    /**
     * Create the link without a backlight pin.
     *
     * @param rs register select
     * @param e  enable
     * @param d4 data bit 4
     * @param d5 data bit 5
     * @param d6 data bit 6
     * @param d7 data bit 7
     */
    public ParallelCharLcdConnection(OutputPin rs, OutputPin e, OutputPin d4, OutputPin d5, OutputPin d6, OutputPin d7) {
        this(rs, e, d4, d5, d6, d7, null);
    }

    /**
     * Create the link.
     *
     * @param rs        register select
     * @param e         enable
     * @param d4        data bit 4
     * @param d5        data bit 5
     * @param d6        data bit 6
     * @param d7        data bit 7
     * @param backlight backlight transistor (high = on), or {@code null}
     */
    public ParallelCharLcdConnection(OutputPin rs, OutputPin e, OutputPin d4, OutputPin d5, OutputPin d6, OutputPin d7,
                                     OutputPin backlight) {
        this.rs = rs;
        this.e = e;
        this.data = new OutputPin[]{d4, d5, d6, d7};
        this.backlight = backlight;
    }

    @Override
    public void write(int value, boolean isData) throws IOException {
        rs.set(isData);
        nibble((value >> 4) & 0x0F);
        nibble(value & 0x0F);
    }

    @Override
    public void setBacklight(boolean enabled) {
        on = enabled;
        if (backlight != null) backlight.set(enabled);
    }

    @Override
    public boolean hasBacklight() {
        return backlight != null;
    }

    private void nibble(int nibble) {
        for (int i = 0; i < 4; i++) {
            data[i].set((nibble & (1 << i)) != 0);
        }
        delayUs(1);
        e.set(true);
        delayUs(1);
        e.set(false);
        delayUs(1);
    }

    @Override
    protected void idle() {
        e.set(false);
        rs.set(false);
        setBacklight(on);
    }

    @Override
    protected void strobe(int nibble) {
        rs.set(false);
        nibble(nibble);
    }
}
