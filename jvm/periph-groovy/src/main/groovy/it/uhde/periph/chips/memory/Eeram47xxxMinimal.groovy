package it.uhde.periph.chips.memory

import groovy.transform.CompileStatic
import it.uhde.periph.connection.RegisterConnection

/**
 * 47L04/47C04/47L16/47C16 — 4/16 Kbit I²C EERAM (minimal driver).
 *
 * SRAM that is copied to a backup EEPROM automatically on power loss
 * (Auto-Store, needs a VCAP capacitor) and back at power-up. SRAM accesses
 * complete at bus speed — no write cycle, no ACK polling, unlimited
 * endurance. This class only uses the SRAM address and never touches the
 * control registers.
 *
 * SRAM I²C address 0x50, 0x52, 0x54 or 0x56 (pins A2:A1). The memory address
 * is two bytes (big-endian), so the connection must be created with
 * regBytes = 2.
 *
 * Memory layout: 0x000-0x1FF (512 bytes, 47X04) or 0x000-0x7FF (2,048 bytes,
 * 47X16). Nothing is written at construction; a write to a block-protected
 * address is NACKed by the chip and surfaces as the connection's exception.
 */
@CompileStatic
class Eeram47xxxMinimal {

    protected final RegisterConnection connection
    protected final int size

    /**
     * Construct the driver. No I²C traffic occurs at construction.
     *
     * @param connection I²C connection with regBytes = 2, bound to the SRAM address
     * @param size       array size in bytes: 512 (47X04) or 2048 (47X16)
     */
    Eeram47xxxMinimal(RegisterConnection connection, int size = 512) {
        if (size != 512 && size != 2048) throw new IllegalArgumentException('size must be 512 or 2048')
        this.connection = connection
        this.size = size
    }

    /**
     * Validate a single address.
     *
     * @param address memory address
     */
    protected void checkAddress(int address) {
        if (address < 0 || address >= size) {
            throw new IllegalArgumentException('address outside array')
        }
    }

    /**
     * Read a single byte (random read).
     *
     * @param address memory address 0 to size-1
     * @return byte value 0-255
     */
    int readByte(int address) {
        checkAddress(address)
        connection.read(address, 1)[0] & 0xFF
    }

    /**
     * Write a single byte; returns when the transfer completes (no polling needed).
     *
     * @param address memory address 0 to size-1
     * @param value   byte value 0-255
     */
    void writeByte(int address, int value) {
        checkAddress(address)
        connection.write(address, [(byte) value] as byte[])
    }
}
