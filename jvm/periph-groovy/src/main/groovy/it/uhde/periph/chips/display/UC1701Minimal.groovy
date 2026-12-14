package it.uhde.periph.chips.display

import groovy.transform.CompileStatic
import it.uhde.periph.connection.DisplayConn

/**
 * UC1701x 132 x 65 monochrome dot-matrix LCD controller-driver — minimal driver (4-wire SPI).
 *
 * <p>Drives a monochrome LCD (by default the 102 x 64 EA DOGS102) over SPI mode 0 through a display connection (CS,
 * D/C = CD, RES = RST, no BUSY). The chip cannot be read, so initialisation cannot detect a missing display. All
 * drawing goes into a framebuffer of {@code width * height / 8} bytes; {@code show()} sends it page by page.
 *
 * <p>The LCD drive voltage is {@code V = K[ratio] * (1 - (63 - contrast) / 162) * 1.68 V} with K = 3.77..8.14. It must
 * stay under 11.5 V, so ratio 5 allows contrast up to 62, ratio 6 up to 48 and ratio 7 up to 37. A 128 x 64 module
 * needs at least width 128 and a matching column offset (commonly 0, unverified).
 */
@CompileStatic
class UC1701Minimal extends ST756xCore {

    /**
     * Construct the driver and initialise the panel.
     *
     * @param connection    display connection (CS, D/C, RES)
     * @param width         visible columns, 1..132
     * @param height        rows, a multiple of 8, 8..64
     * @param columnOffset  first SEG output wired to the panel; columnOffset + width at most 132
     * @param bias          LCD bias, 7 (1/7) or 9 (1/9)
     * @param resistorRatio voltage regulator resistor ratio code, 0..7
     * @param contrast      electronic volume, 0..63 (within the VLCD limit)
     * @param segReverse    reverse the SEG direction
     * @param comReverse    reverse the COM direction
     * @throws IllegalArgumentException if a setting is out of range
     * @throws IOException              if a transfer fails
     */
    UC1701Minimal(DisplayConn connection, int width, int height, int columnOffset, int bias, int resistorRatio, int contrast,
            boolean segReverse, boolean comReverse) throws IOException {
        super(new MonoOledSpiBus(connection, ST756xCore.WIDTH), ST756xVariant.UC1701, width, height, columnOffset, bias,
                resistorRatio, contrast, 0, segReverse, comReverse)
    }

    /** Construct with the defaults 102 x 64, column offset 30, bias 9, ratio 7, contrast 16, SEG reversed, COM normal. */
    UC1701Minimal(DisplayConn connection) throws IOException {
        this(connection, 102, ST756xCore.HEIGHT, 30, 9, 7, 16, true, false)
    }
}
