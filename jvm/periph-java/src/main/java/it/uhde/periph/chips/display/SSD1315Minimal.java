package it.uhde.periph.chips.display;

import it.uhde.periph.connection.Connection;
import it.uhde.periph.connection.DisplayConn;

import java.io.IOException;

/**
 * SSD1315 128 x 64 OLED controller-driver — minimal driver (I2C).
 *
 * <p>A thin subclass of {@link SSD1306Minimal}: the chip is command-compatible with the SSD1306, so the framebuffer,
 * drawing and transport are inherited. The initialization differs in three places: a 20 ms wait (t0) before the
 * reset pulse, the pre-charge byte {@code 0xD9 0x22} meaning 4 + 4 DCLK (units of 2 DCLK), and an optional internal
 * IREF ({@code 0xAD}).
 */
public class SSD1315Minimal extends SSD1306Minimal {

    /** Keep the external IREF resistor (reset state). */
    public static final int IREF_EXTERNAL = -1;
    /** Internal IREF of 19 uA (ISEG max 150 uA). */
    public static final int IREF_19_UA = 0;
    /** Internal IREF of 30 uA (ISEG max 240 uA). */
    public static final int IREF_30_UA = 1;

    /**
     * Construct the driver and run the initialisation sequence (about 120 ms).
     *
     * @param connection   connection at 0x3C or 0x3D
     * @param width        visible columns, 1..128
     * @param height       rows, a multiple of 8, 16..64
     * @param externalVcc  true when the board supplies VCC (the charge pump stays off)
     * @param internalIref {@link #IREF_EXTERNAL}, {@link #IREF_19_UA} or {@link #IREF_30_UA}
     * @throws IllegalArgumentException if an argument is out of range
     * @throws IOException              if a transfer fails
     */
    public SSD1315Minimal(Connection connection, int width, int height, boolean externalVcc, int internalIref)
            throws IOException {
        this(new MonoOledI2cBus(connection), width, height, externalVcc, internalIref);
    }

    /** Construct with the defaults 128 x 64, the internal charge pump and the external IREF. */
    public SSD1315Minimal(Connection connection) throws IOException {
        this(connection, 128, HEIGHT, false, IREF_EXTERNAL);
    }

    /** Construct on an explicit transport (used by the SPI classes). */
    protected SSD1315Minimal(MonoOledBus bus, int width, int height, boolean externalVcc, int internalIref)
            throws IOException {
        super(bus, width, height, externalVcc, profile(internalIref));
    }

    /** The SSD1315 initialization profile: 20 ms wait before the reset and the optional {@code 0xAD} IREF selection. */
    static Profile profile(int internalIref) {
        switch (internalIref) {
            case IREF_EXTERNAL:
                return new Profile(0x14, 0x10, 0x80, 0x22, 0x20, 20);
            case IREF_19_UA:
                return new Profile(0x14, 0x10, 0x80, 0x22, 0x20, 20, 0xAD, 0x10);
            case IREF_30_UA:
                return new Profile(0x14, 0x10, 0x80, 0x22, 0x20, 20, 0xAD, 0x30);
            default:
                throw new IllegalArgumentException("internalIref must be IREF_EXTERNAL, IREF_19_UA or IREF_30_UA");
        }
    }
}
