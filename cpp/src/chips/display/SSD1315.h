#pragma once
#include <stdint.h>
#include <stddef.h>
#include "SSD1306.h"

/** @brief SSD1315 charge pump output voltages for SSD1315Full::set_charge_pump(). */
enum SSD1315PumpVoltage : uint8_t { SSD1315_PUMP_7V5 = 0, SSD1315_PUMP_8V5 = 1, SSD1315_PUMP_9V0 = 2 };

/** @brief Fade / blink modes for SSD1315Full::set_fade(). */
enum SSD1315FadeMode : uint8_t { SSD1315_FADE_OFF = 0, SSD1315_FADE_FADE = 1, SSD1315_FADE_BLINK = 2 };

namespace ssd1315_detail {
/** Profile of the SSD1315: 20 ms wait before the reset (t0), optional internal IREF (-1 none, 0 = 19 uA, 1 = 30 uA). */
SSD1306Profile make_profile(int8_t internal_iref);
}  // namespace ssd1315_detail

/** @brief SSD1315 128 x 64 OLED controller-driver — minimal interface (I²C).
 *
 *  A thin subclass of SSD1306Minimal: the chip is command-compatible with the SSD1306, so the framebuffer,
 *  drawing and transport are inherited. The initialization differs in three places: a 20 ms wait (t0)
 *  before the reset pulse, the pre-charge byte `0xD9 0x22` meaning 4 + 4 DCLK (units of 2 DCLK), and an
 *  optional internal IREF (`0xAD`).
 *
 *  @param connection    Connection at 0x3C or 0x3D.
 *  @param width         Visible columns, 1..128 (default 128).
 *  @param height        Rows, a multiple of 8, 16..64 (default 64).
 *  @param external_vcc  True when the board supplies VCC (charge pump stays off).
 *  @param internal_iref -1 keeps the external IREF resistor (reset state), 0 selects the internal IREF of
 *                       19 uA, 1 the internal IREF of 30 uA; other values make valid() false.
 */
class SSD1315Minimal : public SSD1306Minimal {
public:
    SSD1315Minimal(Connection& connection, uint16_t width = 128, uint16_t height = 64, bool external_vcc = false,
                   int8_t internal_iref = -1)
        : SSD1306Minimal(nullptr, &connection, width, height, external_vcc, ssd1315_detail::make_profile(internal_iref)) {}

protected:
    SSD1315Minimal(MonoOledBus& bus, uint16_t width, uint16_t height, bool external_vcc, int8_t internal_iref)
        : SSD1306Minimal(bus, width, height, external_vcc, ssd1315_detail::make_profile(internal_iref)) {}
};

/** @brief SSD1315 OLED controller-driver — full interface (I²C).
 *
 *  Extends SSD1306Full (inherited unchanged: drawing, display control, flip, start line, offset,
 *  multiplex, clock, addressing mode, scroll area, scroll start / stop, raw commands) and overrides what
 *  differs on the SSD1315: contrast range, pre-charge units, VCOMH mask, charge pump voltages and the two
 *  column-windowed scroll setups. New: internal IREF, content scroll, fade / blink and zoom.
 */
class SSD1315Full : public SSD1306Full {
public:
    SSD1315Full(Connection& connection, uint16_t width = 128, uint16_t height = 64, bool external_vcc = false,
                int8_t internal_iref = -1)
        : SSD1306Full(connection, width, height, external_vcc, ssd1315_detail::make_profile(internal_iref)),
          _com_alternative(height > 32) {}

