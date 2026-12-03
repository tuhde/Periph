#pragma once
#include <stdint.h>
#include <stddef.h>
#include "../../connection/Connection.h"

/** @brief SPS30 mass concentrations in µg/m³ (SPS30Minimal::read()). */
struct SPS30Mass {
    float pm1_0;   ///< PM1.0 in µg/m³
    float pm2_5;   ///< PM2.5 in µg/m³
    float pm4_0;   ///< PM4.0 in µg/m³
    float pm10;    ///< PM10 in µg/m³
};

/** @brief SPS30 cumulative number concentrations in 1/cm³ (particles from 0.3 µm up to the bin size). */
struct SPS30NumberConcentration {
    float nc0_5;   ///< 0.3–0.5 µm, 1/cm³
    float nc1_0;   ///< 0.3–1.0 µm, 1/cm³
    float nc2_5;   ///< 0.3–2.5 µm, 1/cm³
    float nc4_0;   ///< 0.3–4.0 µm, 1/cm³
    float nc10;    ///< 0.3–10 µm, 1/cm³
};

/** @brief All ten SPS30 values (SPS30Full::read_all()). */
struct SPS30Measurement {
    float pm1_0;            ///< PM1.0 in µg/m³
    float pm2_5;            ///< PM2.5 in µg/m³
    float pm4_0;            ///< PM4.0 in µg/m³
    float pm10;             ///< PM10 in µg/m³
    float nc0_5;            ///< number concentration 0.3–0.5 µm, 1/cm³
    float nc1_0;            ///< number concentration 0.3–1.0 µm, 1/cm³
    float nc2_5;            ///< number concentration 0.3–2.5 µm, 1/cm³
    float nc4_0;            ///< number concentration 0.3–4.0 µm, 1/cm³
    float nc10;             ///< number concentration 0.3–10 µm, 1/cm³
    float typical_size_um;  ///< typical particle size in µm
};

/** @brief SPS30 laser particulate matter sensor (Sensirion) — minimal interface.
 *
 *  The SPS30 speaks a pointer protocol on I²C (fixed address 0x69, SEL tied to GND before
 *  power-up): a 16-bit pointer address is written MSB first ("set pointer"), optionally followed
 *  by data words each with a CRC-8 (polynomial 0x31, init 0xFF); a read returns 16-bit words,
 *  each followed by a CRC-8. There is no register file, so the driver uses a plain Connection.
 *
 *  init() reads the article code (presence check) and starts the measurement (the fan starts;
 *  first valid values after < 8 s). read() waits for the next sample (one per second) and
 *  returns the four mass concentrations. The auto-cleaning interval is left at the stored
 *  value (default 7 days, not rewritten).
 *
 *  Errors: methods return false (or a negative value) and last_error() gives the reason (one
 *  of the ERR_* values).
 *
 *  @param connection Plain I²C Connection bound to address 0x69. The constructor does no bus
 *  access.
 */
class SPS30Minimal {
public:
    static constexpr int ERR_BUS = -1;      ///< I²C transfer failed
    static constexpr int ERR_CRC = -2;      ///< CRC-8 of a response word wrong
    static constexpr int ERR_TIMEOUT = -3;  ///< no new sample within 4 s
    static constexpr int ERR_ARG = -4;      ///< argument out of range

    static constexpr uint8_t ADDRESS = 0x69;                        ///< fixed I²C address
    static constexpr uint16_t PTR_START_MEASUREMENT = 0x0010;       ///< start measurement (data 0x03 0x00)
    static constexpr uint16_t PTR_STOP_MEASUREMENT = 0x0104;        ///< stop measurement (Idle mode)
    static constexpr uint16_t PTR_READ_DATA_READY = 0x0202;         ///< data-ready flag
    static constexpr uint16_t PTR_READ_MEASURED_VALUES = 0x0300;    ///< ten float values (60 bytes)
    static constexpr uint16_t PTR_AUTO_CLEANING_INTERVAL = 0x8004;  ///< auto-cleaning interval (s)
    static constexpr uint16_t PTR_START_FAN_CLEANING = 0x5607;      ///< manual fan cleaning (10 s)
    static constexpr uint16_t PTR_ARTICLE_CODE = 0xD025;            ///< article code string
    static constexpr uint16_t PTR_SERIAL_NUMBER = 0xD033;           ///< serial number string
    static constexpr uint16_t PTR_RESET = 0xD304;                   ///< software reset

    /** @brief Construct the driver (no bus access).
     *  @param connection Plain I²C Connection bound to address 0x69.
     */
    explicit SPS30Minimal(Connection& connection) : _connection(connection) {}
    virtual ~SPS30Minimal() = default;

    /** @brief Read the article code (presence check) and start the measurement (0x0010, 20 ms).
     *  @return true on success; false on a bus or CRC error.
     */
    bool init();

