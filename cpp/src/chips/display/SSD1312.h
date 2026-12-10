#pragma once
#include <stdint.h>
#include <stddef.h>
#include "SSD1306.h"

/** @brief SSD1312 charge pump output voltages for SSD1312Full::set_charge_pump(). */
enum SSD1312PumpVoltage : uint8_t { SSD1312_PUMP_7V5 = 0, SSD1312_PUMP_8V0 = 1, SSD1312_PUMP_9V0 = 2, SSD1312_PUMP_10V0 = 3 };

/** @brief Addressing modes of the SSD1312 (there is no horizontal mode). */
enum SSD1312Addressing : uint8_t { SSD1312_ADDR_PAGE = 0, SSD1312_ADDR_VERTICAL = 1, SSD1312_ADDR_SEG_PAGE = 2 };

namespace ssd1312_detail {
/** Profile of the SSD1312: charge pump byte 0x12, 20 ms wait before the reset (t0), optional internal IREF (0xAD 0x50). */
SSD1306Profile make_profile(bool internal_iref);
}  // namespace ssd1312_detail

/** @brief SSD1312 128 x 64 OLED controller-driver — minimal interface (I²C).
 *
 *  A thin subclass of SSD1306Minimal: the framebuffer, drawing and transport are inherited. The
 *  initialization differs: a 20 ms wait (t0) before the reset pulse, the charge pump byte `0x8D 0x12` (the
 *  SSD1306's `0x14` is not valid here), `0xD9 0x22` in units of 2 DCLK and an optional internal IREF
 *  (`0xAD 0x50`). show() always uses page addressing.
 *
 *  @param connection    Connection at 0x3C or 0x3D.
 *  @param width         Visible columns, 1..128 (default 128).
 *  @param height        Rows, a multiple of 8, 16..64 (default 64).
 *  @param external_vcc  True when the board supplies VCC (charge pump stays off).
 *  @param internal_iref True to select the internal IREF at initialization.
 */
class SSD1312Minimal : public SSD1306Minimal {
public:
    SSD1312Minimal(Connection& connection, uint16_t width = 128, uint16_t height = 64, bool external_vcc = false,
                   bool internal_iref = false)
        : SSD1306Minimal(nullptr, &connection, width, height, external_vcc, ssd1312_detail::make_profile(internal_iref)) {}

protected:
    SSD1312Minimal(MonoOledBus& bus, uint16_t width, uint16_t height, bool external_vcc, bool internal_iref)
        : SSD1306Minimal(bus, width, height, external_vcc, ssd1312_detail::make_profile(internal_iref)) {}
};

/** @brief SSD1312 OLED controller-driver — full interface (I²C).
 *
 *  Extends SSD1306Full (inherited unchanged: drawing, display control, flip, start line, offset, multiplex,
 *  clock, raw commands) and overrides what differs on the SSD1312: contrast range, pre-charge units, VCOMH
 *  mask, charge pump voltages, the SEG pin configuration (set_com_config) and the addressing modes. The
 *  scrolling commands are not documented for this chip: the scroll methods return false and send nothing.
 *  New: internal IREF and command lock.
 */
class SSD1312Full : public SSD1306Full {
public:
    SSD1312Full(Connection& connection, uint16_t width = 128, uint16_t height = 64, bool external_vcc = false,
                bool internal_iref = false)
        : SSD1306Full(connection, width, height, external_vcc, ssd1312_detail::make_profile(internal_iref)) {}

    /** @brief Write the framebuffer (page or COM-Page H addressing). @return False (nothing sent) in SEG-Page mode, which is for raw data only. */
    bool show();
    /** @brief Write one framebuffer page. @return False (nothing sent) in SEG-Page mode. */
    bool show_page(uint8_t page);

