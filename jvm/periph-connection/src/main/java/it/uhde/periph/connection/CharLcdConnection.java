package it.uhde.periph.connection;

import java.io.IOException;

/**
 * Link to an HD44780-style character LCD controller: delivers one instruction byte or one
 * data byte (selected by RS), write-only. The implementation owns everything link-specific
 * (nibble splitting, E strobes, I2C control bytes, the interface-width reset sequence, the
 * backlight line, the delays); it does not wait for the controller to execute, which is the
 * chip driver's job. See {@code specs/transport_charlcd.md}.
 */
public interface CharLcdConnection extends AutoCloseable {

    /**
     * Send one byte to the controller.
     *
     * @param value instruction or data byte
     * @param rs    {@code false} selects the instruction register, {@code true} the data register
     * @throws IOException on bus error
     */
    void write(int value, boolean rs) throws IOException;

    /**
     * Power-up wait and interface-width synchronisation; called once before Function Set.
     *
     * @throws IOException on bus error
     */
    void resetInterface() throws IOException;

    /** @return the controller interface width, 4 or 8. */
    int interfaceBits();

    /**
     * Switch the backlight; ignored without a backlight line.
     *
     * @param on {@code true} switches the backlight on
     * @throws IOException on bus error
     */
    void setBacklight(boolean on) throws IOException;

    /** @return whether the link can switch a backlight. */
    boolean hasBacklight();

    /**
     * Block for at least the given number of microseconds.
     *
     * @param us microseconds
     */
    default void delayUs(int us) {
        long end = System.nanoTime() + us * 1000L;
        while (System.nanoTime() < end) {
            Thread.onSpinWait();
        }
    }

    /**
     * Block for at least the given number of milliseconds.
     *
     * @param ms milliseconds
     */
    default void delayMs(int ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    /** Release what the connection itself created; injected connections and pins stay open. */
    @Override
    default void close() {}
}
