package it.uhde.periph.connection;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

/**
 * In-memory {@link CharLcdConnection} for unit tests. {@link #events()} records every call in
 * order: {@code "reset"}, {@code "I xx"} (instruction), {@code "D xx"} (data),
 * {@code "backlight true|false"}, {@code "us n"}, {@code "ms n"}. Delays return at once.
 */
public class CharLcdConnectionMock implements CharLcdConnection {

    private final List<String> events = new ArrayList<>();
    private final int bits;
    private final boolean backlight;
    private boolean fail;

    /** A 4-bit link with a backlight. */
    public CharLcdConnectionMock() {
        this(4, true);
    }

    /**
     * @param interfaceBits reported interface width, 4 or 8
     * @param hasBacklight  reported backlight capability
     */
    public CharLcdConnectionMock(int interfaceBits, boolean hasBacklight) {
        this.bits = interfaceBits;
        this.backlight = hasBacklight;
    }

    /** @return the recorded calls. */
    public List<String> events() {
        return events;
    }

    /** Make every following {@link #write} throw an {@link IOException}. */
    public void failWrites() {
        fail = true;
    }

    @Override
    public void write(int value, boolean rs) throws IOException {
        events.add(String.format("%s %02X", rs ? "D" : "I", value & 0xFF));
        if (fail) throw new IOException("I2C NACK (mock)");
    }

    @Override public void resetInterface() { events.add("reset"); }
    @Override public int interfaceBits() { return bits; }
    @Override public void setBacklight(boolean on) { events.add("backlight " + on); }
    @Override public boolean hasBacklight() { return backlight; }
    @Override public void delayUs(int us) { events.add("us " + us); }
    @Override public void delayMs(int ms) { events.add("ms " + ms); }
}
