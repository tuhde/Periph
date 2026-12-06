#pragma once
#include <stdint.h>
#include <stddef.h>
#include "../../connection/Connection.h"

/** @brief PCF8577C 32/64-segment LCD direct/duplex driver (NXP) — minimal interface.
 *
 *  Drives a 32-segment direct-drive LCD. The chip is write-only over I²C
 *  (fixed address 0x3A); every transaction is [control byte] [segment byte]…,
 *  where the control byte is MODE BANK V5..V0 (direct/duplex, displayed bank,
 *  segment byte vector).
 *
 *  The constructor blanks the display in one transaction: control byte 0x00
 *  (direct drive, bank A, subaddress 0) followed by four zero bytes. Wait at
 *  least 1 ms after power-on before constructing it.
 *
 *  @param connection Plain I²C connection bound to 0x3A.
 */
class PCF8577CMinimal {
public:
    /** @brief Fixed 7-bit I²C address. */
    static constexpr uint8_t I2C_ADDRESS = 0x3A;
    /** @brief Number of segments of one device. */
    static constexpr uint8_t SEGMENTS = 32;

    /** @brief Construct the driver and blank the display. */
    explicit PCF8577CMinimal(Connection& connection);

    /** @brief Switch all segments off (one transaction). */
    void clear();

    /** @brief Switch one segment on or off; the others keep their state.
     *
     *  Updates the shadow copy and writes all four segment bytes.
     *  @param segment Segment number, 1–32 (S1–S32).
     *  @param on      true to switch the segment on.
     *  @return false (nothing sent) if @p segment is out of range. */
    bool set_segment(uint8_t segment, bool on = true);

    /** @brief Write all 32 segments in one transaction.
     *
     *  In duplex mode (Full interface) this loads backplane 1 and keeps
     *  backplane 2.
     *  @param bits 32-bit mask; bit 0 = S1 … bit 31 = S32, 1 = on. */
    void write_segments(uint32_t bits);

    /** @brief Write raw segment bytes into bank A, starting at register 0.
     *
     *  Bytes hold S1–S8, S9–S16, S17–S24, S25–S32 (bit 0 = lowest segment).
     *  @param data Segment bytes.
     *  @param len  Number of bytes, 1–4.
     *  @return false (nothing sent) if @p len is out of range. */
    bool write_raw(const uint8_t* data, size_t len);

protected:
    static constexpr uint8_t MODE_BIT = 0x80;

    Connection& _connection;
    uint8_t _mode;     ///< 0x80 for duplex, 0 for direct drive.
    uint8_t _bank;     ///< Displayed bank (direct drive), 0 or 1.
    uint8_t _sub;      ///< Cascade subaddress (control byte V5:V3).
    uint32_t _masks[2];///< Shadow of the even (bank A / BP1) and odd (bank B / BP2) registers.

    uint8_t _control(uint8_t reg) const;
    void _write_direct(uint8_t bank, uint32_t bits);
    void _write_duplex(uint32_t bp1, uint32_t bp2);
    uint32_t _shown_mask() const;
};

/** @brief PCF8577C full interface — extends Minimal with duplex drive (64
 *  segments), the two display memories, cascade subaddressing, raw writes
 *  with an explicit segment byte vector and the output-expander use.
 *
 *  The driver keeps a shadow of both memories (direct drive: bank A / B,
 *  duplex: BP1 / BP2 — the register layout is identical), so single-segment
 *  updates never read the chip. Switching MODE does not rewrite the data.
 *
 *  @param connection Plain I²C connection bound to 0x3A.
 */
class PCF8577CFull : public PCF8577CMinimal {
public:
    /** @brief Construct the driver and blank the display. */
    explicit PCF8577CFull(Connection& connection);

    /** @brief Select direct (32 segments) or duplex (64 segments) drive.
     *
     *  Sends the control byte alone; the segment registers are unchanged.
     *  @param duplex true for duplex drive (BP1 + BP2). */
    void set_mode(bool duplex);

    /** @brief Write both backplane masks (bit 0 = S1).
     *
     *  In duplex mode this is one eight-byte transaction
     *  [bp1_0, bp2_0, bp1_1, bp2_1, …]; in direct drive the data go to bank A
     *  (@p bp1) and bank B (@p bp2) in two transactions. */
    void write_duplex(uint32_t bp1, uint32_t bp2);

    /** @brief Switch one segment of one backplane on or off.
     *  @param segment   Segment number, 1–32.
     *  @param backplane 1 or 2.
     *  @param on        true to switch the segment on.
     *  @return false (nothing sent) if an argument is out of range. */
    bool set_segment_duplex(uint8_t segment, uint8_t backplane, bool on = true);

    /** @brief Load one display memory without changing which one is displayed.
     *
     *  Direct drive: bank 0 = even registers, 1 = odd registers. In duplex
     *  mode bank 0 is backplane 1 and bank 1 is backplane 2.
     *  @param bank 0 (bank A) or 1 (bank B).
     *  @param bits 32-bit mask; bit 0 = S1.
     *  @return false (nothing sent) if @p bank is out of range. */
    bool write_bank(uint8_t bank, uint32_t bits);

    /** @brief Display bank A or B (direct drive).
     *
     *  Sends the control byte alone, so the segment data stay untouched.
     *  @param bank 0 (bank A, even registers) or 1 (bank B, odd registers).
     *  @return false (nothing sent) if @p bank is out of range. */
    bool show_bank(uint8_t bank);

    /** @brief Select the cascaded device for the following writes.
     *
     *  Sets SBV bits V5:V3 of every following control byte; makes no bus
     *  access. The shadow copy is shared by all subaddresses.
     *  @param subaddress 0–7.
     *  @return false if @p subaddress is out of range. */
    bool set_subaddress(uint8_t subaddress);

    /** @brief Write raw segment bytes starting at an explicit segment byte vector.
     *
     *  The control byte carries the current MODE and BANK bits and @p sbv
     *  (V5:V0 = subaddress << 3 | register); the vector auto-increments per
     *  byte and rolls over across cascaded devices. The shadow copy is not
     *  updated. @p len 0 sends the control byte only.
     *  @param sbv  Segment byte vector, 0–63.
     *  @param data Segment bytes.
     *  @param len  Number of bytes, at most MAX_DATA.
     *  @return false (nothing sent) if an argument is out of range. */
    bool write_raw_at(uint8_t sbv, const uint8_t* data, size_t len);

    /** @brief Use the segment outputs as an I²C output expander.
     *
     *  Identical to write_segments(); a 1 drives the output active in the LCD
     *  sense (LCD bias levels apply, not logic levels).
     *  @param bits 32-bit mask; bit 0 = S1. */
    void output_expander(uint32_t bits);

    /** @brief Longest data accepted by write_raw_at() in one transaction. */
    static constexpr size_t MAX_DATA = 64;
};
