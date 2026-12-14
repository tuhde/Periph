#pragma once
#include <vector>
#include "CharLcdConnection.h"

/** @brief In-memory CharLcdConnection for unit tests — no hardware, no bus.
 *
 *  Records every call in order in events. Delays return at once.
 */
class CharLcdConnectionMock : public CharLcdConnection {
public:
    enum Kind : char { RESET_IF = 'R', INSTRUCTION = 'I', DATA = 'D', BACKLIGHT = 'B', DELAY_US = 'u', DELAY_MS = 'm' };

    struct Event {
        Kind     kind;
        uint32_t value;
        bool operator==(const Event& o) const { return kind == o.kind && value == o.value; }
    };

    std::vector<Event> events;

    /** @brief @param interfaceBits 4 or 8. @param backlight Reported backlight capability. */
    explicit CharLcdConnectionMock(uint8_t interfaceBits = 4, bool backlight = true)
        : _bits(interfaceBits), _hasBacklight(backlight) {}

    /** @brief Only the write() events, in order. */
    std::vector<Event> writes() const {
        std::vector<Event> out;
        for (const Event& e : events)
            if (e.kind == INSTRUCTION || e.kind == DATA) out.push_back(e);
        return out;
    }

    void write(uint8_t value, bool rs) override { events.push_back({ rs ? DATA : INSTRUCTION, value }); }
    void reset_interface() override { events.push_back({ RESET_IF, 0 }); }
    uint8_t interface_bits() const override { return _bits; }
    void set_backlight(bool on) override { events.push_back({ BACKLIGHT, on ? 1u : 0u }); }
    bool has_backlight() const override { return _hasBacklight; }
    void delay_us(uint32_t us) override { events.push_back({ DELAY_US, us }); }
    void delay_ms(uint32_t ms) override { events.push_back({ DELAY_MS, ms }); }

private:
    uint8_t _bits;
    bool    _hasBacklight;
};
