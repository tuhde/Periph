#pragma once
#include <stdint.h>
#include <stddef.h>
#include "../../connection/Connection.h"

/** @brief One SGP30 air-quality measurement (SGP30Minimal::read()). */
struct SGP30Measurement {
    uint16_t co2eq_ppm;  ///< CO₂ equivalent, ppm (400–60000)
    uint16_t tvoc_ppb;   ///< total VOC, ppb (0–60000)
};

/** @brief SGP30 MOx gas sensor (Sensirion) — TVOC and CO₂eq — minimal interface.
 *
 *  The SGP30 speaks a command protocol on I²C (fixed address 0x58): a 16-bit command is written
 *  MSB first, optionally followed by parameter words each with a CRC-8 (polynomial 0x31, init
 *  0xFF); the response is read in a separate transaction after the measurement duration as
 *  16-bit words, each followed by a CRC-8. There is no register file, so the driver uses a
 *  plain Connection.
 *
 *  The SGP30 is a 1.8 V device (VDD and VDDH 1.62–1.98 V). init() reads the serial ID
 *  (presence check) and sends Init_air_quality; call read() once per second (the caller owns
 *  the cadence). The first 15 s return 400 ppm / 0 ppb. Chip defaults (not rewritten): humidity
 *  compensation with the on-chip default 11.57 g/m³, no baseline restore.
 *
 *  Errors: methods return false (or a negative value) and last_error() gives the reason (one
 *  of the ERR_* values).
 *
 *  @param connection Plain I²C Connection bound to address 0x58. The constructor does no bus
 *  access.
 */
class SGP30Minimal {
public:
    static constexpr int ERR_BUS = -1;  ///< I²C transfer failed
    static constexpr int ERR_CRC = -2;  ///< CRC-8 of a response word wrong
    static constexpr int ERR_ARG = -4;  ///< argument out of range

    static constexpr uint8_t ADDRESS = 0x58;                        ///< fixed I²C address
    static constexpr uint16_t CMD_INIT_AIR_QUALITY = 0x2003;        ///< start the air-quality algorithm (10 ms)
    static constexpr uint16_t CMD_MEASURE_AIR_QUALITY = 0x2008;     ///< CO₂eq + TVOC (12 ms)
    static constexpr uint16_t CMD_GET_BASELINE = 0x2015;            ///< read baseline CO₂eq, TVOC (10 ms)
    static constexpr uint16_t CMD_SET_BASELINE = 0x201E;            ///< write baseline TVOC, CO₂eq (10 ms)
    static constexpr uint16_t CMD_SET_HUMIDITY = 0x2061;            ///< absolute humidity, 8.8 g/m³ (10 ms)
    static constexpr uint16_t CMD_MEASURE_TEST = 0x2032;            ///< self-test (220 ms)
    static constexpr uint16_t CMD_GET_FEATURE_SET = 0x202F;         ///< feature-set version
    static constexpr uint16_t CMD_MEASURE_RAW = 0x2050;             ///< raw H₂ + ethanol signals (25 ms)
    static constexpr uint16_t CMD_GET_SERIAL_ID = 0x3682;           ///< 48-bit serial ID (0.5 ms)
    static constexpr uint8_t GENERAL_CALL_RESET = 0x06;             ///< soft reset byte to address 0x00
    static constexpr uint16_t SELF_TEST_PASSED = 0xD400;            ///< Measure_test result when passed

    /** @brief Construct the driver (no bus access).
     *  @param connection Plain I²C Connection bound to address 0x58.
     */
    explicit SGP30Minimal(Connection& connection) : _connection(connection) {}
    virtual ~SGP30Minimal() = default;

    /** @brief Read the serial ID (presence check) and send Init_air_quality (10 ms).
     *  @return true on success; false on a bus or CRC error.
     */
    bool init();

    /** @brief Measure the air quality (Measure_air_quality, 0x2008, 12 ms) and read CO₂eq and
     *  TVOC with both CRCs checked. Call once per second.
     *  @param out Receives the measurement (unchanged on failure).
     *  @return true on success; false on a bus or CRC error.
     */
    bool read(SGP30Measurement& out);

    /** @brief Reason of the last failure (one of the ERR_* values, 0 = none). */
    int last_error() const { return _error; }

    /** @brief Sensirion CRC-8 (polynomial 0x31, init 0xFF; CRC(0xBEEF) = 0x92).
     *  @param data Bytes to check.
     *  @param len Number of bytes.
     *  @return The CRC.
     */
    static uint8_t crc8(const uint8_t* data, size_t len);

    /** @brief Absolute humidity from relative humidity and temperature.
     *  @param humidityRh Relative humidity in %RH.
     *  @param temperatureC Temperature in °C.
     *  @return Absolute humidity in g/m³.
     */
    static float absolute_humidity(float humidityRh, float temperatureC);

protected:
    Connection& _connection;
    int _error = 0;

    /** @brief Wait ms milliseconds (virtual so tests can skip the waits). */
    virtual void _delay(uint32_t ms);

    bool _command(uint16_t command, const uint16_t* words = nullptr, size_t count = 0);
    bool _readResponse(uint16_t* words, size_t count);
    bool _readWords(uint16_t command, uint16_t* words, size_t count, uint32_t delayMs);
    bool _initAirQuality();
    bool _fail(int error) { _error = error; return false; }
};

