package it.uhde.periph.chips.display;

import it.uhde.periph.connection.DisplayConn;

import java.io.IOException;

/**
 * UC1701x LCD controller-driver — full driver (4-wire SPI).
 *
 * <p>The methods of {@link UC1701Minimal} and {@link ST756xFullOps} plus the resistor ratio and temperature
 * compensation. {@code sleep()} enters power save; before cutting power call {@code sendCommand(0xE2)} and wait 3 ms so
 * the LCD capacitors discharge.
 */
public class UC1701Full extends UC1701Minimal implements ST756xFullOps {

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
    public UC1701Full(DisplayConn connection, int width, int height, int columnOffset, int bias, int resistorRatio, int contrast,
            boolean segReverse, boolean comReverse) throws IOException {
        super(connection, width, height, columnOffset, bias, resistorRatio, contrast, segReverse, comReverse);
    }

    /** Construct with the defaults 102 x 64, column offset 30, bias 9, ratio 7, contrast 16, SEG reversed, COM normal. */
    public UC1701Full(DisplayConn connection) throws IOException {
        super(connection);
    }

    @Override
    public ST756xCore core() {
        return this;
    }

    /**
     * Set the regulator resistor ratio (coarse contrast).
     *
     * @param ratio ratio code 0..7
     * @throws IllegalArgumentException if ratio is out of range or the contrast exceeds the VLCD limit of the new ratio
     * @throws IOException if a transfer fails
     */
    public void setResistorRatio(int ratio) throws IOException {
        applyRatioCode(ratio);
    }

    /**
     * Set the temperature compensation of the LCD voltage.
     *
     * @param percentPerC -0.05 or -0.11 (percent per degree Celsius)
     * @throws IllegalArgumentException for any other value
     * @throws IOException if a transfer fails
     */
    public void setTempCompensation(double percentPerC) throws IOException {
        if (percentPerC != -0.05 && percentPerC != -0.11) {
            throw new IllegalArgumentException("percentPerC must be -0.05 or -0.11");
        }
        apc0 = percentPerC == -0.11 ? 0x90 : 0x10;
        command(CMD_APC0, apc0);
    }
}
