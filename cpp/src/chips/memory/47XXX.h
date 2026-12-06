#pragma once
#include <stdint.h>
#include <stddef.h>
#include "../../connection/RegisterConnection.h"

/** @brief 47L04/47C04/47L16/47C16 4/16 Kbit I2C EERAM — minimal interface.
 *
 * SRAM that is copied to a backup EEPROM automatically on power loss
 * (Auto-Store, needs a VCAP capacitor) and copied back at power-up. The
 * host reads and writes the SRAM at bus speed — no write cycle, no ACK
 * polling, unlimited endurance. This class only uses the SRAM address and
 * never touches the control registers; with a VCAP capacitor fitted and
 * Auto-Store enabled (factory default) the data survives power loss.
 *
 * Memory layout:
 * - 0x000-0x1FF — 512 bytes (47L04/47C04), or
 * - 0x000-0x7FF — 2,048 bytes (47L16/47C16); 2-byte big-endian address
 *
 * Default configuration (nothing is written):
 * - The whole array is addressable as raw bytes
 * - write_byte() returns as soon as the transfer completes
 * - A write to a block-protected address is NACKed by the chip (the C++
 *   connection layer does not report it)
 *
 * Out-of-range addresses are rejected without any bus traffic (C++ builds
 * without exceptions): read_byte() returns 0, write_byte() returns false.
 *
 * @param connection RegisterConnection (I²C or SMBus) constructed with
 *        regBytes = 2 at the SRAM address (0x50, 0x52, 0x54 or 0x56, set by A2:A1).
 * @param size Array size in bytes, 512 (47X04) or 2048 (47X16); any other
 *        value is treated as 512.
 */
class EERAM47XXXMinimal {
public:
    EERAM47XXXMinimal(RegisterConnection& connection, uint16_t size = 512);

    /** @brief Read a single byte (random read).
     *  @param address Memory address 0 to size-1.
     *  @return Byte value 0-255; 0 if the address is outside the array.
     */
    uint8_t read_byte(uint16_t address);

    /** @brief Write a single byte (byte write); returns when the transfer completes.
     *  @param address Memory address 0 to size-1.
     *  @param value   Byte value 0-255.
     *  @return true on success, false if the address is outside the array.
     */
    bool write_byte(uint16_t address, uint8_t value);

protected:
    RegisterConnection& _connection;
    uint16_t _size;
};

/** @brief 47XXX full interface — extends minimal with block access and control registers.
 *
 *  Adds sequential read/write/fill split into bus-sized chunks, the STATUS
 *  register (array-modified flag, Auto-Store enable, block protect, event
 *  flag) and the software Store / Recall commands. Ranges that would run
 *  past the last address are rejected (return false) instead of silently
 *  wrapping to 0x000 as the hardware would.
 *
 *  @param connection RegisterConnection (regBytes = 2) at the SRAM address (0x50-0x56).
 *  @param size       Array size in bytes, 512 or 2048.
 *  @param control    RegisterConnection (regBytes = 1) at the control register
 *                    address (0x18, 0x1A, 0x1C or 0x1E; SRAM address - 0x38).
 */
class EERAM47XXXFull : public EERAM47XXXMinimal {
public:
    EERAM47XXXFull(RegisterConnection& connection, uint16_t size, RegisterConnection& control);

    /** @brief Array size in bytes (512 or 2048). */
    uint16_t size() const { return _size; }

    /** @brief Maximum data bytes per bus transaction (default 30).
     *
     *  Arduino Wire limits a transfer to 32 bytes including the 2 address bytes.
     */
    uint8_t max_chunk() const { return _max_chunk; }

    /** @brief Set the maximum data bytes per bus transaction.
     *  @param value 1-32; values outside the range are clamped.
     */
    void set_max_chunk(uint8_t value);

    /** @brief Sequential read of @p length bytes starting at @p address.
     *  @param address Starting address.
     *  @param buf     Destination buffer (at least @p length bytes).
     *  @param length  Number of bytes to read.
     *  @return true on success, false if address…address+length is not inside the array.
     */
    bool read(uint16_t address, uint8_t* buf, uint16_t length);

    /** @brief Sequential write of @p data starting at @p address.
     *
     *  Split into transactions of at most max_chunk() bytes; each chunk is a
     *  fresh transaction with its own address bytes. No delay between chunks.
     *
     *  @param address Starting address.
     *  @param data    Bytes to write.
     *  @param length  Number of bytes from @p data to write.
     *  @return true on success, false if address…address+length is not inside the array.
     */
    bool write(uint16_t address, const uint8_t* data, uint16_t length);

    /** @brief Write @p value over a range, in max_chunk()-sized transactions.
     *  @param address Starting address.
     *  @param length  Number of bytes to fill.
     *  @param value   Byte value 0-255 (default 0).
     *  @return true on success, false if address…address+length is not inside the array.
     */
    bool fill(uint16_t address, uint16_t length, uint8_t value = 0);

    /** @brief Read the STATUS register.
     *  @return STATUS byte (bit 7 AM, bits 4:2 BP, bit 1 ASE, bit 0 EVENT).
     */
    uint8_t read_status();

    /** @brief True if the SRAM was written since the last Store/Recall (AM bit). */
    bool array_modified();

    /** @brief True if Auto-Store on power-down is enabled (ASE bit). */
    bool auto_store_enabled();

    /** @brief Enable or disable Auto-Store (read-modify-write of STATUS).
     *
     *  Waits the STATUS write cycle (TWC, 1 ms) afterwards. Disable it when
     *  no VCAP capacitor is fitted.
     *  @param enable true to enable Auto-Store.
     */
    void set_auto_store(bool enable);

    /** @brief True if a Hardware Store pulse was detected on HS (EVENT bit). */
    bool event();

    /** @brief Clear the EVENT flag (read-modify-write of STATUS, waits TWC). */
    void clear_event();

    /** @brief Block-protect setting BP2:BP0.
     *  @return 0 (none) to 7 (whole array); 1 = upper 1/64 … 6 = upper 1/2.
     */
    uint8_t block_protect();

    /** @brief Write the block-protect bits BP2:BP0 (waits TWC).
     *  @param bp 0-7 (0 none, 1 upper 1/64, 2 1/32, 3 1/16, 4 1/8, 5 1/4, 6 1/2, 7 all).
     *  @return true on success, false if @p bp is greater than 7.
     */
    bool set_block_protect(uint8_t bp);

    /** @brief Software Store (SRAM → EEPROM); waits TSTORE (8 ms for 512 bytes, 25 ms for 2048). */
    void store();

    /** @brief Software Recall (EEPROM → SRAM); waits TRECALL (2 ms for 512 bytes, 5 ms for 2048). */
    void recall();

private:
    static constexpr uint8_t REG_STATUS = 0x00;
    static constexpr uint8_t REG_COMMAND = 0x55;
    static constexpr uint8_t CMD_STORE = 0x33;
    static constexpr uint8_t CMD_RECALL = 0xDD;
    static constexpr uint8_t AM = 0x80;
    static constexpr uint8_t BP_MASK = 0x1C;
    static constexpr uint8_t ASE = 0x02;
    static constexpr uint8_t EVENT = 0x01;

    RegisterConnection& _control;
    uint8_t _max_chunk = 30;

    bool _in_range(uint16_t address, uint32_t length) const;
    void _write_status(uint8_t value);
};
