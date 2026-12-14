package it.uhde.periph.connection;

import java.io.IOException;

/**
 * Common part of the 4-bit links: the "Initializing by Instruction" sequence.
 */
public abstract class CharLcd4BitConnection implements CharLcdConnection {

    /**
     * Put the lines in the idle state (E low, RS low).
     *
     * @throws IOException on bus error
     */
    protected abstract void idle() throws IOException;

    /**
     * Strobe one nibble into the controller with RS low.
     *
     * @param nibble 4-bit value on D4..D7
     * @throws IOException on bus error
     */
    protected abstract void strobe(int nibble) throws IOException;

    /** Wait 50 ms, then strobe 0x3, 0x3, 0x3, 0x2 to switch the controller to 4-bit mode. */
    @Override
    public void resetInterface() throws IOException {
        idle();
        delayMs(50);
        strobe(0x3);
        delayMs(5);
        strobe(0x3);
        delayUs(150);
        strobe(0x3);
        delayUs(150);
        strobe(0x2);
        delayUs(150);
    }

    @Override
    public int interfaceBits() {
        return 4;
    }
}
