#pragma once
#include <stdint.h>
#include <stddef.h>
#include "../../connection/RegisterConnection.h"

/** @brief Operating mode of the MLX90632 (REG_CONTROL bits 2:1). */
enum class Mlx90632Mode : uint8_t {
    HALT = 0,        ///< Halt (EEPROM operations).
    SLEEP_STEP = 1,  ///< Sleeping step mode.
    STEP = 2,        ///< Step mode.
    CONTINUOUS = 3,  ///< Continuous mode (default).
};

/** @brief MLX90632 far-infrared thermometer (Melexis) — minimal interface.
 *
 *  Factory-calibrated contactless thermometer: object and sensor (ambient)
 *  temperature. Registers are 16-bit big-endian words at 16-bit addresses:
 *  the connection must be created with a register width of 2. Raw RAM words
 *  are converted with the EEPROM calibration constants (ambient: second-order
 *  polynomial; object: Stefan–Boltzmann equation, three iterations).
 *
 *  Errors do not throw: readers return NAN (temperatures) or 0 and every
 *  public call sets lastError(); the other calls return false on failure.
 *
 *  The constructor makes no bus access. init() waits for the EEPROM copy,
 *  reads the calibration constants once and sets brown_out; the chip stays in
 *  its default continuous medical/standard measurement at the EEPROM refresh
 *  rate, emissivity 1.0.
 *
 *  @param connection RegisterConnection (I²C, 2-byte register address).
 */
class Mlx90632Minimal {
public:
    /** @brief Default 7-bit slave address (ADDR low; 0x3B with ADDR high). */
    static constexpr uint8_t I2C_ADDRESS = 0x3A;

    /** @brief Result of the most recent public call (see lastError()). */
    enum class Error : uint8_t {
        OK = 0,           ///< Success.
        BUS,              ///< The connection reported a failed transfer.
        TIMEOUT,          ///< No new data within 7 s.
        EEPROM_BUSY,      ///< The EEPROM stayed busy for 500 ms.
        INVALID_ARGUMENT, ///< An argument was out of range.
        EEPROM_GUARD,     ///< setRefreshRate() without allowEepromWrite.
        PROTECTED,        ///< writeRegister() into the EEPROM region 0x2400–0x24FF.
    };

    /** @brief Create the driver; makes no bus access.
     *  @param connection RegisterConnection with a 2-byte register address. */
    explicit Mlx90632Minimal(RegisterConnection& connection) : _connection(connection) {}

    /** @brief Wait for the EEPROM, read the calibration constants and set brown_out.
     *  @return true on success. */
    bool init();

    /** @brief Wait for new data, read cycle_position and the RAM words, clear new_data and convert.
     *  @param objectC  Receives the object temperature in °C.
     *  @param ambientC Receives the ambient (sensor) temperature in °C.
     *  @return true on success. */
    bool read(float& objectC, float& ambientC);

    /** @brief Result of the most recent public call.
     *  @return Error::OK on success. */
    Error lastError() const { return _error; }

protected:
    RegisterConnection& _connection;
    Error _error = Error::OK;
    double _emissivity = 1.0;
    bool _extended = false;
    double _pR = 0, _pG = 1, _pT = 0, _pO = 0, _ea = 1, _eb = 0, _fa = 1, _fb = 0, _ga = 0,
           _gb = 0, _ka = 0, _ha = 1, _hb = 0;

    bool _readWords(uint16_t address, uint16_t* words, size_t count);
    bool _readWord(uint16_t address, uint16_t& value) { return _readWords(address, &value, 1); }
    bool _writeWord(uint16_t address, uint16_t value);
    bool _waitEeprom();
    bool _initDevice();
    bool _waitNewData();
    uint8_t _ram(int16_t* out);
    bool _clearNewData();
    bool _acquire(uint8_t& position, int16_t* ram);
    void _compute(uint8_t position, const int16_t* ram, float& objectC, float& ambientC) const;
};

/** @brief MLX90632 full interface — extends Minimal with single temperatures,
 *  raw RAM, status flags, emissivity, operating mode, step measurements,
 *  measurement type, refresh rate (EEPROM), IDs, reset and raw registers. */
