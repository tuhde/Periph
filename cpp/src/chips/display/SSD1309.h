#pragma once
#include <stdint.h>
#include <stddef.h>
#include "SSD1306.h"

namespace ssd1309_detail {
/** Profile of the SSD1309: no charge pump (0x8D is never sent), oscillator 0x70, VCOMH 0x34, external VCC required. */
SSD1306Profile make_profile();
}  // namespace ssd1309_detail

/** @brief SSD1309 128 x 64 OLED controller-driver — minimal interface (I²C).
 *
 *  A thin subclass of SSD1306Minimal: the chip is command-compatible with the SSD1306, so the framebuffer,
 *  drawing and transport are inherited. The SSD1309 has no charge pump: the panel supply VCC (7..16 V)
 *  comes from the board, the `0x8D` command is never sent and @p external_vcc must stay true (false makes
 *  valid() false). The initialization writes the SSD1309 reset values (oscillator `0x70`, VCOMH `0x34`).
 *
 *  @param connection   Connection at 0x3C or 0x3D.
 *  @param width        Visible columns, 1..128 (default 128).
 *  @param height       Rows, a multiple of 8, 16..64 (default 64).
 *  @param external_vcc Must be true (the chip has no charge pump).
 */
class SSD1309Minimal : public SSD1306Minimal {
public:
    SSD1309Minimal(Connection& connection, uint16_t width = 128, uint16_t height = 64, bool external_vcc = true)
        : SSD1306Minimal(nullptr, &connection, width, height, external_vcc, ssd1309_detail::make_profile()) {}

protected:
    SSD1309Minimal(MonoOledBus& bus, uint16_t width, uint16_t height, bool external_vcc)
        : SSD1306Minimal(bus, width, height, external_vcc, ssd1309_detail::make_profile()) {}
};

/** @brief SSD1309 OLED controller-driver — full interface (I²C).
 *
 *  Extends SSD1306Full (inherited unchanged: drawing, contrast, display control, flip, start line, offset,
 *  multiplex, clock, pre-charge, COM configuration, addressing mode, scroll area, scroll start / stop, raw
 *  commands) and overrides what differs on the SSD1309: VCOMH mask, no charge pump and the two
 *  column-windowed scroll setups with their own interval table. New: content scroll, GPIO and command lock.
 */
class SSD1309Full : public SSD1306Full {
public:
    SSD1309Full(Connection& connection, uint16_t width = 128, uint16_t height = 64, bool external_vcc = true)
        : SSD1306Full(connection, width, height, external_vcc, ssd1309_detail::make_profile()) {}

    /** @brief Set the VCOMH deselect level (only bits 5:2 used; 0x34 reset). */
    void set_vcomh(uint8_t value);
    /** @brief The SSD1309 has no charge pump: nothing is sent. @return True for @p enabled = false, false (unsupported) for true. */
    bool set_charge_pump(bool enabled) { return !enabled; }
    /** @brief Set up a continuous horizontal scroll, one column per step; @p interval is a table index 0..7 = 5, 64, 128, 256, 2, 3, 4, 1 frames. */
    void set_scroll_horizontal(bool right, uint8_t start_page, uint8_t end_page, uint8_t interval,
                               uint8_t start_col = 0, uint8_t end_col = 127);
    /** @brief Set up a vertical + horizontal scroll (@p rows 0..63 per step, @p columns 1 = also one column per step). */
    void set_scroll_vertical(bool right, uint8_t start_page, uint8_t end_page, uint8_t interval, uint8_t rows,
                             uint8_t columns = 1, uint8_t start_col = 0, uint8_t end_col = 127);
    /** @brief Scroll the RAM content of a window by exactly one column; waits 20 ms (two frame periods) before returning. */
    void scroll_content(bool right, uint8_t start_page, uint8_t end_page, uint8_t start_col, uint8_t end_col);
    /** @brief Configure the GPIO pin: 0 HiZ / input off, 1 HiZ / input on, 2 output low (reset), 3 output high. */
    void set_gpio(uint8_t mode);
    /** @brief Lock (0xFD 0x16) or unlock (0xFD 0x12) the command interface; while locked everything but the unlock is ignored. */
    void set_command_lock(bool lock);

protected:
    SSD1309Full(MonoOledBus& bus, uint16_t width, uint16_t height, bool external_vcc)
        : SSD1306Full(bus, width, height, external_vcc, ssd1309_detail::make_profile()) {}
};

namespace ssd1309_detail {
/** Base-from-member: the transport must exist before the driver base class runs its initialisation. */
template <typename CONN>
struct SpiBusHolder {
    explicit SpiBusHolder(CONN& connection) : spi_bus(connection) {}
    MonoOledSpiBus<CONN> spi_bus;
};
}  // namespace ssd1309_detail

/** @brief SSD1309 over 4-wire SPI — minimal interface (see SSD1309Minimal). SPI mode 0, up to 10 MHz (4 MHz recommended).
 *  @tparam CONN Display connection class.
 */
template <typename CONN>
class SSD1309SpiMinimal : private ssd1309_detail::SpiBusHolder<CONN>, public SSD1309Minimal {
public:
    explicit SSD1309SpiMinimal(CONN& connection, uint16_t width = 128, uint16_t height = 64, bool external_vcc = true)
        : ssd1309_detail::SpiBusHolder<CONN>(connection),
          SSD1309Minimal(this->spi_bus, width, height, external_vcc) {}
};

/** @brief SSD1309 over 4-wire SPI — full interface (see SSD1309Full).
 *  @tparam CONN Display connection class.
 */
template <typename CONN>
class SSD1309SpiFull : private ssd1309_detail::SpiBusHolder<CONN>, public SSD1309Full {
public:
    explicit SSD1309SpiFull(CONN& connection, uint16_t width = 128, uint16_t height = 64, bool external_vcc = true)
        : ssd1309_detail::SpiBusHolder<CONN>(connection),
          SSD1309Full(this->spi_bus, width, height, external_vcc) {}
};
