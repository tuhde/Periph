package it.uhde.periph.chips.display

import groovy.transform.CompileStatic
import it.uhde.periph.connection.DisplayConn

/**
 * NT7534 132 x 65 monochrome dot-matrix LCD controller-driver — minimal driver (4-wire SPI).
 *
 * <p>The LCD drive voltage is {@code V = K[ratio] * (1 - (63 - contrast) / 162) * 2.1 V} with K = 3.0..6.0 (codes 0..6)
 * and 6.4 (code 7). The default geometry and orientation are not verified on a module. The chip cannot be read.
 */
@CompileStatic
class NT7534Minimal extends ST756xCore {

    /**
     * Construct the driver and initialise the panel.
     *
     * @param connection    display connection (CS, D/C, RES)
     * @param width         visible columns, 1..132
     * @param height        rows, a multiple of 8, 8..64
     * @param columnOffset  first SEG output wired to the panel; columnOffset + width at most 132
     * @param bias          LCD bias, 7 (1/7) or 9 (1/9)
     * @param resistorRatio voltage regulator resistor ratio code, 0..7
     * @param contrast      electronic volume, 0..63
     * @param segReverse    reverse the SEG direction
     * @param comReverse    reverse the COM direction
     * @throws IllegalArgumentException if a setting is out of range
     * @throws IOException              if a transfer fails
     */
    NT7534Minimal(DisplayConn connection, int width, int height, int columnOffset, int bias, int resistorRatio, int contrast,
            boolean segReverse, boolean comReverse) throws IOException {
        super(new MonoOledSpiBus(connection, ST756xCore.WIDTH), ST756xVariant.NT7534, width, height, columnOffset, bias,
                resistorRatio, contrast, 0, segReverse, comReverse)
    }

    /** Construct with the defaults 128 x 64, column offset 0, bias 9, ratio 4, contrast 32, SEG normal, COM reversed. */
    NT7534Minimal(DisplayConn connection) throws IOException {
        this(connection, 128, ST756xCore.HEIGHT, 0, 9, 4, 32, false, true)
    }
}