class Mlx90632Full : public Mlx90632Minimal {
public:
    /** @brief Create the driver; makes no bus access.
     *  @param connection RegisterConnection with a 2-byte register address. */
    explicit Mlx90632Full(RegisterConnection& connection) : Mlx90632Minimal(connection) {}

    /** @brief Read the object temperature (reads the full RAM set).
     *  @return Temperature in °C, or NAN on error. */
    float readObject();

    /** @brief Read the sensor (ambient) temperature (reads the full RAM set).
     *  @return Temperature in °C, or NAN on error. */
    float readAmbient();

    /** @brief Read the current RAM words without waiting for new data.
     *  @param out Receives RAM_4–RAM_9 (6 words) or, in extended range, RAM_52–RAM_60 (9 words); at least 9 entries.
     *  @return Number of words written, 0 on error. */
    uint8_t readRaw(int16_t* out);

    /** @brief Report REG_STATUS.new_data.
     *  @return true when new data is ready (false on error). */
    bool newData();

    /** @brief Clear REG_STATUS.new_data (read-modify-write).
     *  @return true on success. */
    bool clearNewData();

    /** @brief Read REG_STATUS[6:2], the table position of the latest measurement.
     *  @return Cycle position (1 or 2 for the medical/standard table), 0 on error. */
    uint8_t cyclePosition();

    /** @brief Set the driver-side emissivity used in the object formula.
     *  @param epsilon Emissivity, 0.1–1.0.
     *  @return false (INVALID_ARGUMENT) when out of range. */
    bool setEmissivity(float epsilon);

    /** @brief Emissivity used in the object formula.
     *  @return Emissivity, 0.1–1.0. */
    float getEmissivity() const { return (float)_emissivity; }

    /** @brief Set REG_CONTROL.mode.
     *  @param mode Operating mode.
     *  @return true on success. */
    bool setMode(Mlx90632Mode mode);

    /** @brief Run a measurement in a step mode: two soc triggers, each awaited through new_data.
     *  @param objectC  Receives the object temperature in °C.
     *  @param ambientC Receives the ambient temperature in °C.
     *  @return true on success. */
    bool measureOnce(float& objectC, float& ambientC);

    /** @brief Switch between the medical/standard and the extended-range measurement.
     *
     *  Addressed reset, halt with the new meas_select, then the previous mode
     *  is restored. Extended range exists only on the medical version; lasts
     *  until the next reset.
     *  @param extended true for the extended range.
     *  @return true on success. */
    bool setMeasurementType(bool extended);

    /** @brief Write the medical/standard refresh rate to EE_MEAS_1/EE_MEAS_2 (EEPROM).
     *
     *  Words that already hold the rate are not rewritten; the device is halted
     *  during the erase/write and its mode restored.
     *  @param hertz            0.5, 1, 2, 4, 8, 16, 32 or 64.
     *  @param allowEepromWrite Must be true; guards against accidental EEPROM writes.
     *  @return true on success. */
    bool setRefreshRate(float hertz, bool allowEepromWrite = false);

    /** @brief Read the medical/standard refresh rate from EE_MEAS_1.
     *  @return Refresh rate in Hz, or NAN on error. */
    float getRefreshRate();

    /** @brief Read EE_PRODUCT_CODE (sensor version and field of view).
     *  @return Product code, 0 on error. */
    uint16_t productCode();

    /** @brief Read the unique chip ID words ID0–ID2.
     *  @param id Receives three 16-bit words.
     *  @return true on success. */
    bool chipId(uint16_t id[3]);

    /** @brief Addressed reset (0x3005 ← 0x0006), wait, then re-initialise.
     *  @return true on success. */
    bool softReset();

    /** @brief Read a raw 16-bit word (diagnostics).
     *  @param address 16-bit register address.
     *  @return Register value, 0 on error. */
    uint16_t readRegister(uint16_t address);

    /** @brief Write a raw 16-bit word (diagnostics); the EEPROM region 0x2400–0x24FF is refused.
     *  @param address 16-bit register address.
     *  @param value   16-bit value.
     *  @return true on success. */
    bool writeRegister(uint16_t address, uint16_t value);

private:
    bool _writeEeprom(uint16_t address, uint16_t value);
};
