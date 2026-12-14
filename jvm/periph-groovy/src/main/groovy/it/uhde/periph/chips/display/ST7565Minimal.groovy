package it.uhde.periph.chips.display

import groovy.transform.CompileStatic
import it.uhde.periph.connection.DisplayConn

import java.io.IOException

/**
 * ST7565 132 x 65 monochrome dot-matrix LCD controller-driver — minimal driver (4-wire SPI).
 *
 * <p>Drives a monochrome LCD (typically 128 x 64, e.g. EA DOGM128 or Mini12864) over SPI mode 0, up to 4 MHz at
 * every supply voltage, through a display connection (CS, D/C = A0, RES = RSTB, no BUSY). The chip cannot be read,
 * so initialisation cannot detect a missing display.
 *
 * <p>All drawing goes into a framebuffer of {@code width * height.intdiv(8)} bytes (page-major, bit 0 = top pixel of the
 * page); {@link #show()} sends it page by page. The LCD drive voltage is
 * {@code V0 = ratio * (99 + contrast) / 162 * 2.1 V}; a blank or solid black screen usually means that these two
 * values or the bias do not suit the panel.
 *
 * <p>The ST7567 is covered by {@link ST7567Minimal} (I2C) and {@link ST7567SpiMinimal} (SPI).
 */
@CompileStatic
class ST7565Minimal extends ST756xCore {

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
    ST7565Minimal(DisplayConn connection, int width, int height, int columnOffset, int bias, double regulationRatio,
                         int contrast, int booster, boolean segReverse, boolean comReverse)
            throws IOException {
        this(new MonoOledSpiBus(connection, WIDTH), false, width, height, columnOffset, bias, regulationRatio, contrast, booster, segReverse, comReverse)
    }

    /** Construct with the defaults 128 x 64, column offset 4, bias 9, ratio 6.5, contrast 22, booster 4, SEG normal, COM reversed. */
    ST7565Minimal(DisplayConn connection) throws IOException {
        this(connection, 128, HEIGHT, 4, 9, 6.5, 22, 4, false, true)
    }

    /** Construct on an explicit transport. */
    protected ST7565Minimal(MonoOledBus bus, boolean st7567, int width, int height, int columnOffset, int bias, double regulationRatio,
                         int contrast, int booster, boolean segReverse, boolean comReverse) throws IOException {
        super(bus, st7567 ? ST756xVariant.ST7567 : ST756xVariant.ST7565, width, height, columnOffset, bias,
                ratioCode(regulationRatio), contrast, boosterCode(booster, st7567), segReverse, comReverse)
    }

    /** Convert a regulation ratio to RR. */
    protected static int ratioCode(double ratio) {
        double steps = (ratio - 3.0) * 2
        if (!(ratio >= 3.0 && ratio <= 6.5) || Math.abs(steps - Math.rint(steps)) > 0.001) {
            throw new IllegalArgumentException("regulationRatio must be 3.0..6.5 in steps of 0.5")
        }
        return (int) Math.rint(steps)
    }

    protected static int boosterCode(int level, boolean st7567) {
        if (level == 4) return 0x00
        if (level == 5) return 0x01
        if (level == 6 && !st7567) return 0x03
        throw new IllegalArgumentException(st7567 ? "booster must be 4 or 5" : "booster must be 4, 5 or 6")
    }
}
