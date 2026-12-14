package it.uhde.periph.chips.display

import groovy.transform.CompileStatic
import it.uhde.periph.connection.DisplayConn

import java.io.IOException

/**
 * ST7565 LCD controller-driver — full driver (4-wire SPI).
 *
 * <p>Extends {@link ST7565Minimal} with drawing primitives, the icon line, contrast and drive settings, power
 * control, sleep, invert, all-on test, flip, hardware scroll, periodic refresh and raw commands. Every setting sent
 * is cached, because nothing can be read back.
 */
@CompileStatic
class ST7565Full extends ST7565Minimal implements ST756xFullOps {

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
     * @param booster         booster level, 4, 5 or 6
     * @param segReverse      reverse the SEG direction
     * @param comReverse      reverse the COM direction
     * @throws IllegalArgumentException if a setting is out of range
     * @throws IOException              if a transfer fails
     */
    ST7565Full(DisplayConn connection, int width, int height, int columnOffset, int bias, double regulationRatio,
                         int contrast, int booster, boolean segReverse, boolean comReverse)
            throws IOException {
        super(connection, width, height, columnOffset, bias, regulationRatio, contrast, booster, segReverse, comReverse)
    }

    /** Construct with the defaults 128 x 64, column offset 4, bias 9, ratio 6.5, contrast 22, booster 4, SEG normal, COM reversed. */
    ST7565Full(DisplayConn connection) throws IOException {
        super(connection)
    }

    /** Construct on an explicit transport (used by the ST7567 classes). */
    protected ST7565Full(MonoOledBus bus, boolean st7567, int width, int height, int columnOffset, int bias, double regulationRatio,
                         int contrast, int booster, boolean segReverse, boolean comReverse) throws IOException {
        super(bus, st7567, width, height, columnOffset, bias, regulationRatio, contrast, booster, segReverse, comReverse)
    }

    @Override
    ST756xCore core() {
        return this
    }

    /**
     * Set the regulator resistor ratio (coarse contrast).
     *
     * @param ratio 3.0..6.5 in steps of 0.5
     * @throws IOException if a transfer fails
     */
    void setRegulationRatio(double ratio) throws IOException {
        applyRatioCode(ratioCode(ratio))
    }

    /**
     * Set the booster level.
     *
     * @param level ST7565 4, 5 or 6 (must match the capacitor wiring), ST7567 4 or 5
     * @throws IOException if a transfer fails
     */
    void setBooster(int level) throws IOException {
        boosterBits = boosterCode(level, variant == ST756xVariant.ST7567)
        command(CMD_BOOSTER, boosterBits)
    }
}
