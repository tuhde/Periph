package it.uhde.periph.chips.display

import groovy.transform.CompileStatic
import it.uhde.periph.connection.Connection

import java.io.IOException

/**
 * ST7567 LCD controller-driver — minimal driver (I2C, ST7567A / ST7567S).
 *
 * <p>{@link ST7565Minimal} with the ST7567 defaults and booster levels. I2C has no reset line: initialisation
 * starts with a software reset. Over SPI use {@link ST7567SpiMinimal}.
 */
@CompileStatic
class ST7567Minimal extends ST7565Minimal {

    /**
     * Construct the driver and initialise the panel (about 100 ms).
     *
     * @param connection      I2C connection at 0x3C..0x3F (modules usually use 0x3F)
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
    ST7567Minimal(Connection connection, int width, int height, int columnOffset, int bias, double regulationRatio,
                         int contrast, int booster, boolean segReverse, boolean comReverse)
            throws IOException {
        super(new MonoOledI2cBus(connection), true, width, height, columnOffset, bias, regulationRatio, contrast, booster, segReverse, comReverse)
    }

    /** Construct with the defaults 128 x 64, column offset 0, bias 9, ratio 5.0, contrast 32, booster 4, SEG normal, COM reversed. */
    ST7567Minimal(Connection connection) throws IOException {
        this(connection, 128, HEIGHT, 0, 9, 5.0, 32, 4, false, true)
    }

    /** Construct on an explicit transport (used by the SPI class). */
    protected ST7567Minimal(MonoOledBus bus, int width, int height, int columnOffset, int bias, double regulationRatio,
                         int contrast, int booster, boolean segReverse, boolean comReverse) throws IOException {
        super(bus, true, width, height, columnOffset, bias, regulationRatio, contrast, booster, segReverse, comReverse)
    }
}
