#pragma once
#include <stdint.h>
#include <stddef.h>
#include "../../connection/Connection.h"

/** @brief One SCD41 measurement (SCD41Minimal::read(), SCD41Full::read_measurement()). */
struct SCD41Measurement {
    float co2_ppm;        ///< CO₂ concentration, ppm
    float temperature_c;  ///< temperature, °C (temperature offset applied)
    float humidity_rh;    ///< relative humidity, %RH
};

/** @brief SCD41 photoacoustic CO₂, temperature and humidity sensor (Sensirion) — minimal
 *  interface.
 *
 *  The SCD41 speaks a command protocol on I²C (fixed address 0x62): a 16-bit command is written
 *  MSB first, optionally followed by a 16-bit argument and its CRC-8; a response is read in a
 *  separate transaction after the command execution time as 16-bit words, each followed by a
 *  CRC-8 (polynomial 0x31, init 0xFF). There is no register file, so the driver uses a plain
 *  Connection. Keep the bus at 100 kHz or below.
 *
 *  init() stops a measurement left running (500 ms), reads the serial number (presence check)
 *  and starts the standard periodic measurement (a sample every 5 s). The chip defaults
 *  (temperature offset 4 °C, altitude 0 m, ASC on) are not rewritten.
 *
 *  Errors: methods return false (or a negative / NAN value) and last_error() gives the reason
 *  (one of the ERR_* values).
 *
 *  @param connection Plain I²C Connection bound to address 0x62. The constructor does no bus
 *  access.
 */
class SCD41Minimal {
public:
    static constexpr int ERR_BUS = -1;      ///< I²C transfer failed
    static constexpr int ERR_CRC = -2;      ///< CRC-8 of a response word wrong
    static constexpr int ERR_TIMEOUT = -3;  ///< no new measurement within the timeout
    static constexpr int ERR_ARG = -4;      ///< argument out of range
    static constexpr int ERR_FRC = -5;      ///< forced recalibration failed (0xFFFF)

    static constexpr uint8_t ADDRESS = 0x62;                           ///< fixed I²C address
    static constexpr uint16_t CMD_START_PERIODIC = 0x21B1;             ///< start periodic measurement (5 s)
    static constexpr uint16_t CMD_READ_MEASUREMENT = 0xEC05;           ///< read measurement (9 bytes)
    static constexpr uint16_t CMD_STOP_PERIODIC = 0x3F86;              ///< stop periodic measurement (500 ms)
    static constexpr uint16_t CMD_SET_TEMPERATURE_OFFSET = 0x241D;     ///< temperature offset (× 65536 / 175)
    static constexpr uint16_t CMD_GET_TEMPERATURE_OFFSET = 0x2318;     ///< read temperature offset
    static constexpr uint16_t CMD_SET_ALTITUDE = 0x2427;               ///< sensor altitude (m)
    static constexpr uint16_t CMD_GET_ALTITUDE = 0x2322;               ///< read sensor altitude
    static constexpr uint16_t CMD_SET_AMBIENT_PRESSURE = 0xE000;       ///< ambient pressure (hPa)
    static constexpr uint16_t CMD_FORCED_RECALIBRATION = 0x362F;       ///< forced recalibration (400 ms)
    static constexpr uint16_t CMD_SET_ASC = 0x2416;                    ///< automatic self-calibration on/off
    static constexpr uint16_t CMD_GET_ASC = 0x2313;                    ///< read automatic self-calibration
    static constexpr uint16_t CMD_START_LOW_POWER_PERIODIC = 0x21AC;   ///< start low-power periodic (30 s)
    static constexpr uint16_t CMD_DATA_READY = 0xE4B8;                 ///< data-ready status
    static constexpr uint16_t CMD_PERSIST_SETTINGS = 0x3615;           ///< store settings in EEPROM (800 ms)
    static constexpr uint16_t CMD_SERIAL_NUMBER = 0x3682;              ///< 48-bit serial number
    static constexpr uint16_t CMD_SELF_TEST = 0x3639;                  ///< self test (10 s)
    static constexpr uint16_t CMD_FACTORY_RESET = 0x3632;              ///< factory reset (1200 ms)
    static constexpr uint16_t CMD_REINIT = 0x3646;                     ///< reload settings from EEPROM (20 ms)
    static constexpr uint16_t CMD_MEASURE_SINGLE_SHOT = 0x219D;        ///< single-shot CO₂ + T/RH (5000 ms)
    static constexpr uint16_t CMD_MEASURE_SINGLE_SHOT_RHT_ONLY = 0x2196; ///< single-shot T/RH only (50 ms)

