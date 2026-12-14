#pragma once
#include "CharLcdConnection.h"
#include "Connection.h"

/** @brief Character LCD behind a PCF8574 I2C backpack.
 *
 *  Each byte written to the expander sets all eight outputs, so one instruction or data byte is
 *  one I2C write transaction of 4 bytes (5 when RS changes).
 */
class PCF8574CharLcdConnection : public CharLcd4BitConnection {
public:
    /** @brief Expander bit number (0..7) of each signal; the defaults match common backpacks. */
    struct Pins {
        uint8_t rs = 0;
        uint8_t rw = 1;         ///< always written 0
        uint8_t e = 2;
        uint8_t backlight = 3;
        uint8_t d4 = 4;
        uint8_t d5 = 5;
        uint8_t d6 = 6;
        uint8_t d7 = 7;
    };

    /** @brief Construct with the default backpack wiring.
     *  @param connection I2C connection addressed to the expander (0x27 PCF8574, 0x3F PCF8574A).
     */
    explicit PCF8574CharLcdConnection(Connection& connection) : _connection(connection), _pins() {}

    /** @brief Construct with a custom wiring. */
    PCF8574CharLcdConnection(Connection& connection, const Pins& pins) : _connection(connection), _pins(pins) {}

    /** @brief Send one byte as two nibbles in a single I2C transaction. */
    void write(uint8_t value, bool rs) override {
        const uint8_t e = static_cast<uint8_t>(1u << _pins.e);
        const uint8_t high = _byte(value >> 4, rs);
        const uint8_t low = _byte(value & 0x0F, rs);
        uint8_t data[5];
        size_t n = 0;
        if (static_cast<int8_t>(rs ? 1 : 0) != _rs) data[n++] = high;   // RS setup time before E rises
        data[n++] = static_cast<uint8_t>(high | e);
        data[n++] = high;
        data[n++] = static_cast<uint8_t>(low | e);
        data[n++] = low;
        _rs = rs ? 1 : 0;
        _connection.write(data, n);
    }

    /** @brief Switch the backlight at once, keeping RS and holding E low. */
    void set_backlight(bool on) override {
        _backlight = on;
        const uint8_t value = _byte(0, _rs == 1);
        _connection.write(&value, 1);
    }

    bool has_backlight() const override { return true; }

protected:
    void _idle() override {
        _rs = 0;
        const uint8_t value = _byte(0, false);
        _connection.write(&value, 1);
    }

    void _strobe(uint8_t nibble) override {
        const uint8_t value = _byte(nibble, false);
        const uint8_t data[2] = { static_cast<uint8_t>(value | (1u << _pins.e)), value };
        _connection.write(data, 2);
    }

private:
    uint8_t _byte(uint8_t nibble, bool rs) const {
        uint8_t value = 0;
        if (rs) value |= static_cast<uint8_t>(1u << _pins.rs);
        if (_backlight) value |= static_cast<uint8_t>(1u << _pins.backlight);
        if (nibble & 0x1) value |= static_cast<uint8_t>(1u << _pins.d4);
        if (nibble & 0x2) value |= static_cast<uint8_t>(1u << _pins.d5);
        if (nibble & 0x4) value |= static_cast<uint8_t>(1u << _pins.d6);
        if (nibble & 0x8) value |= static_cast<uint8_t>(1u << _pins.d7);
        return value;
    }

    Connection& _connection;
    Pins        _pins;
    int8_t      _rs = -1;          // RS level on the expander outputs, -1 = unknown
    bool        _backlight = true;
};
