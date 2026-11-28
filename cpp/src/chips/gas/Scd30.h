#pragma once
#include <stdint.h>
#include <stddef.h>
#include "../../connection/Connection.h"

/** @brief One SCD30 measurement (SCD30Minimal::read(), SCD30Full::read_measurement()). */
struct SCD30Measurement {
    float co2_ppm;        ///< CO₂ concentration, ppm
    float temperature_c;  ///< temperature, °C (temperature offset applied)
    float humidity_rh;    ///< relative humidity, %RH
};

/** @brief SCD30 NDIR CO₂, temperature and humidity sensor module (Sensirion) — minimal interface.
 *
 *  The SCD30 speaks a command protocol on I²C (fixed address 0x61): a 16-bit command is written
 *  MSB first, optionally followed by a 16-bit argument and its CRC-8; a response is read in a
 *  separate transaction at least 3 ms later as 16-bit words, each followed by a CRC-8
 *  (polynomial 0x31, init 0xFF). There is no register file, so the driver uses a plain
 *  Connection.
 *
 *  The module stretches SCL for up to about 150 ms; the I²C master must support clock
 *  stretching (otherwise lower the bus to 50 kHz or use a bit-banged bus). Keep the bus at
 *  100 kHz or below.
 *
 *  init() reads the firmware version (presence check) and the stored measurement interval,
 *  then starts the continuous measurement without pressure compensation. The settings stored in
 *  the module (interval, ASC, FRC, temperature offset, altitude) are never rewritten.
 *
 *  Errors: methods return false (or a negative / NAN value) and last_error() gives the reason
 *  (one of the ERR_* values).
 *
 *  @param connection Plain I²C Connection bound to address 0x61. The constructor does no bus
 *  access.
 */
class SCD30Minimal {
public:
    static constexpr int ERR_BUS = -1;      ///< I²C transfer failed
    static constexpr int ERR_CRC = -2;      ///< CRC-8 of a response word wrong
    static constexpr int ERR_TIMEOUT = -3;  ///< no new measurement within interval + 1 s
    static constexpr int ERR_ARG = -4;      ///< argument out of range

    static constexpr uint8_t ADDRESS = 0x61;                  ///< fixed I²C address
    static constexpr uint16_t CMD_START = 0x0010;             ///< trigger continuous measurement (pressure mbar)
    static constexpr uint16_t CMD_STOP = 0x0104;              ///< stop continuous measurement
    static constexpr uint16_t CMD_INTERVAL = 0x4600;          ///< measurement interval (s)
    static constexpr uint16_t CMD_DATA_READY = 0x0202;        ///< data ready status
    static constexpr uint16_t CMD_READ_MEASUREMENT = 0x0300;  ///< read measurement (18 bytes)
    static constexpr uint16_t CMD_ASC = 0x5306;               ///< automatic self-calibration
    static constexpr uint16_t CMD_FRC = 0x5204;               ///< forced recalibration value (ppm)
    static constexpr uint16_t CMD_TEMPERATURE_OFFSET = 0x5403;///< temperature offset (0.01 K)
    static constexpr uint16_t CMD_ALTITUDE = 0x5102;          ///< altitude compensation (m)
    static constexpr uint16_t CMD_FIRMWARE = 0xD100;          ///< firmware version
    static constexpr uint16_t CMD_SOFT_RESET = 0xD304;        ///< soft reset

    /** @brief Construct the driver (no bus access).
     *  @param connection Plain I²C Connection bound to address 0x61.
     */
    explicit SCD30Minimal(Connection& connection) : _connection(connection) {}
    virtual ~SCD30Minimal() = default;

    /** @brief Read the firmware version and the interval, then start the continuous measurement.
     *  @return true on success; false on a bus or CRC error.
     */
    bool init();

    /** @brief Wait for the next sample and read CO₂, temperature and humidity.
     *
     *  Polls the data-ready status every 100 ms for up to the measurement interval plus 1 s,
     *  reads the 18-byte measurement and verifies all six CRCs.
     *  @param out Receives the measurement (unchanged on failure).
     *  @return true on success; false on a bus error, CRC error or timeout.
     */
    bool read(SCD30Measurement& out);

    /** @brief Reason of the last failure (one of the ERR_* values, 0 = none). */
    int last_error() const { return _error; }

    /** @brief Sensirion CRC-8 (polynomial 0x31, init 0xFF; CRC(0xBEEF) = 0x92).
     *  @param data Bytes to check.
     *  @param len Number of bytes.
     *  @return The CRC.
     */
    static uint8_t crc8(const uint8_t* data, size_t len);

protected:
    Connection& _connection;
    uint16_t _interval = 2;
    uint32_t _pressurePa = 0;
    bool _running = false;
    int _error = 0;

    bool _command(uint16_t command);
    bool _commandArg(uint16_t command, uint16_t argument);
    bool _readWords(uint16_t command, uint16_t* words, size_t count);
    bool _start(uint32_t pressurePa);
    bool _dataReady(bool& ready);
    bool _readMeasurement(SCD30Measurement& out);
    bool _fail(int error) { _error = error; return false; }
};