    static constexpr uint8_t MODE_IDLE = 0;       ///< no measurement running
    static constexpr uint8_t MODE_PERIODIC = 1;   ///< standard periodic measurement
    static constexpr uint8_t MODE_LOW_POWER = 2;  ///< low-power periodic measurement

    /** @brief Construct the driver (no bus access).
     *  @param connection Plain I²C Connection bound to address 0x62.
     */
    explicit SCD41Minimal(Connection& connection) : _connection(connection) {}
    virtual ~SCD41Minimal() = default;

    /** @brief Stop a running measurement (500 ms), read the serial number and start the
     *  standard periodic measurement.
     *  @return true on success; false on a bus or CRC error.
     */
    bool init();

    /** @brief Wait for the next sample and read CO₂, temperature and humidity.
     *
     *  Polls the data-ready status every 100 ms for up to 6 s (35 s in low-power periodic
     *  mode), reads the 9-byte measurement and verifies all three CRCs.
     *  @param out Receives the measurement (unchanged on failure).
     *  @return true on success; false on a bus error, CRC error or timeout.
     */
    bool read(SCD41Measurement& out);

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
    uint8_t _mode = MODE_IDLE;
    int _error = 0;

    /** @brief Wait ms milliseconds (virtual so tests can skip the waits). */
    virtual void _delay(uint32_t ms);
    /** @brief Monotonic milliseconds (virtual so tests can fake the clock). */
    virtual uint32_t _now();

    bool _command(uint16_t command);
    bool _commandArg(uint16_t command, uint16_t argument);
    bool _readResponse(uint16_t* words, size_t count);
    bool _readWords(uint16_t command, uint16_t* words, size_t count, uint32_t delayMs = 1);
    bool _start(uint8_t mode);
    bool _stop();
    bool _dataReady(bool& ready);
    bool _readMeasurement(SCD41Measurement& out);
    bool _fail(int error) { _error = error; return false; }
};

/** @brief SCD41 full interface — extends SCD41Minimal with single values, the data-ready
 *  status, standard and low-power periodic modes, single-shot measurements, temperature offset,
 *  altitude and ambient pressure compensation, automatic self-calibration, forced
 *  recalibration, EEPROM persistence, serial number, self test, factory reset, reinit and raw
 *  command access.
 *
 *  Idle-only commands (every setter and getter except set_ambient_pressure(), plus FRC,
 *  persist, serial number, self test, factory reset, reinit and the single-shot measurements)
 *  stop a running measurement
 *  first (500 ms, the pending sample is lost) and restart it in the same mode afterwards.
 *
 *  @param connection Plain I²C Connection bound to address 0x62.
 */
class SCD41Full : public SCD41Minimal {
public:
    /** @brief Construct the driver (no bus access).
     *  @param connection Plain I²C Connection bound to address 0x62.
     */
    explicit SCD41Full(Connection& connection) : SCD41Minimal(connection) {}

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

    /** @brief Data-ready status (0xE4B8): ready when the 11 low bits are not all 0.
     *  @param ready Receives true when a new measurement can be read.
     *  @return true on success.
     */
    bool data_ready(bool& ready);

    /** @brief Read the measurement without waiting (0xEC05); call after data_ready(). Each
     *  sample can be read only once.
     *  @param out Receives the measurement.
     *  @return true on success; false on a bus or CRC error.
     */
    bool read_measurement(SCD41Measurement& out);

    /** @brief Start the standard periodic measurement (0x21B1, a sample every 5 s); a running
     *  measurement is stopped first (500 ms).
     *  @return true on success.
     */
    bool start_periodic();

    /** @brief Start the low-power periodic measurement (0x21AC, about every 30 s); a running
     *  measurement is stopped first (500 ms).
     *  @return true on success.
     */
    bool start_low_power_periodic();

    /** @brief Stop the periodic measurement (0x3F86) and wait 500 ms.
     *  @return true on success.
     */
    bool stop_periodic();

    /** @brief Single-shot CO₂, temperature and humidity measurement (0x219D, idle only).
     *
     *  A running periodic measurement is stopped first (500 ms) and restarted afterwards.
     *  Blocks 5 s, then reads the measurement. Discard the first two single-shot readings after
     *  a power-up.
     *  @param out Receives the measurement.
     *  @return true on success; false on a bus or CRC error.
     */
    bool measure_single_shot(SCD41Measurement& out);

