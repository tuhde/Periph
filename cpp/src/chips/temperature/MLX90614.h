#pragma once
#include <stdint.h>
#include <stddef.h>
#include "../../connection/RegisterConnection.h"
#include "../../connection/OutputPin.h"

/** @brief MLX90614 infra-red thermometer (Melexis) — minimal interface.
 *
 *  Object temperature −70…+380 °C and ambient −40…+125 °C, 0.02 °C
 *  resolution. Every transfer is an SMBus word with a PEC (CRC-8,
 *  polynomial 0x07): read = [SA+W][cmd][Sr][SA+R][LSB][MSB][PEC]. The driver
 *  computes and verifies the PEC itself, so it needs the 7-bit slave address
 *  the connection is bound to. Keep the bus at 100 kHz or less.
 *
 *  Errors do not throw: readers return NAN (temperatures) or 0 and every
 *  public call sets lastError(); setters also return false on failure.
 *
 *  Neither the constructor nor init() accesses the bus; the factory EEPROM
 *  settings (emissivity 1.0, filters, SMBus mode) are used as they are.
 *
 *  @param connection RegisterConnection (I²C, 1-byte register address).
 *  @param address    7-bit slave address the connection uses (default 0x5A).
 */
class MLX90614Minimal {
public:
    /** @brief Factory-default 7-bit slave address. */
    static constexpr uint8_t I2C_ADDRESS = 0x5A;

    /** @brief Result of the most recent public call (see lastError()). */
    enum class Error : uint8_t {
        OK = 0,           ///< Success.
        BUS,              ///< The connection reported a failed transfer.
        PEC,              ///< PEC mismatch on a read.
        ERROR_FLAG,       ///< Bit 15 of a temperature word was set.
        SINGLE_ZONE,      ///< readObject2Temperature() on a single-zone part.
        INVALID_ARGUMENT, ///< An argument was out of range.
        PROTECTED,        ///< EEPROM cell is factory calibration or the device ID.
        EEPROM_VERIFY,    ///< Read-back after an EEPROM erase or write did not match.
        NO_WAKE_PIN,      ///< wake() without a wake pin.
    };

    explicit MLX90614Minimal(RegisterConnection& connection, uint8_t address = I2C_ADDRESS);

    /** @brief Initialise the driver; makes no bus access. */
    void init() {}

    /** @brief Read the object temperature of IR zone 1 (TOBJ1).
     *  @return Temperature in °C, or NAN on a bus error, PEC mismatch or set error flag. */
    float readObjectTemperature();

    /** @brief Result of the most recent public call.
     *  @return Error::OK on success. */
    Error lastError() const { return _error; }

    /** @brief SMBus PEC: CRC-8, polynomial x^8 + x^2 + x + 1, init 0.
     *  @param data Bytes of the transfer.
     *  @param len  Number of bytes.
     *  @return PEC byte. */
    static uint8_t crc8(const uint8_t* data, size_t len);

protected:
    static constexpr uint8_t CMD_RAM    = 0x00;
    static constexpr uint8_t CMD_EEPROM = 0x20;
    static constexpr uint8_t CMD_FLAGS  = 0xF0;
    static constexpr uint8_t CMD_SLEEP  = 0xFF;
    static constexpr uint8_t RAM_TA     = 0x06;
    static constexpr uint8_t RAM_TOBJ1  = 0x07;
    static constexpr uint8_t RAM_TOBJ2  = 0x08;

    RegisterConnection& _connection;
    uint8_t _address;
    Error _error = Error::OK;

    bool _readWord(uint8_t command, uint16_t& value);
    bool _writeWord(uint8_t command, uint16_t value);
    float _readTemperature(uint8_t ram);
};

/** @brief MLX90614 full interface — extends Minimal with ambient and
 *  second-zone temperatures, raw IR data, RAM/EEPROM access, emissivity,
 *  filters, gain, slave address, PWM range, flags, device ID, sleep and wake.
 *
 *  EEPROM changes take effect after the next power cycle.
 *
 *  @param connection RegisterConnection (I²C, 1-byte register address).
 *  @param address    7-bit slave address the connection uses (default 0x5A).
 *  @param wakePin    Optional output wired to SDA, used by wake() (nullptr if none).
 */
class MLX90614Full : public MLX90614Minimal {
public:
    /** @brief Flags bit 7: EEPROM write/erase in progress. */
    static constexpr uint16_t FLAG_EEBUSY = 0x80;
    /** @brief Flags bit 5: EEPROM double error. */
    static constexpr uint16_t FLAG_EE_DEAD = 0x20;
    /** @brief Flags bit 4: POR initialization complete. */
    static constexpr uint16_t FLAG_INIT = 0x10;

