#pragma once
#include "CharLcdConnection.h"
#include "Connection.h"

/** @brief Character LCD controller with a native I2C interface (AiP31068, RW1063, ST7032).
 *
 *  Every byte is one I2C write of [control, value]: control 0x00 = instruction, 0x40 = data.
 *  No backlight line.
 */
class I2CCharLcdConnection : public CharLcdConnection {
public:
    /** @brief Construct.
     *  @param connection I2C connection addressed to the controller (0x3E AiP31068 / ST7032,
     *                    0x3C .. 0x3F RW1063), at most 400 kHz.
     */
    explicit I2CCharLcdConnection(Connection& connection) : _connection(connection) {}

    /** @brief Send one instruction or data byte. */
    void write(uint8_t value, bool rs) override {
        const uint8_t data[2] = { static_cast<uint8_t>(rs ? 0x40 : 0x00), value };
        _connection.write(data, 2);
    }

private:
    Connection& _connection;
};