/** @brief SCD30 full interface — extends SCD30Minimal with single values, the data-ready
 *  status, start/stop with ambient-pressure compensation, the measurement interval, automatic
 *  self-calibration, forced recalibration, the temperature offset, altitude compensation, the
 *  firmware version, soft reset and raw command access.
 *
 *  @param connection Plain I²C Connection bound to address 0x61.
 */
class SCD30Full : public SCD30Minimal {
public:
    /** @brief Construct the driver (no bus access).
     *  @param connection Plain I²C Connection bound to address 0x61.
     */
    explicit SCD30Full(Connection& connection) : SCD30Minimal(connection) {}

    /** @brief Wait for a fresh sample and return the CO₂ concentration.
     *  @return CO₂ in ppm, or NAN on failure.
     */
    float read_co2();

    /** @brief Wait for a fresh sample and return the temperature.
     *  @return Temperature in °C, or NAN on failure.
     */
    float read_temperature();

    /** @brief Wait for a fresh sample and return the relative humidity.
     *  @return Relative humidity in %RH, or NAN on failure.
     */
    float read_humidity();

    /** @brief Data-ready status (0x0202).
     *  @param ready Receives true when a new measurement can be read.
     *  @return true on success.
     */
    bool data_ready(bool& ready);

    /** @brief Read the current measurement without waiting (0x0300); call after data_ready().
     *  @param out Receives the measurement.
     *  @return true on success; false on a bus or CRC error.
     */
    bool read_measurement(SCD30Measurement& out);

    /** @brief Start the continuous measurement (0x0010).
     *  @param pressurePa Ambient pressure in Pa (70000–140000) for pressure compensation, or 0
     *  to disable it; sent as mbar rounded to the nearest 100 Pa.
     *  @return true on success; false (ERR_ARG) for an out-of-range pressure.
     */
    bool start(uint32_t pressurePa = 0);

    /** @brief Stop the continuous measurement (0x0104).
     *  @return true on success.
     */
    bool stop();

    /** @brief Set the measurement interval (0x4600, stored in non-volatile memory).
     *  @param seconds Interval, 2–1800 s.
     *  @return true on success; false (ERR_ARG) out of range.
     */
    bool set_interval(uint16_t seconds);

    /** @brief Read the measurement interval.
     *  @return Interval in s, or -1 on failure.
     */
    int32_t get_interval();

    /** @brief Enable or disable automatic self-calibration (0x5306).
     *  @param enabled true to enable (needs fresh air at least once a week).
     *  @return true on success.
     */
    bool set_auto_calibration(bool enabled);

    /** @brief Read the automatic self-calibration state.
     *  @param enabled Receives true when ASC is active.
     *  @return true on success.
     */
    bool get_auto_calibration(bool& enabled);

    /** @brief Apply a forced recalibration (0x5204) after ≥ 2 minutes at the reference.
     *  @param ppm Reference CO₂ concentration, 400–2000 ppm.
     *  @return true on success; false (ERR_ARG) out of range.
     */
    bool set_forced_calibration(uint16_t ppm);

    /** @brief Read the forced recalibration reference value.
     *  @return Reference CO₂ in ppm (default 400), or -1 on failure.
     */
    int32_t get_forced_calibration();

    /** @brief Set the temperature offset for self-heating (0x5403, 0.01 K units).
     *  @param kelvin Offset 0–655.35 K, rounded to 0.01 K; a positive offset lowers the reported
     *  temperature.
     *  @return true on success; false (ERR_ARG) out of range.
     */
    bool set_temperature_offset(float kelvin);

    /** @brief Read the temperature offset.
     *  @return Offset in K, or NAN on failure.
     */
    float get_temperature_offset();

    /** @brief Set the altitude compensation (0x5102); overridden by a non-zero start pressure.
     *  @param metres Altitude above sea level, 0–65535 m.
     *  @return true on success.
     */
    bool set_altitude(uint16_t metres);

    /** @brief Read the altitude compensation.
     *  @return Altitude in m, or -1 on failure.
     */
    int32_t get_altitude();

    /** @brief Read the firmware version (0xD100).
     *  @param major Receives the major version.
     *  @param minor Receives the minor version.
     *  @return true on success.
     */
    bool firmware_version(uint8_t& major, uint8_t& minor);

    /** @brief Restart the module (0xD304), wait 2 s and restart a running measurement with the
     *  same ambient pressure. Stored settings survive.
     *  @return true on success.
     */
    bool soft_reset();

    /** @brief Raw read: write a 16-bit command, wait 3 ms and read one CRC-checked word.
     *  @param command 16-bit command code.
     *  @return The word (0–65535), or -1 on failure.
     */
    int32_t read_word(uint16_t command);

    /** @brief Raw write: a 16-bit command with a 16-bit argument and its CRC.
     *  @param command 16-bit command code.
     *  @param value 16-bit argument.
     *  @return true on success.
     */
    bool write_word(uint16_t command, uint16_t value);
};
