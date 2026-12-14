#pragma once
#include "CharLcdConnection.h"
#include "OutputPin.h"

/** @brief Character LCD on a 4-bit parallel bus of GPIOs. Tie R/W to GND; leave D0..D3 open. */
class ParallelCharLcdConnection : public CharLcd4BitConnection {
public:
    /** @brief Construct from the output pins.
     *  @param rs        Register select.
     *  @param e         Enable.
     *  @param d4        Data bit 4.
     *  @param d5        Data bit 5.
     *  @param d6        Data bit 6.
     *  @param d7        Data bit 7.
     *  @param backlight Optional pin driving the backlight transistor (high = on).
     */
    ParallelCharLcdConnection(OutputPin& rs, OutputPin& e, OutputPin& d4, OutputPin& d5, OutputPin& d6,
                              OutputPin& d7, OutputPin* backlight = nullptr)
        : _rs(rs), _e(e), _d4(d4), _d5(d5), _d6(d6), _d7(d7), _backlightPin(backlight) {}

    /** @brief Send one byte, high nibble first. */
    void write(uint8_t value, bool rs) override {
        _rs.set(rs);
        _nibble(value >> 4);
        _nibble(value & 0x0F);
    }

    /** @brief Switch the backlight pin; ignored without one. */
    void set_backlight(bool on) override {
        _backlight = on;
        if (_backlightPin) _backlightPin->set(on);
    }

    bool has_backlight() const override { return _backlightPin != nullptr; }

protected:
    void _idle() override {
        _e.set(false);
        _rs.set(false);
        set_backlight(_backlight);
    }

    void _strobe(uint8_t nibble) override {
        _rs.set(false);
        _nibble(nibble);
    }

private:
    void _nibble(uint8_t nibble) {
        _d4.set(nibble & 0x1);
        _d5.set(nibble & 0x2);
        _d6.set(nibble & 0x4);
        _d7.set(nibble & 0x8);
        delay_us(1);
        _e.set(true);
        delay_us(1);
        _e.set(false);
        delay_us(1);
    }

    OutputPin& _rs;
    OutputPin& _e;
    OutputPin& _d4;
    OutputPin& _d5;
    OutputPin& _d6;
    OutputPin& _d7;
    OutputPin* _backlightPin;
    bool       _backlight = true;
};
