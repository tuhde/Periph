#pragma once
#include <stdint.h>
#include <stddef.h>
#include "../../connection/RegisterConnection.h"

/** @brief The four raw VEML6075 data channels in counts. */
struct Veml6075Channels {
    uint16_t uva;      ///< UVA_DATA (peak 365 nm).
    uint16_t uvb;      ///< UVB_DATA (peak 330 nm).
    uint16_t uvcomp1;  ///< UVCOMP1_DATA, visible response.
    uint16_t uvcomp2;  ///< UVCOMP2_DATA, infrared response.
};

/** @brief Result of Veml6075Minimal::read(). */
struct Veml6075Reading {
    uint16_t uva;   ///< Raw UVA counts.
    uint16_t uvb;   ///< Raw UVB counts.
    float uvIndex;  ///< Compensated, dimensionless UV index.
};

/** @brief VEML6075 UVA and UVB light sensor (Vishay) — minimal interface.
 *
 * Measures UVA (peak 365 nm) and UVB (peak 330 nm) as 16-bit counts plus two
 * compensation channels (UVcomp1 visible, UVcomp2 infrared) used to subtract
 * the visible/IR contribution from the UV index. Fixed I²C address 0x10;
 * every command code selects a 16-bit register transferred low byte first.
 * There is no interrupt output.
 *
 * UV index (Vishay application note 84339):
 * uvaComp = uva − a·uvcomp1 − b·uvcomp2, uvbComp = uvb − c·uvcomp1 − d·uvcomp2,
 * uvIndex = (uvaComp·uvaResponse + uvbComp·uvbResponse) / 2. The default
 * coefficients (a 2.22, b 1.33, c 2.95, d 1.74, uvaResponse 0.001461,
 * uvbResponse 0.002591) apply to the open-air sensor at 100 ms and the normal
 * dynamic setting; the responses are scaled by 100 / integration time. The
 * high-dynamic setting is not compensated.
 *
 * init() checks the ID (0x0026, mask 0x0FFF), writes UV_CONF = 0x10 (100 ms,
 * normal dynamic, continuous, powered on) and waits for the first
 * measurement. Errors are reported through lastError().
 */
class Veml6075Minimal {
public:
    static constexpr uint8_t I2C_ADDRESS = 0x10;   ///< Fixed 7-bit I²C address.
    static constexpr uint16_t DEVICE_ID = 0x0026;  ///< Expected ID register value (mask 0x0FFF).

    static constexpr int ERR_NONE = 0;  ///< No error.
    static constexpr int ERR_BUS = 1;   ///< I²C transfer failed.
    static constexpr int ERR_ID = 2;    ///< ID register mismatch.
    static constexpr int ERR_ARG = 3;   ///< Argument out of range.
    static constexpr int ERR_STATE = 4; ///< UV_IT holds a reserved code.

    /** @brief Percentage applied to every wait (100 = real time); unit tests set 0. */
    static unsigned waitPercent;

    /** @brief Construct the driver; no bus access until init(). @param connection RegisterConnection at 0x10. */
    explicit Veml6075Minimal(RegisterConnection& connection) : _connection(connection) {}

    /**
     * @brief Check the ID, write UV_CONF = 0x10 and wait one integration time.
     * @return true on success; false with lastError() ERR_ID or ERR_BUS.
     */
    bool init();

    /**
     * @brief Read UVA, UVB and the compensated UV index.
     * @param out Receives the raw UVA/UVB counts (0–65535) and the UV index.
     * @return true on success; false with lastError() ERR_BUS.
     */
    bool read(Veml6075Reading& out);

    /** @brief Last error code (ERR_*). */
    int lastError() const { return _error; }

protected:
    static constexpr uint8_t REG_UV_CONF = 0x00;
    static constexpr uint8_t REG_UVA_DATA = 0x07;
    static constexpr uint8_t REG_UVB_DATA = 0x09;
    static constexpr uint8_t REG_UVCOMP1_DATA = 0x0A;
    static constexpr uint8_t REG_UVCOMP2_DATA = 0x0B;
    static constexpr uint8_t REG_ID = 0x0C;
    static constexpr uint16_t ID_MASK = 0x0FFF;
    static constexpr uint16_t DEFAULT_UV_CONF = 0x0010;

    RegisterConnection& _connection;
    uint16_t _itMs = 100;
    float _a = 2.22f;
    float _b = 1.33f;
    float _c = 2.95f;
    float _d = 1.74f;
    float _uvaResponse = 0.001461f;
    float _uvbResponse = 0.002591f;
    int _error = ERR_NONE;

    static void _delayMs(unsigned ms);
    static void _wait(unsigned ms);
    static unsigned _measurementWaitMs(uint16_t itMs) { return itMs + itMs / 10; }
    bool _fail(int err) { _error = err; return false; }
    bool _readWord(uint8_t cmd, uint16_t& value);
    bool _writeWord(uint8_t cmd, uint16_t value);
    bool _readChannels(Veml6075Channels& out);
    float _uvIndex(const Veml6075Channels& ch) const;
};

