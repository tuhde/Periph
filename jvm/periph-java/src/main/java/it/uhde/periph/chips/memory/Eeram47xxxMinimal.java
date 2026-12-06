package it.uhde.periph.chips.memory;

import it.uhde.periph.connection.RegisterConnection;

import java.io.IOException;

/**
 * 47L04/47C04/47L16/47C16 — 4/16 Kbit I²C EERAM (minimal driver).
 *
 * <p>SRAM that is copied to a backup EEPROM automatically on power loss
 * (Auto-Store, needs a VCAP capacitor) and back at power-up. SRAM accesses
 * complete at bus speed — no write cycle, no ACK polling, unlimited
 * endurance. This class only uses the SRAM address and never touches the
 * control registers.
 *
 * <p>SRAM I²C address 0x50, 0x52, 0x54 or 0x56 (pins A2:A1). The memory
 * address is two bytes (big-endian), so the connection must be created with
 * {@code regBytes} = 2.
 *
 * <h2>Memory layout</h2>
 * <ul>
 *   <li>0x000-0x1FF — 512 bytes (47L04/47C04)</li>
 *   <li>0x000-0x7FF — 2,048 bytes (47L16/47C16)</li>
 * </ul>
 *
 * <h2>Configuration defaults</h2>
 * <ul>
 *   <li>Nothing is written; with a VCAP capacitor fitted and Auto-Store enabled (factory default) data survives power loss</li>
 *   <li>{@link #writeByte(int, int)} returns as soon as the transfer completes</li>
 *   <li>A write to a block-protected address is NACKed by the chip and surfaces as an {@link IOException}</li>
 * </ul>
 */
public class Eeram47xxxMinimal {

    protected final RegisterConnection connection;
    protected final int size;

    /**
     * Construct the driver. No I²C traffic occurs at construction.
     *
     * @param connection I²C connection with {@code regBytes} = 2, bound to the SRAM address
     * @param size       array size in bytes: 512 (47X04) or 2048 (47X16)
     * @throws IllegalArgumentException if size is neither 512 nor 2048
     */
    public Eeram47xxxMinimal(RegisterConnection connection, int size) {
        if (size != 512 && size != 2048) throw new IllegalArgumentException("size must be 512 or 2048");
        this.connection = connection;
        this.size = size;
    }

    /**
     * Construct the driver for a 512-byte part (47L04/47C04).
     *
     * @param connection I²C connection with {@code regBytes} = 2, bound to the SRAM address
     */
    public Eeram47xxxMinimal(RegisterConnection connection) {
        this(connection, 512);
    }

    /**
     * Validate a single address.
     *
     * @param address memory address
     * @throws IllegalArgumentException if outside the array
     */
    protected void checkAddress(int address) {
        if (address < 0 || address >= size) {
            throw new IllegalArgumentException("address outside array");
        }
    }

    /**
     * Read a single byte (random read).
     *
     * @param address memory address 0 to size-1
     * @return byte value 0-255
     * @throws IOException on I²C error
     * @throws IllegalArgumentException if the address is out of range
     */
    public int readByte(int address) throws IOException {
        checkAddress(address);
        return connection.read(address, 1)[0] & 0xFF;
    }

    /**
     * Write a single byte; returns when the transfer completes (no polling needed).
     *
     * @param address memory address 0 to size-1
     * @param value   byte value 0-255
     * @throws IOException on I²C error (including a NACK on a protected address)
     * @throws IllegalArgumentException if the address is out of range
     */
    public void writeByte(int address, int value) throws IOException {
        checkAddress(address);
        connection.write(address, new byte[]{(byte) value});
    }
}