    explicit MLX90614Full(RegisterConnection& connection, uint8_t address = I2C_ADDRESS,
                          OutputPin* wakePin = nullptr);

    /** @brief Read the ambient (die) temperature (TA).
     *  @return Temperature in °C, or NAN on error. */
    float readAmbientTemperature();

    /** @brief Read the object temperature of IR zone 2 (TOBJ2, dual-zone parts).
     *  @return Temperature in °C, or NAN on error (Error::SINGLE_ZONE on single-zone parts). */
    float readObject2Temperature();

    /** @brief Read the raw data of an IR channel, sign-magnitude decoded.
     *  @param channel 1 or 2.
     *  @return Signed raw value, or 0 on error. */
    int32_t readRawIr(uint8_t channel);

    /** @brief Read one 16-bit RAM word.
     *  @param address RAM address 0x00–0x1F.
     *  @return Word value, or 0 on error. */
    uint16_t readRam(uint8_t address);

    /** @brief Read one 16-bit EEPROM word.
     *  @param address EEPROM address 0x00–0x1F.
     *  @return Word value, or 0 on error. */
    uint16_t readEeprom(uint8_t address);

    /** @brief Write one EEPROM word: erase, wait 10 ms, verify, write, wait 10 ms, verify.
     *  Refuses 0x0F, 0x19 (factory calibration) and 0x1C–0x1F (device ID).
     *  @param address EEPROM address 0x00–0x1F.
     *  @param value   Word value.
     *  @return true on success. */
    bool writeEeprom(uint8_t address, uint16_t value);

    /** @brief Read the emissivity (EEPROM 0x04 / 65535).
     *  @return Emissivity 0.0–1.0, or NAN on error. */
    float getEmissivity();

    /** @brief Write the emissivity as round(65535 × ε).
     *  @param epsilon Emissivity 0.1–1.0.
     *  @return true on success. */
    bool setEmissivity(float epsilon);

    /** @brief Read CONFIG1 (EEPROM 0x05).
     *  @return CONFIG1 word, or 0 on error. */
    uint16_t getConfig();

    /** @brief Set the FIR and IIR filters; only CONFIG1 bits 10:8 and 2:0 change.
     *  @param fir FIR length 128, 256, 512 or 1024.
     *  @param iir IIR code 0–7.
     *  @return true on success. */
    bool setFilters(uint16_t fir, uint8_t iir);

    /** @brief Set the amplifier gain; only CONFIG1 bits 13:11 change.
     *  @param code Gain code 0–7.
     *  @return true on success. */
    bool setGain(uint8_t code);

    /** @brief Read the SMBus slave address (EEPROM 0x0E bits 6:0).
     *  @return 7-bit address, or 0 on error. */
    uint8_t getAddress();

    /** @brief Write a new slave address (MSB of the word kept); used after the
     *  next power cycle, this driver keeps the current address.
     *  @param address 7-bit address 0x01–0x7F.
     *  @return true on success. */
    bool setAddress(uint8_t address);

    /** @brief Read the object temperature range TOMIN/TOMAX (PWM scaling).
     *  @param toMinC Receives the lower limit in °C.
     *  @param toMaxC Receives the upper limit in °C.
     *  @return true on success. */
    bool getRange(float& toMinC, float& toMaxC);

    /** @brief Write the object temperature range as 100 × (T + 273.15).
     *  @param toMinC Lower limit in °C.
     *  @param toMaxC Upper limit in °C (≥ toMinC).
     *  @return true on success. */
    bool setRange(float toMinC, float toMaxC);

    /** @brief Read the flags word (command 0xF0): FLAG_EEBUSY, FLAG_EE_DEAD, FLAG_INIT.
     *  @return Flags, or 0 on error. */
    uint16_t readFlags();

    /** @brief Read the 64-bit device ID from EEPROM 0x1C–0x1F (ID_0 lowest).
     *  @return ID, or 0 on error. */
    uint64_t readId();

    /** @brief Enter sleep mode (command 0xFF + PEC, about 2.5 µA); only wake()
     *  or a power cycle brings the chip back.
     *  @return true on success. */
    bool sleep();

    /** @brief Leave sleep mode: pull SDA low for 40 ms through the wake pin,
     *  then wait 250 ms for valid data.
     *  @return true on success; false with Error::NO_WAKE_PIN without a wake pin. */
    bool wake();

private:
    OutputPin* _wakePin;
};
