package it.uhde.periph.chips.display;

import it.uhde.periph.connection.DisplayConn;

import java.io.IOException;

/**
 * NT7534 LCD controller-driver — full driver (4-wire SPI).
 *
 * <p>The methods of {@link NT7534Minimal} and {@link ST756xFullOps} plus the resistor ratio and N-line inversion.
 */
public class NT7534Full extends NT7534Minimal implements ST756xFullOps {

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
    public NT7534Full(DisplayConn connection, int width, int height, int columnOffset, int bias, int resistorRatio, int contrast,
            boolean segReverse, boolean comReverse) throws IOException {
        super(connection, width, height, columnOffset, bias, resistorRatio, contrast, segReverse, comReverse);
    }

    /** Construct with the defaults 128 x 64, column offset 0, bias 9, ratio 4, contrast 32, SEG normal, COM reversed. */
    public NT7534Full(DisplayConn connection) throws IOException {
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
     * @throws IllegalArgumentException if ratio is out of range
     * @throws IOException if a transfer fails
     */
    public void setResistorRatio(int ratio) throws IOException {
        applyRatioCode(ratio);
    }

    /**
     * Set N-line inversion.
     *
     * @param lines 1..32 lines, or 0 for frame inversion
     * @throws IllegalArgumentException if lines is out of range
     * @throws IOException if a transfer fails
     */
    public void setNLine(int lines) throws IOException {
        if (lines < 0 || lines > 32) throw new IllegalArgumentException("lines must be 0..32");
        nLine = lines;
        if (lines > 0) command(0x85, lines - 1);
        else command(0x84);
    }
}