/** @brief SGP30 full interface — extends SGP30Minimal with single values, the raw H₂/ethanol
 *  signals, baseline read-out and restore, absolute-humidity compensation (direct or from
 *  relative humidity and temperature), the self-test, feature set, serial ID, the general-call
 *  soft reset and raw command access.
 *
 *  @param connection Plain I²C Connection bound to address 0x58.
 */
class SGP30Full : public SGP30Minimal {
public:
    /** @brief Construct the driver (no bus access).
     *  @param connection Plain I²C Connection bound to address 0x58.
     */
    explicit SGP30Full(Connection& connection) : SGP30Minimal(connection) {}

    /** @brief Measure and return the CO₂ equivalent (one air-quality measurement).
     *  @return CO₂eq in ppm (400–60000), or -1 on failure.
     */
    int32_t read_co2eq();

    /** @brief Measure and return the total VOC (one air-quality measurement).
     *  @return TVOC in ppb (0–60000), or -1 on failure.
     */
    int32_t read_tvoc();

    /** @brief Read the raw H₂ and ethanol signals (Measure_raw_signals, 0x2050, 25 ms);
     *  ln(c / c_ref) = (s_ref - s_out) / 512.
     *  @param h2 Receives the H₂ signal (raw ticks).
     *  @param ethanol Receives the ethanol signal (raw ticks).
     *  @return true on success.
     */
    bool read_raw(uint16_t& h2, uint16_t& ethanol);

    /** @brief Read the algorithm baseline (Get_baseline, 0x2015, 10 ms); store it in
     *  non-volatile memory and restore it with set_baseline() after init_air_quality().
     *  @param co2eq Receives the CO₂eq baseline word.
     *  @param tvoc Receives the TVOC baseline word.
     *  @return true on success.
     */
    bool get_baseline(uint16_t& co2eq, uint16_t& tvoc);

    /** @brief Restore the algorithm baseline (Set_baseline, 0x201E, 10 ms); only valid after
     *  init_air_quality(). The chip takes (TVOC, CO₂eq); the driver hides the swap.
     *  @param co2eq CO₂eq baseline word from get_baseline().
     *  @param tvoc TVOC baseline word from get_baseline().
     *  @return true on success.
     */
    bool set_baseline(uint16_t co2eq, uint16_t tvoc);

    /** @brief Set the absolute humidity for compensation (Set_humidity, 0x2061), sent as
     *  round(g/m³ × 256) (8.8 fixed point); 0 turns the compensation off.
     *  @param absoluteHumidityGM3 Absolute humidity in g/m³, 0 or 1/256–255.996.
     *  @return true on success; false (ERR_ARG) out of range.
     */
    bool set_humidity(float absoluteHumidityGM3);

    /** @brief Convert relative humidity and temperature to absolute humidity and set it:
     *  216.7 × (RH/100 × 6.112 × exp(17.62 T / (243.12 + T))) / (273.15 + T).
     *  @param humidityRh Relative humidity in %RH (0–100).
     *  @param temperatureC Temperature in °C.
     *  @return The absolute humidity sent in g/m³, or a negative value on failure.
     */
    float set_humidity_from_rh(float humidityRh, float temperatureC);

    /** @brief Send Init_air_quality (0x2003, 10 ms); restarts the 15 s initialisation phase.
     *  @return true on success.
     */
    bool init_air_quality();

    /** @brief Run the on-chip self-test (Measure_test, 0x2032, 220 ms). Production test — it
     *  disturbs the running algorithm, so call init_air_quality() afterwards.
     *  @param passed Receives true when the result is 0xD400.
     *  @return true when the test ran.
     */
    bool self_test(bool& passed);

    /** @brief Read the feature-set version (0x202F, 10 ms).
     *  @return Feature-set word (e.g. 0x0020), or -1 on failure.
     */
    int32_t feature_set();

    /** @brief Read the 48-bit serial ID (0x3682, 0.5 ms).
     *  @param serial Receives word0 << 32 | word1 << 16 | word2.
     *  @return true on success.
     */
    bool serial_id(uint64_t& serial);

    /** @brief Send the general-call soft reset (0x06 to address 0x00), wait 1 ms and re-run
     *  init_air_quality(). The reset reaches every device on the bus that supports the general
     *  call — use a dedicated bus.
     *  @param generalCall Plain Connection bound to I²C address 0x00.
     *  @return true on success.
     */
    bool soft_reset(Connection& generalCall);

    /** @brief Raw read: write a 16-bit command, wait 10 ms and read one CRC-checked word.
     *  @param command 16-bit command code.
     *  @return The word (0–65535), or -1 on failure.
     */
    int32_t read_word(uint16_t command);

    /** @brief Raw write: a 16-bit command followed by parameter words, each with its CRC
     *  appended by the driver; waits 10 ms.
     *  @param command 16-bit command code.
     *  @param data Parameter bytes without CRCs (may be nullptr when len is 0).
     *  @param len Number of bytes, even, at most 8.
     *  @return true on success; false (ERR_ARG) for an odd or too long data length.
     */
    bool write_command(uint16_t command, const uint8_t* data = nullptr, size_t len = 0);
};
