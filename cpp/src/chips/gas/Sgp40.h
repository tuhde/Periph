#pragma once
#include <stdint.h>
#include <stddef.h>
#include "../../connection/Connection.h"

/** @brief Sensirion Gas Index Algorithm (VOC variant, default tuning).
 *
 *  Port of Sensirion's open-source reference implementation
 *  (https://github.com/Sensirion/gas-index-algorithm, version 3.2.0):
 *
 *  Copyright (c) 2022, Sensirion AG. All rights reserved.
 *  BSD 3-Clause License — redistribution and use in source and binary forms, with or without
 *  modification, are permitted provided that the copyright notice, the list of conditions and
 *  the disclaimer of the BSD 3-Clause License are retained; the name of Sensirion AG may not
 *  be used to endorse derived products without permission.
 *
 *  Feed one raw sample per second to process(). Index 100 is the typical indoor level, the
 *  learning time is 12 h and the first 46 samples (initial blackout) return 0.
 */
class GasIndexAlgorithm {
public:
    /** @brief Construct and initialise the algorithm state. */
    GasIndexAlgorithm() { reset(); }

    /** @brief Re-initialise all state (drops the learned baseline; the blackout restarts). */
    void reset();

    /** @brief Feed one raw sample (one per second) and return the VOC Index.
     *  @param sraw SRAW_VOC ticks (0–65535).
     *  @return 0 during the initial blackout, otherwise 1–500.
     */
    int32_t process(int32_t sraw);

private:
    float _uptime, _sraw, _gasIndex;
    bool _initialized;
    float _mean, _srawOffset, _std;
    float _gammaMean, _gammaVariance, _gammaInitialMean, _gammaInitialVariance;
    float _gMean, _gVariance, _uptimeGamma, _uptimeGating, _gatingDurationMinutes;
    float _moxStd, _moxMean;
    float _a1, _a2, _x1, _x2, _x3;
    bool _lpInitialized;

    void _calculateGamma();
    void _estimatorProcess(float sraw);
    float _lowpass(float sample);
};

/** @brief One SGP40 measurement (SGP40Minimal::read()). */
struct SGP40Measurement {
    uint16_t voc_raw;    ///< SRAW_VOC ticks (0–65535)
    int32_t voc_index;   ///< VOC Index: 0 during the initial blackout, otherwise 1–500
};

/** @brief SGP40 MOx VOC sensor (Sensirion) — raw signal and VOC Index — minimal interface.
 *
 *  The SGP40 speaks a command protocol on I²C (fixed address 0x59): a 16-bit command is written
 *  MSB first, optionally followed by parameter words each with a CRC-8 (polynomial 0x31, init
 *  0xFF); commands themselves carry no CRC. The response is read in a separate transaction
 *  after the measurement duration as 16-bit words, each followed by a CRC-8. There is no
 *  register file, so the driver uses a plain Connection.
 *
 *  init() reads the serial number (presence check); no measurement is started (the hotplate
 *  starts with the first read()). Call read() once per second (the caller owns the cadence).
 *  Defaults: compensation 50 %RH / 25 °C, Gas Index Algorithm with default tuning.
 *
 *  Errors: methods return false (or a negative value) and last_error() gives the reason (one
 *  of the ERR_* values).
 *
 *  @param connection Plain I²C Connection bound to address 0x59. The constructor does no bus
 *  access.
 */
class SGP40Minimal {
public:
    static constexpr int ERR_BUS = -1;  ///< I²C transfer failed
    static constexpr int ERR_CRC = -2;  ///< CRC-8 of a response word wrong
    static constexpr int ERR_ARG = -4;  ///< argument out of range

    static constexpr uint8_t ADDRESS = 0x59;                  ///< fixed I²C address
    static constexpr uint16_t CMD_MEASURE_RAW = 0x260F;       ///< raw VOC signal with compensation (30 ms)
    static constexpr uint16_t CMD_SELF_TEST = 0x280E;         ///< hotplate / MOX self-test (320 ms)
    static constexpr uint16_t CMD_HEATER_OFF = 0x3615;        ///< hotplate off (1 ms)
    static constexpr uint16_t CMD_GET_SERIAL_NUMBER = 0x3682; ///< 48-bit serial number (1 ms)
    static constexpr uint8_t GENERAL_CALL_RESET = 0x06;       ///< soft reset byte to address 0x00
    static constexpr uint8_t SELF_TEST_PASSED = 0xD4;         ///< self-test result byte when passed

    /** @brief Construct the driver (no bus access).
     *  @param connection Plain I²C Connection bound to address 0x59.
     */
    explicit SGP40Minimal(Connection& connection) : _connection(connection) {}
    virtual ~SGP40Minimal() = default;

    /** @brief Read the serial number (presence check); no measurement is started.
     *  @return true on success; false on a bus or CRC error.
     */
    bool init();

    /** @brief Measure the VOC signal (0x260F with the stored compensation, 30 ms) and return
     *  the raw ticks and the VOC Index. Call once per second; the first 46 samples (initial
     *  blackout) report a VOC Index of 0. On failure the algorithm is not advanced.
     *  @param out Receives the measurement (unchanged on failure).
     *  @return true on success; false on a bus or CRC error.
     */
    bool read(SGP40Measurement& out);

    /** @brief Reason of the last failure (one of the ERR_* values, 0 = none). */
    int last_error() const { return _error; }

    /** @brief Sensirion CRC-8 (polynomial 0x31, init 0xFF; CRC(0xBEEF) = 0x92).
     *  @param data Bytes to check.
     *  @param len Number of bytes.
     *  @return The CRC.
     */
    static uint8_t crc8(const uint8_t* data, size_t len);

