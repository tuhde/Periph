package it.uhde.periph.connection;

import java.io.IOException;

/**
 * A connection to a display controller (OLED: SH1106; e-paper: UC8276C,
 * SSD1683): SPI plus D/C#, optional RES# and optional BUSY. See {@code
 * specs/transport_display.md}.
 *
 * <p>Implemented by {@link DisplayConnection} and {@link
 * MockDisplayConnection}; chip drivers depend on this interface so they can be
 * unit-tested with no hardware. They never touch D/C, RES, BUSY or CS
 * themselves. The BUSY polarity is chip-level knowledge, so {@link #waitBusy}
 * takes it as an argument.
 */
public interface DisplayConn extends AutoCloseable {

    /**
     * Hardware reset: RES# low for the pulse width, then high and wait the
     * settle time. Does not wait for BUSY. No-op when disabled or no RES# pin.
     *
     * @throws IOException on a pin error
     */
    void reset() throws IOException;

    /**
     * Block for the given time (for chips without a BUSY pin, e.g. a power-up wait).
     *
     * @param ms time in milliseconds
     * @throws IOException if the wait is interrupted
     */
    void delay(long ms) throws IOException;

    /**
     * Block for at least the given time in microseconds (for chips that need
     * a gap between bytes, e.g. the ST7036's 30 us). Where the host cannot
     * wait that precisely the wait is longer, which is harmless.
     *
     * @param us time in microseconds
     * @throws IOException if the wait is interrupted
     */
    void delayUs(long us) throws IOException;

    /**
     * Raw level of the BUSY line.
     *
     * @return the level, or {@code false} when no BUSY pin is wired
     * @throws IOException if the line cannot be read
     */
    boolean busyLevel() throws IOException;

    /**
     * Poll BUSY (every millisecond) until it is no longer active.
     *
     * @param busyActiveHigh {@code true} if the controller drives BUSY high
     *                       while busy (SSD1683), {@code false} if low (UC8276C
     *                       BUSY_N)
     * @param timeoutMs      give up after this many milliseconds; {@code <= 0}
     *                       waits forever
     * @return {@code true} when the controller became ready (or no BUSY pin is
     *         wired), {@code false} on timeout
     * @throws IOException if BUSY cannot be read or the wait is interrupted
     */
    boolean waitBusy(boolean busyActiveHigh, long timeoutMs) throws IOException;

    /**
     * Send a command byte (D/C# low), then optional parameter bytes (D/C#
     * high), as separate SPI transfers. No-op when disabled.
     *
     * @param cmd  command byte (0&ndash;255)
     * @param data parameter bytes; may be empty
     * @throws IOException on a bus error
     */
    void sendCommand(int cmd, byte[] data) throws IOException;

    /**
     * {@link #sendCommand(int, byte[])} with the option to keep CS# asserted
     * across the command byte and its parameters. Where the SPI driver frames
     * CS# itself the request degrades to separate CS# windows.
     *
     * @param cmd    command byte (0&ndash;255)
     * @param data   parameter bytes; may be empty
     * @param holdCs {@code true} to ask for one CS# window
     * @throws IOException on a bus error
     */
    default void sendCommand(int cmd, byte[] data, boolean holdCs) throws IOException {
        sendCommand(cmd, data);
    }

    /**
     * Send data bytes (D/C# high) as one SPI transfer. No-op when disabled.
     *
     * @param data bytes to send, e.g. a pixel plane
     * @throws IOException on a bus error
     */
    void sendData(byte[] data) throws IOException;

    /**
     * Send part of a buffer (D/C# high) without copying the rest. Inside a
     * {@link #beginWrite} window the bytes are appended to the block.
     *
     * @param data   buffer
     * @param offset first byte to send
     * @param length number of bytes to send
     * @throws IOException on a bus error
     */
    void sendData(byte[] data, int offset, int length) throws IOException;

    /**
     * Open a write window: claim the bus, assert CS# (where the connection
     * drives it), send {@code cmd} and leave D/C# high. Until {@link #endWrite}
     * only the {@code sendData}, {@code sendPixels} and {@code sendFill} methods
     * may be called; they append to one block. No-op when disabled.
     *
     * @param cmd memory-write command byte (e.g. RAMWR 0x2C), chosen by the chip driver
     * @throws IOException on a bus error
     * @throws IllegalStateException if a write window is already open
     */
    void beginWrite(int cmd) throws IOException;

    /**
     * Close the write window: release CS# and the bus. No-op without a matching
     * {@link #beginWrite}; releases even while disabled.
     *
     * @throws IOException on a pin error
     */
    void endWrite() throws IOException;

    /**
     * Send RGB565 pixels given as big-endian bytes, in the wire format {@code
     * format}; as {@link PixelFormat#RGB565} they pass through unchanged. No-op
     * when disabled.
     *
     * @param data   pixel bytes
     * @param offset first byte
     * @param length number of bytes; must be even
     * @param format wire format
     * @throws IOException on a bus error
     * @throws IllegalArgumentException if {@code length} is odd
     */
    void sendPixels(byte[] data, int offset, int length, PixelFormat format) throws IOException;

    /**
     * Send RGB565 pixels given as 16-bit values, in the wire format {@code
     * format}. No-op when disabled.
     *
     * @param data   pixel values
     * @param offset first pixel
     * @param count  number of pixels
     * @param format wire format
     * @throws IOException on a bus error
     */
    void sendPixels(short[] data, int offset, int count, PixelFormat format) throws IOException;

    /**
     * Send one colour {@code count} times without a {@code count}-sized buffer.
     * No-op when disabled.
     *
     * @param color  RGB565 value
     * @param count  number of pixels
     * @param format wire format
     * @throws IOException on a bus error
     */
    void sendFill(int color, int count, PixelFormat format) throws IOException;

    /**
     * Drive the backlight (active high). No-op without a backlight pin or when
     * disabled.
     *
     * @param on {@code true} to switch the backlight on
     * @throws IOException on a pin error
     */
    void setBacklight(boolean on) throws IOException;

    /**
     * Read bytes the controller drives after a read command (D/C# high), one
     * CS window per byte.
     *
     * @param length number of bytes
     * @return the bytes read (zeros when disabled)
     * @throws UnsupportedOperationException in {@link WireMode#SIMPLEX}
     * @throws IOException on a bus error
     */
    byte[] readData(int length) throws IOException;

    /** Resume operation (and assert the EN pin, if wired). */
    void enable();

    /** Gate all bus operations (and de-assert the EN pin, if wired). */
    void disable();

    /** @return the current software-gate state */
    boolean isEnabled();

    @Override
    void close() throws IOException;
}