    /** @brief Set the segment output current; 0x00 is invalid on this chip and is raised to 1. @param value 1..255 (reset 0x7F). */
    void set_contrast(uint8_t value);
    /** @brief Set the pre-charge phase periods in DCLK (the chip counts units of 2 DCLK; odd values round up), 2..30 each (reset 4 + 4). */
    void set_precharge(uint8_t phase1, uint8_t phase2);
    /** @brief Set the VCOMH deselect level (only bits 5:4 used; 0x20 reset). */
    void set_vcomh(uint8_t value);
    /** @brief Enable or disable the internal charge pump (takes effect with the display on); 8.5 V needs VBAT >= 3.6 V, 9.0 V >= 3.8 V. */
    void set_charge_pump(bool enabled, SSD1315PumpVoltage voltage = SSD1315_PUMP_7V5);
    /** @brief Select the COM pin configuration (zoom needs the alternative one; the choice is remembered). */
    void set_com_config(bool alternative, bool remap = false);
    /** @brief Set up a continuous horizontal scroll, one column per step; @p interval is a table index 0..7 = 6, 32, 64, 128, 3, 4, 5, 2 frames. */
    void set_scroll_horizontal(bool right, uint8_t start_page, uint8_t end_page, uint8_t interval,
                               uint8_t start_col = 0, uint8_t end_col = 127);
    /** @brief Set up a vertical + horizontal scroll (@p rows 0..63 per step, @p columns 1 = also one column per step). */
    void set_scroll_vertical(bool right, uint8_t start_page, uint8_t end_page, uint8_t interval, uint8_t rows,
                             uint8_t columns = 1, uint8_t start_col = 0, uint8_t end_col = 127);
    /** @brief Select the internal (@p enabled) or external IREF; @p microamps 19 or 30. Send with the display off. */
    void set_internal_iref(bool enabled, uint8_t microamps = 19);
    /** @brief Scroll the RAM content of a window by exactly one column; waits 20 ms (two frame periods) before returning. */
    void scroll_content(bool right, uint8_t start_page, uint8_t end_page, uint8_t start_col, uint8_t end_col);
    /** @brief Fade out / blink the whole display; @p interval 0..15 (8 * (interval + 1) frames per step). */
    void set_fade(SSD1315FadeMode mode, uint8_t interval = 0);
    /** @brief Zoom in (rows 0..31 on two display rows each). @return False (nothing sent) while the sequential COM configuration is active. */
    bool set_zoom(bool on);

protected:
    SSD1315Full(MonoOledBus& bus, uint16_t width, uint16_t height, bool external_vcc, int8_t internal_iref)
        : SSD1306Full(bus, width, height, external_vcc, ssd1315_detail::make_profile(internal_iref)),
          _com_alternative(height > 32) {}

private:
    bool _com_alternative;
};

namespace ssd1315_detail {
/** Base-from-member: the transport must exist before the driver base class runs its initialisation. */
template <typename CONN>
struct SpiBusHolder {
    explicit SpiBusHolder(CONN& connection) : spi_bus(connection) {}
    MonoOledSpiBus<CONN> spi_bus;
};
}  // namespace ssd1315_detail

/** @brief SSD1315 over 4-wire SPI — minimal interface (see SSD1315Minimal). SPI mode 0, up to 10 MHz (4 MHz recommended).
 *  @tparam CONN Display connection class.
 */
template <typename CONN>
class SSD1315SpiMinimal : private ssd1315_detail::SpiBusHolder<CONN>, public SSD1315Minimal {
public:
    explicit SSD1315SpiMinimal(CONN& connection, uint16_t width = 128, uint16_t height = 64, bool external_vcc = false,
                               int8_t internal_iref = -1)
        : ssd1315_detail::SpiBusHolder<CONN>(connection),
          SSD1315Minimal(this->spi_bus, width, height, external_vcc, internal_iref) {}
};

/** @brief SSD1315 over 4-wire SPI — full interface (see SSD1315Full).
 *  @tparam CONN Display connection class.
 */
template <typename CONN>
class SSD1315SpiFull : private ssd1315_detail::SpiBusHolder<CONN>, public SSD1315Full {
public:
    explicit SSD1315SpiFull(CONN& connection, uint16_t width = 128, uint16_t height = 64, bool external_vcc = false,
                            int8_t internal_iref = -1)
        : ssd1315_detail::SpiBusHolder<CONN>(connection),
          SSD1315Full(this->spi_bus, width, height, external_vcc, internal_iref) {}
};
