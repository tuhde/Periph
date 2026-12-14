#pragma once
#include <stdint.h>
#include <stddef.h>
#include "ST7565.h"

/** @brief `set_resistor_ratio` and `set_temp_compensation` on top of the shared Full methods. */
class UC1701FullCore : public ST756xFullCore {
public:
    /** @brief Set the regulator resistor ratio code 0..7 (coarse contrast, 3.77 .. 8.14).
     *  @return False if out of range or the current contrast exceeds the VLCD limit of the ratio. */
    bool set_resistor_ratio(uint8_t ratio);
    /** @brief Set the temperature compensation, -0.05 or -0.11 %/°C. @return False otherwise. */
    bool set_temp_compensation(float percent_per_c);

protected:
    using ST756xFullCore::ST756xFullCore;
};

/** @brief `set_resistor_ratio` and `set_n_line` on top of the shared Full methods. */
class NT7534FullCore : public ST756xFullCore {
public:
    /** @brief Set the regulator resistor ratio code 0..7 (coarse contrast, 3.0 .. 6.4).
     *  @return False if out of range. */
    bool set_resistor_ratio(uint8_t ratio);
    /** @brief Set N-line inversion over 1..32 lines, 0 = frame inversion. @return False if out of range. */
    bool set_n_line(uint8_t lines);

protected:
    using ST756xFullCore::ST756xFullCore;
};

/** @brief UC1701x 132 x 65 LCD controller-driver — minimal interface (4-wire SPI).
 *
 *  Drives a monochrome LCD (by default the 102 x 64 EA DOGS102) through a display connection
 *  (`DisplayConnectionBase` family): CS, D/C = CD, RES = RST. SPI mode 0. The chip cannot be read,
 *  so initialization cannot detect a missing display.
 *
 *  LCD drive voltage: V = K[resistor_ratio] * (1 - (63 - contrast) / 162) * 1.68 V, to be kept
 *  under 11.5 V: ratio 5 allows contrast up to 62, ratio 6 up to 48 and ratio 7 up to 37. A
 *  128 x 64 module needs at least width 128 and a matching column_offset (commonly 0, unverified).
 *
 *  @tparam CONN Display connection class.
 */
template <typename CONN>
class UC1701Minimal : private st7565_detail::SpiBusHolder<CONN>, public ST756xCore {
public:
    /** @brief Construct the driver and run the initialization sequence (about 220 ms).
     *  @param connection     Display connection.
     *  @param width          Visible columns, 1..132.
     *  @param height         Rows, a multiple of 8, 8..64.
     *  @param column_offset  First SEG output wired to the panel.
     *  @param bias           LCD bias, 7 or 9.
     *  @param resistor_ratio Ratio code 0..7.
     *  @param contrast       Electronic volume 0..63 (within the VLCD limit).
     *  @param seg_reverse    Reverse the SEG direction.
     *  @param com_reverse    Reverse the COM direction.
     */
    explicit UC1701Minimal(CONN& connection, uint16_t width = 102, uint16_t height = 64,
                           uint8_t column_offset = 30, uint8_t bias = 9, uint8_t resistor_ratio = 7,
                           uint8_t contrast = 16, bool seg_reverse = true, bool com_reverse = false)
        : st7565_detail::SpiBusHolder<CONN>(connection),
          ST756xCore(this->spi_bus, ST756xVariant::UC1701, width, height, column_offset, bias, resistor_ratio,
                     contrast, 4, seg_reverse, com_reverse) {}
};

/** @brief UC1701x LCD controller-driver — full interface (4-wire SPI).
 *
 *  Constructor arguments as for UC1701Minimal. sleep() enters power save, as on the other family
 *  members; before cutting power send command 0xE2 and wait 3 ms so the LCD capacitors discharge.
 *
 *  @tparam CONN Display connection class.
 */
template <typename CONN>
class UC1701Full : private st7565_detail::SpiBusHolder<CONN>, public UC1701FullCore {
public:
    explicit UC1701Full(CONN& connection, uint16_t width = 102, uint16_t height = 64,
                        uint8_t column_offset = 30, uint8_t bias = 9, uint8_t resistor_ratio = 7,
                        uint8_t contrast = 16, bool seg_reverse = true, bool com_reverse = false)
        : st7565_detail::SpiBusHolder<CONN>(connection),
          UC1701FullCore(this->spi_bus, ST756xVariant::UC1701, width, height, column_offset, bias, resistor_ratio,
                         contrast, 4, seg_reverse, com_reverse) {}
};

/** @brief NT7534 132 x 65 LCD controller-driver — minimal interface (4-wire SPI).
 *
 *  LCD drive voltage: V = K[resistor_ratio] * (1 - (63 - contrast) / 162) * 2.1 V with
 *  K = 3.0 .. 6.0 (codes 0..6) and 6.4 (code 7). The default geometry and orientation are not
 *  verified on a module.
 *
 *  @tparam CONN Display connection class.
 */
template <typename CONN>
class NT7534Minimal : private st7565_detail::SpiBusHolder<CONN>, public ST756xCore {
public:
    /** @brief Construct the driver and run the initialization sequence (about 100 ms).
     *  Arguments as for UC1701Minimal. */
    explicit NT7534Minimal(CONN& connection, uint16_t width = 128, uint16_t height = 64,
                           uint8_t column_offset = 0, uint8_t bias = 9, uint8_t resistor_ratio = 4,
                           uint8_t contrast = 32, bool seg_reverse = false, bool com_reverse = true)
        : st7565_detail::SpiBusHolder<CONN>(connection),
          ST756xCore(this->spi_bus, ST756xVariant::NT7534, width, height, column_offset, bias, resistor_ratio,
                     contrast, 4, seg_reverse, com_reverse) {}
};

/** @brief NT7534 LCD controller-driver — full interface (4-wire SPI).
 *
 *  Constructor arguments as for NT7534Minimal.
 *
 *  @tparam CONN Display connection class.
 */
template <typename CONN>
class NT7534Full : private st7565_detail::SpiBusHolder<CONN>, public NT7534FullCore {
public:
    explicit NT7534Full(CONN& connection, uint16_t width = 128, uint16_t height = 64,
                        uint8_t column_offset = 0, uint8_t bias = 9, uint8_t resistor_ratio = 4,
                        uint8_t contrast = 32, bool seg_reverse = false, bool com_reverse = true)
        : st7565_detail::SpiBusHolder<CONN>(connection),
          NT7534FullCore(this->spi_bus, ST756xVariant::NT7534, width, height, column_offset, bias, resistor_ratio,
                         contrast, 4, seg_reverse, com_reverse) {}
};