    /** @brief Set the segment output current; 0x00 is invalid on this chip and is raised to 1. @param value 1..255 (reset 0x7F). */
    void set_contrast(uint8_t value);
    /** @brief Set the pre-charge phase periods in DCLK (units of 2 DCLK; odd values round up), 2..30 each (reset 4 + 4). */
    void set_precharge(uint8_t phase1, uint8_t phase2);
    /** @brief Set the VCOMH deselect level (only bits 5:4 used; 0x20 reset). */
    void set_vcomh(uint8_t value);
    /** @brief Enable or disable the internal charge pump (takes effect with the display on). */
    void set_charge_pump(bool enabled, SSD1312PumpVoltage voltage = SSD1312_PUMP_7V5);
    /** @brief Select the SEG pin configuration (0xDA; the name is kept for API compatibility): odd / even (reset) or sequential, left / right swap. */
    void set_com_config(bool alternative = true, bool swap = false);
    /** @brief Select the RAM addressing mode: page (reset), vertical (COM-Page H-mode) or SEG-Page H-mode (raw data only). */
    void set_addressing_mode(SSD1312Addressing mode);

    /** @brief Not supported (scrolling is not documented for the SSD1312): nothing is sent. @return Always false. */
    bool set_scroll_horizontal(bool, uint8_t, uint8_t, uint8_t) { return false; }
    /** @brief Not supported: nothing is sent. @return Always false. */
    bool set_scroll_vertical(bool, uint8_t, uint8_t, uint8_t, uint8_t) { return false; }
    /** @brief Not supported: nothing is sent. @return Always false. */
    bool set_scroll_area(uint8_t, uint8_t) { return false; }
    /** @brief Not supported: nothing is sent. @return Always false. */
    bool scroll_start() { return false; }
    /** @brief Not supported: nothing is sent. @return Always false. */
    bool scroll_stop() { return false; }

    /** @brief Select the internal (0xAD 0x50) or the external (0xAD 0x40) IREF; send with the display off. */
    void set_internal_iref(bool enabled);
    /** @brief Lock (0xFD 0x16) or unlock (0xFD 0x12) the command interface; while locked everything but the unlock is ignored. */
    void set_command_lock(bool lock);

protected:
    SSD1312Full(MonoOledBus& bus, uint16_t width, uint16_t height, bool external_vcc, bool internal_iref)
        : SSD1306Full(bus, width, height, external_vcc, ssd1312_detail::make_profile(internal_iref)) {}

private:
    static constexpr uint8_t MODE_SEG_PAGE = 3;
};

namespace ssd1312_detail {
/** Base-from-member: the transport must exist before the driver base class runs its initialisation. */
template <typename CONN>
struct SpiBusHolder {
    explicit SpiBusHolder(CONN& connection) : spi_bus(connection) {}
    MonoOledSpiBus<CONN> spi_bus;
};
}  // namespace ssd1312_detail

/** @brief SSD1312 over 4-wire SPI — minimal interface (see SSD1312Minimal). SPI mode 0, up to 20 MHz (4 MHz recommended).
 *  @tparam CONN Display connection class.
 */
template <typename CONN>
class SSD1312SpiMinimal : private ssd1312_detail::SpiBusHolder<CONN>, public SSD1312Minimal {
public:
    explicit SSD1312SpiMinimal(CONN& connection, uint16_t width = 128, uint16_t height = 64, bool external_vcc = false,
                               bool internal_iref = false)
        : ssd1312_detail::SpiBusHolder<CONN>(connection),
          SSD1312Minimal(this->spi_bus, width, height, external_vcc, internal_iref) {}
};

/** @brief SSD1312 over 4-wire SPI — full interface (see SSD1312Full).
 *  @tparam CONN Display connection class.
 */
template <typename CONN>
class SSD1312SpiFull : private ssd1312_detail::SpiBusHolder<CONN>, public SSD1312Full {
public:
    explicit SSD1312SpiFull(CONN& connection, uint16_t width = 128, uint16_t height = 64, bool external_vcc = false,
                            bool internal_iref = false)
        : ssd1312_detail::SpiBusHolder<CONN>(connection),
          SSD1312Full(this->spi_bus, width, height, external_vcc, internal_iref) {}
};