    /** @brief Single-shot temperature and humidity measurement (0x2196, idle only).
     *
     *  A running periodic measurement is stopped first (500 ms) and restarted afterwards.
     *  Blocks 50 ms, then reads the measurement (the CO₂ word is 0 and is dropped).
     *  @param temperatureC Receives the temperature in °C.
     *  @param humidityRh Receives the relative humidity in %RH.
     *  @return true on success; false on a bus or CRC error.
     */
    bool measure_single_shot_rht_only(float& temperatureC, float& humidityRh);

    /** @brief Set the temperature offset (0x241D, idle only); only temperature and humidity
     *  are affected. Sent as round(kelvin × 65536 / 175); the chip default is 4 K.
     *  @param kelvin Offset in K, 0 to about 175.
     *  @return true on success; false (ERR_ARG) out of range.
     */
    bool set_temperature_offset(float kelvin);

    /** @brief Read the temperature offset (0x2318, idle only).
     *  @return Offset in K, or NAN on failure.
     */
    float get_temperature_offset();

    /** @brief Set the sensor altitude (0x2427, idle only).
     *  @param metres Altitude above sea level, 0–65535 m.
     *  @return true on success.
     */
    bool set_altitude(uint16_t metres);

    /** @brief Read the sensor altitude (0x2322, idle only).
     *  @return Altitude in m, or -1 on failure.
     */
    int32_t get_altitude();

    /** @brief Set the ambient pressure (0xE000, allowed during measurement); overrides the
     *  altitude compensation until the next power cycle or reinit(). Sent as
     *  round(pressurePa / 100) hPa.
     *  @param pressurePa Ambient pressure in Pa, 0–6553549.
     *  @return true on success; false (ERR_ARG) out of range.
     */
    bool set_ambient_pressure(uint32_t pressurePa);

    /** @brief Enable or disable automatic self-calibration (0x2416, idle only).
     *  @param enabled true to enable (chip default; needs fresh air at least once a week).
     *  @return true on success.
     */
    bool set_auto_calibration(bool enabled);

    /** @brief Read the automatic self-calibration state (0x2313, idle only).
     *  @param enabled Receives true when ASC is enabled.
     *  @return true on success.
     */
    bool get_auto_calibration(bool& enabled);

    /** @brief Perform a forced recalibration (0x362F, idle only, 400 ms) after > 3 minutes in
     *  the target mode at a homogeneous, known concentration.
     *  @param ppm Reference CO₂ concentration in ppm.
     *  @param correction Receives the FRC correction in ppm (response word − 0x8000).
     *  @return true on success; false (ERR_FRC) when the chip reports 0xFFFF.
     */
    bool force_recalibration(uint16_t ppm, int32_t& correction);

    /** @brief Store offset, altitude and ASC in the EEPROM (0x3615, idle only, 800 ms); the
     *  EEPROM endures at least 2000 write cycles.
     *  @return true on success.
     */
    bool persist_settings();

    /** @brief Read the 48-bit serial number (0x3682, idle only).
     *  @param serial Receives word0 << 32 | word1 << 16 | word2.
     *  @return true on success.
     */
    bool serial_number(uint64_t& serial);

    /** @brief Run the self test (0x3639, idle only, blocks 10 s).
     *  @param ok Receives true when no malfunction was detected.
     *  @return true when the test ran.
     */
    bool self_test(bool& ok);

    /** @brief Reset the EEPROM settings and the FRC/ASC history (0x3632, idle only, 1.2 s).
     *  @return true on success.
     */
    bool factory_reset();

    /** @brief Reload the settings from the EEPROM (0x3646, idle only, 20 ms).
     *  @return true on success.
     */
    bool reinit();

    /** @brief Raw read: write a 16-bit command, wait 1 ms and read one CRC-checked word. No
     *  idle handling.
     *  @param command 16-bit command code.
     *  @return The word (0–65535), or -1 on failure.
     */
    int32_t read_word(uint16_t command);

    /** @brief Raw write: a 16-bit command with a 16-bit argument and its CRC. No idle
     *  handling.
     *  @param command 16-bit command code.
     *  @param value 16-bit argument.
     *  @return true on success.
     */
    bool write_word(uint16_t command, uint16_t value);

private:
    uint8_t _idleBegin(bool& ok);
    bool _idleEnd(uint8_t mode, bool ok);
    bool _writeIdle(uint16_t command, bool hasArg, uint16_t value, uint32_t delayMs);
    bool _readIdle(uint16_t command, uint16_t* words, size_t count, uint32_t delayMs);
    bool _singleShot(uint16_t command, uint32_t delayMs, SCD41Measurement& out);
};