    /** @brief Convert relative humidity and temperature to the two 16-bit compensation ticks.
     *  @param humidityRh Relative humidity in %RH (clamped to 0–100).
     *  @param temperatureC Temperature in °C (clamped to -45–130).
     *  @param rhTicks Receives round(RH × 65535 / 100).
     *  @param tTicks Receives round((T + 45) × 65535 / 175).
     */
    static void compensation_ticks(float humidityRh, float temperatureC, uint16_t& rhTicks, uint16_t& tTicks);

protected:
    Connection& _connection;
    int _error = 0;
    GasIndexAlgorithm _algorithm;
    uint16_t _rhTicks = 0x8000;
    uint16_t _tTicks = 0x6666;

    /** @brief Wait ms milliseconds (virtual so tests can skip the waits). */
    virtual void _delay(uint32_t ms);

    bool _command(uint16_t command, const uint16_t* words = nullptr, size_t count = 0);
    bool _readResponse(uint16_t* words, size_t count);
    bool _readWords(uint16_t command, uint16_t* words, size_t count, uint32_t delayMs,
                    const uint16_t* params = nullptr, size_t paramCount = 0);
    bool _measureRaw(uint16_t rhTicks, uint16_t tTicks, uint16_t& raw);
    bool _fail(int error) { _error = error; return false; }
};

/** @brief SGP40 full interface — extends SGP40Minimal with raw and index reads that take live
 *  humidity/temperature, algorithm reset, stored compensation, the self-test, heater off, the
 *  serial number, the general-call soft reset and raw command access.
 *
 *  @param connection Plain I²C Connection bound to address 0x59.
 */
class SGP40Full : public SGP40Minimal {
public:
    /** @brief Construct the driver (no bus access).
     *  @param connection Plain I²C Connection bound to address 0x59.
     */
    explicit SGP40Full(Connection& connection) : SGP40Minimal(connection) {}

    /** @brief Read one raw VOC signal with the stored compensation (default 50 %RH / 25 °C);
     *  the Gas Index Algorithm is not advanced (0x260F, 30 ms).
     *  @param raw Receives SRAW_VOC ticks.
     *  @return true on success.
     */
    bool read_raw(uint16_t& raw);

    /** @brief Read one raw VOC signal with live humidity and temperature for this measurement.
     *  @param raw Receives SRAW_VOC ticks.
     *  @param humidityRh Relative humidity in %RH (0–100).
     *  @param temperatureC Temperature in °C (-45–130).
     *  @return true on success.
     */
    bool read_raw(uint16_t& raw, float humidityRh, float temperatureC);

    /** @brief Read one raw sample with the stored compensation and return the VOC Index
     *  (advances the algorithm once).
     *  @param index Receives the VOC Index (0 during the blackout, otherwise 1–500).
     *  @return true on success.
     */
    bool read_voc_index(int32_t& index);

    /** @brief Read one raw sample with live humidity/temperature and return the VOC Index.
     *  @param index Receives the VOC Index.
     *  @param humidityRh Relative humidity in %RH (0–100).
     *  @param temperatureC Temperature in °C (-45–130).
     *  @return true on success.
     */
    bool read_voc_index(int32_t& index, float humidityRh, float temperatureC);

    /** @brief Re-initialise the Gas Index Algorithm (drops the learned baseline; the blackout
     *  restarts).
     */
    void reset_algorithm() { _algorithm.reset(); }

    /** @brief Store the compensation used by later read/read_raw/read_voc_index calls.
     *  @param humidityRh Relative humidity in %RH (0–100).
     *  @param temperatureC Temperature in °C (-45–130).
     */
    void set_compensation(float humidityRh, float temperatureC);

    /** @brief Restore the default compensation (50 %RH, 25 °C). */
    void clear_compensation();

    /** @brief Run the hotplate/MOX self-test (0x280E, 320 ms).
     *  @param passed Receives true when the result byte is 0xD4.
     *  @return true when the test ran.
     */
    bool self_test(bool& passed);

    /** @brief Turn the hotplate off (0x3615); the next measurement restarts it (allow warm-up).
     *  @return true on success.
     */
    bool heater_off();

    /** @brief Read the 48-bit serial number (0x3682).
     *  @param serial Receives word0 << 32 | word1 << 16 | word2.
     *  @return true on success.
     */
    bool serial_number(uint64_t& serial);

    /** @brief Send the general-call soft reset (0x06 to address 0x00), wait 1 ms and clear the
     *  algorithm state. The reset reaches every device on the bus that supports the general
     *  call — use a dedicated bus.
     *  @param generalCall Plain Connection bound to I²C address 0x00.
     *  @return true on success.
     */
    bool soft_reset(Connection& generalCall);

    /** @brief Raw read: write a 16-bit command, wait 30 ms and read one CRC-checked word.
     *  @param command 16-bit command code.
     *  @return The word (0–65535), or -1 on failure.
     */
    int32_t read_word(uint16_t command);

    /** @brief Raw write: a 16-bit command followed by parameter words, each with its CRC
     *  appended by the driver; waits 1 ms.
     *  @param command 16-bit command code.
     *  @param data Parameter bytes without CRCs (may be nullptr when len is 0).
     *  @param len Number of bytes, even, at most 8.
     *  @return true on success; false (ERR_ARG) for an odd or too long data length.
     */
    bool write_command(uint16_t command, const uint8_t* data = nullptr, size_t len = 0);
};
