package it.uhde.periph.chips.display

import it.uhde.periph.connection.DisplayConn

/**
 * ST7565 LCD controller-driver — full driver (4-wire SPI).
 *
 * Extends [ST7565Minimal] with drawing primitives, the icon line, contrast and drive settings, power control, sleep,
 * invert, all-on test, flip, hardware scroll, periodic refresh and raw commands. Every setting sent is cached,
 * because nothing can be read back.
 *
 * @param bus transport (use the public constructor with a [DisplayConn])
 * @param st7567 true for the ST7567 booster levels
 * @param width visible columns, 1..132
 * @param height rows, a multiple of 8, 8..64
 * @param columnOffset first SEG output wired to the panel; columnOffset + width at most 132
 * @param bias LCD bias, 7 (1/7) or 9 (1/9)
 * @param regulationRatio voltage regulator resistor ratio, 3.0..6.5 in steps of 0.5
 * @param contrast electronic volume, 0..63
 * @param booster booster level, 4, 5 or 6
 * @param segReverse reverse the SEG direction
 * @param comReverse reverse the COM direction
 * @throws IllegalArgumentException if a setting is out of range
 * @throws IOException if a transfer fails
 */
open class ST7565Full protected constructor(
    bus: MonoOledBus,
    st7567: Boolean,
    width: Int,
    height: Int,
    columnOffset: Int,
    bias: Int,
    regulationRatio: Double,
    contrast: Int,
    booster: Int,
    segReverse: Boolean,
    comReverse: Boolean,
) : ST7565Minimal(bus, st7567, width, height, columnOffset, bias, regulationRatio, contrast, booster, segReverse, comReverse), ST756xFullOps {

    override val core: ST756xCore
        get() = this

    /** Construct on a display connection (CS, D/C = A0, RES = RSTB) and initialise the panel (about 100 ms). */
    constructor(
        connection: DisplayConn,
        width: Int = 128,
        height: Int = HEIGHT,
        columnOffset: Int = 4,
        bias: Int = 9,
        regulationRatio: Double = 6.5,
        contrast: Int = 22,
        booster: Int = 4,
        segReverse: Boolean = false,
        comReverse: Boolean = true,
    ) : this(MonoOledSpiBus(connection, ST7565Minimal.WIDTH), false, width, height, columnOffset, bias, regulationRatio, contrast, booster, segReverse, comReverse)

    /**
     * Set the regulator resistor ratio (coarse contrast), 3.0..6.5 in steps of 0.5.
     *
     * @throws IOException if a transfer fails
     */
    fun setRegulationRatio(ratio: Double) {
        applyRatioCode(ST7565Minimal.ratioCode(ratio))
    }

    /**
     * Set the booster level: ST7565 4, 5 or 6 (must match the capacitor wiring), ST7567 4 or 5.
     *
     * @throws IOException if a transfer fails
     */
    fun setBooster(level: Int) {
        boosterBits = ST7565Minimal.boosterCode(level, variant == ST756xVariant.ST7567)
        command(ST756xCore.CMD_BOOSTER, boosterBits)
    }
}