/**
 * @brief VEML6075 full interface — extends Minimal with the single channels,
 * the compensation channels, irradiance, integration time, the high-dynamic
 * setting, shutdown, active-force mode and trigger, the UV-index coefficients
 * and the device ID.
 *
 * UV_CONF fields are changed by read-modify-write; the reserved bits and
 * UV_TRIG are written as 0. Methods returning bool report false with
 * lastError() ERR_ARG, ERR_BUS or ERR_STATE.
 */
class Veml6075Full : public Veml6075Minimal {
public:
    /** @brief Construct the driver; call init() before use. @param connection RegisterConnection at 0x10. */
    explicit Veml6075Full(RegisterConnection& connection) : Veml6075Minimal(connection) {}

    /** @brief Read UVA_DATA. @return Raw UVA counts (0–65535); 0 on error. */
    uint16_t readUva();

    /** @brief Read UVB_DATA. @return Raw UVB counts (0–65535); 0 on error. */
    uint16_t readUvb();

    /**
     * @brief Read the two compensation channels.
     * @param uvcomp1 Receives the visible response counts.
     * @param uvcomp2 Receives the infrared response counts.
     * @return true on success.
     */
    bool readComp(uint16_t& uvcomp1, uint16_t& uvcomp2);

    /** @brief Read the four raw data channels. @param out Receives the counts. @return true on success. */
    bool readAll(Veml6075Channels& out);

    /** @brief Read the compensated UV index. @return Dimensionless UV index; NAN on error. */
    float readUvIndex();

    /**
     * @brief Read the UVA irradiance from the datasheet responsivity
     * (0.93 counts per µW/cm² at 50 ms, scaled by the integration time); not compensated.
     * @return Irradiance in W/m²; NAN on error.
     */
    float readUvaIrradiance();

    /**
     * @brief Read the UVB irradiance from the datasheet responsivity
     * (2.1 counts per µW/cm² at 50 ms, scaled by the integration time); not compensated.
     * @return Irradiance in W/m²; NAN on error.
     */
    float readUvbIrradiance();

    /**
     * @brief Set UV_IT. Wait one integration time before the next read.
     * @param milliseconds 50, 100, 200, 400 or 800.
     * @return true on success; false with ERR_ARG for an invalid time.
     */
    bool setIntegrationTime(uint16_t milliseconds);

    /** @brief Read UV_IT. @return 50, 100, 200, 400 or 800 ms; 0 on error (ERR_BUS or ERR_STATE). */
    uint16_t getIntegrationTime();

    /** @brief Select the high (true) or normal (false) dynamic setting (HD). @param on True for high dynamic. @return true on success. */
    bool setHighDynamic(bool on);

    /** @brief Power on (SD = 0); wait one integration time before reading. @return true on success. */
    bool powerOn();

    /** @brief Shut down (SD = 1, 0.8 µA); the last results are kept. @return true on success. */
    bool shutdown();

    /** @brief Select active-force (true, measure on trigger) or continuous mode (UV_AF). @param on True for active force. @return true on success. */
    bool setActiveForce(bool on);

    /**
     * @brief Trigger one measurement in active-force mode (UV_TRIG = 1, cleared
     * by the chip), wait one integration time and read the four channels.
     * @param out Receives the counts.
     * @return true on success.
     */
    bool trigger(Veml6075Channels& out);

    /**
     * @brief Override the UV-index coefficients; the responses apply at 100 ms
     * and are scaled to the current integration time.
     * @param a UVcomp1 weight in the UVA compensation (default 2.22).
     * @param b UVcomp2 weight in the UVA compensation (default 1.33).
     * @param c UVcomp1 weight in the UVB compensation (default 2.95).
     * @param d UVcomp2 weight in the UVB compensation (default 1.74).
     * @param uvaResponse UV index per compensated UVA count (default 0.001461).
     * @param uvbResponse UV index per compensated UVB count (default 0.002591).
     */
    void setCompensationCoefficients(float a, float b, float c, float d, float uvaResponse, float uvbResponse);

    /** @brief Read the ID word (low byte 0x26; high byte company code, address bits, version). @return ID; 0 on error. */
    uint16_t deviceId();

protected:
    static constexpr uint16_t UV_IT_MASK = 0x0070;
    static constexpr uint16_t HD = 0x0008;
    static constexpr uint16_t UV_TRIG = 0x0004;
    static constexpr uint16_t UV_AF = 0x0002;
    static constexpr uint16_t SD = 0x0001;
    static constexpr uint16_t CONF_MASK = 0x007F;

    bool _updateConf(uint16_t mask, uint16_t value);
    float _irradiance(uint16_t counts, float responsivity) const;
};
