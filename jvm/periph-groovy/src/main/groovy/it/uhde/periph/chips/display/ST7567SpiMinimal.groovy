package it.uhde.periph.chips.display

import groovy.transform.CompileStatic
import it.uhde.periph.connection.DisplayConn

import java.io.IOException

/**
 * ST7567 over 4-wire SPI — minimal driver (see {@link ST7567Minimal}).
 */
@CompileStatic
class ST7567SpiMinimal extends ST7567Minimal {

    /**
     * Construct the driver and initialise the panel (about 100 ms).
     *
     * @param connection      display connection (CS, D/C = A0, RES = RSTB)
     * @param width           visible columns, 1..132
     * @param height          rows, a multiple of 8, 8..64
     * @param columnOffset    first SEG output wired to the panel; columnOffset + width at most 132
     * @param bias            LCD bias, 7 (1/7) or 9 (1/9)
     * @param regulationRatio voltage regulator resistor ratio, 3.0..6.5 in steps of 0.5
     * @param contrast        electronic volume, 0..63
     * @param booster         booster level, 4 or 5
     * @param segReverse      reverse the SEG direction
     * @param comReverse      reverse the COM direction
     * @throws IllegalArgumentException if a setting is out of range
     * @throws IOException              if a transfer fails
     */
    ST7567SpiMinimal(DisplayConn connection, int width, int height, int columnOffset, int bias, double regulationRatio,
                         int contrast, int booster, boolean segReverse, boolean comReverse)
            throws IOException {
        super(new MonoOledSpiBus(connection, WIDTH), width, height, columnOffset, bias, regulationRatio, contrast, booster, segReverse, comReverse)
    }

    /** Construct with the defaults 128 x 64, column offset 0, bias 9, ratio 5.0, contrast 32, booster 4, SEG normal, COM reversed. */
    ST7567SpiMinimal(DisplayConn connection) throws IOException {
        this(connection, 128, HEIGHT, 0, 9, 5.0, 32, 4, false, true)
    }
}