    /** @brief Wait for the next sample and return the mass concentrations. Polls the data-ready
     *  flag (0x0202) every 100 ms for up to 4 s (the 1 s sampling interval plus 3 s), then reads
     *  0x0300 (60 bytes, 20 CRCs).
     *  @param out Receives PM1.0, PM2.5, PM4.0 and PM10 in µg/m³ (unchanged on failure).
     *  @return true on success; false on a bus or CRC error or a data-ready timeout.
     */
    bool read(SPS30Mass& out);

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
    int _error = 0;

    /** @brief Wait ms milliseconds (virtual so tests can skip the waits). */
    virtual void _delay(uint32_t ms);

    bool _writePointer(uint16_t pointer, const uint16_t* words = nullptr, size_t count = 0);
    bool _command(uint16_t pointer, const uint16_t* words = nullptr, size_t count = 0);
    bool _readBytes(uint16_t pointer, uint8_t* out, size_t words);
    bool _readString(uint16_t pointer, char* buf, size_t len);
    bool _isReady(bool& ready);
    bool _readValues(SPS30Measurement& out);
    bool _fail(int error) { _error = error; return false; }
};

/** @brief SPS30 full interface — extends SPS30Minimal with all ten measured values, the
 *  data-ready flag, start/stop, the auto-cleaning interval, manual fan cleaning, article code,
 *  serial number, reset and raw pointer access.
 *
 *  @param connection Plain I²C Connection bound to address 0x69.
 */
class SPS30Full : public SPS30Minimal {
public:
    /** @brief Construct the driver (no bus access).
     *  @param connection Plain I²C Connection bound to address 0x69.
     */
    explicit SPS30Full(Connection& connection) : SPS30Minimal(connection) {}

    /** @brief Wait for the next sample and return all ten values.
     *  @param out Receives mass (µg/m³) and number (1/cm³) concentrations and the typical
     *  particle size (µm).
     *  @return true on success.
     */
    bool read_all(SPS30Measurement& out);

    /** @brief Wait for the next sample and return the five number-concentration bins.
     *  @param out Receives the bins in 1/cm³.
     *  @return true on success.
     */
    bool read_number_concentration(SPS30NumberConcentration& out);

    /** @brief Read the data-ready flag (0x0202).
     *  @param ready Receives true if a new measurement is ready.
     *  @return true on success.
     */
    bool data_ready(bool& ready);

    /** @brief Start the measurement (0x0010, argument 0x03 0x00); the fan starts.
     *  @return true on success.
     */
    bool start();

    /** @brief Stop the measurement (0x0104); the module returns to Idle mode.
     *  @return true on success.
     */
    bool stop();

    /** @brief Write the auto-cleaning interval (0x8004). Stored permanently in non-volatile
     *  memory — call rarely. A read returns the old value until the next start or reset.
     *  @param seconds Interval in seconds; 0 disables auto cleaning.
     *  @return true on success.
     */
    bool set_cleaning_interval(uint32_t seconds);

    /** @brief Read the auto-cleaning interval (0x8004).
     *  @param seconds Receives the interval in seconds (0 = disabled; default 604800).
     *  @return true on success.
     */
    bool get_cleaning_interval(uint32_t& seconds);

    /** @brief Start a manual fan cleaning (0x5607) and wait 10 s. Only valid in measurement
     *  mode; the values are not updated while the fan runs at maximum speed.
     *  @return true on success.
     */
    bool start_fan_cleaning();

    /** @brief Read the article code (0xD025).
     *  @param buf Receives up to 32 ASCII characters, zero terminated.
     *  @param len Size of buf (at least 33 for the full string; shorter strings are truncated).
     *  @return true on success; false (ERR_ARG) when len is 0.
     */
    bool article_code(char* buf, size_t len);

    /** @brief Read the serial number (0xD033).
     *  @param buf Receives up to 32 ASCII characters, zero terminated.
     *  @param len Size of buf (at least 33 for the full string).
     *  @return true on success; false (ERR_ARG) when len is 0.
     */
    bool serial_number(char* buf, size_t len);

    /** @brief Software reset (0xD304); waits 100 ms and leaves the module in Idle mode.
     *  @return true on success.
     */
    bool reset();

    /** @brief Raw read: set a 16-bit pointer and read one CRC-checked word.
     *  @param pointer 16-bit pointer address.
     *  @return The word (0–65535, first byte in the high byte), or -1 on failure.
     */
    int32_t read_word(uint16_t pointer);

    /** @brief Raw write: a 16-bit pointer followed by data words, each with its CRC appended by
     *  the driver; waits 20 ms.
     *  @param pointer 16-bit pointer address.
     *  @param data Data bytes without CRCs (may be nullptr when len is 0).
     *  @param len Number of bytes, even, at most 8.
     *  @return true on success; false (ERR_ARG) for an odd or too long data length.
     */
    bool write_command(uint16_t pointer, const uint8_t* data = nullptr, size_t len = 0);
};
