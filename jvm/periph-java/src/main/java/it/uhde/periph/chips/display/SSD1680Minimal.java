package it.uhde.periph.chips.display;

import it.uhde.periph.connection.DisplayConn;
import java.io.IOException;

/**
 * SSD1680 black/white/red e-paper controller — minimal driver.
 *
 * <p>Drives an electrophoretic panel of up to 176 source x 296 gate outputs. The
 * driver keeps the picture in framebuffers and sends it on {@link #show()},
 * which writes both RAM planes and runs a full update ({@code 0x22} +
 * {@code 0x20}) with the OTP waveform. {@code show()} blocks until BUSY is low
 * again (several seconds, about 15 s for three-colour panels).
 *
 * <p>The connection is a {@link DisplayConn}, which owns CS#, D/C#, RES# and BUSY
 * (see {@code specs/transport_display.md}). RES# and BUSY must be wired; BUSY is
 * active high. Give the connection a reset pulse of at least 10 000 &micro;s.
 * Every command is sent with the CS# hold requested.
 */
public class SSD1680Minimal extends SSD1681Minimal {

    public static final int MAX_WIDTH = 176;
    public static final int MAX_HEIGHT = 296;

    /**
     * Construct a 176 x 296 driver with a 30 s BUSY timeout and run the
     * initialisation sequence.
     *
     * @param connection display connection
     * @throws IOException if the bus fails or BUSY never goes low
     */
    public SSD1680Minimal(DisplayConn connection) throws IOException {
        this(connection, MAX_WIDTH, MAX_HEIGHT, 30_000L);
    }

    /**
     * Construct the driver and run the initialisation sequence. The panel picture
     * is left unchanged until {@link #show()}.
     *
     * @param connection    display connection
     * @param width         pixels per row, a multiple of 8, 8..176
     * @param height        rows, 1..296 (264 for the 2.7inch e-Paper (B) V2)
     * @param busyTimeoutMs limit for every BUSY wait in milliseconds, {@code <= 0} for no limit
     * @throws IllegalArgumentException if width or height is out of range
     * @throws IOException if the bus fails or BUSY never goes low
     */
    public SSD1680Minimal(DisplayConn connection, int width, int height, long busyTimeoutMs)
            throws IOException {
        super(connection, width, height, busyTimeoutMs, MAX_WIDTH, MAX_HEIGHT);
    }

    @Override protected String chipName() {
        return "SSD1680";
    }
}
