#pragma once
#include <stdint.h>
#include <stddef.h>
#include "../../connection/RegisterConnection.h"

/** @brief STDS75 digital temperature sensor and thermal watchdog (STMicroelectronics) — minimal interface.
 *
 *  Selectable 9–12-bit resolution (0.5 °C down to 0.0625 °C, default 9 bit,
 *  ±2 °C from −25 to +100 °C), continuous conversion (150 ms at 9 bit up to
 *  1200 ms at 12 bit). Registers are addressed through a 1-byte pointer;
 *  TEMP, THYS and TOS are 16-bit big-endian, CONF is one byte. Eight addresses (0x48–0x4F) via A2/A1/A0.
 *
 *  Neither the constructor nor init() accesses the bus: the power-on default
 *  (9-bit, continuous conversion, comparator mode, active low, fault
 *  tolerance 1, TOS 80 °C, THYS 75 °C) already serves the primary use case.
 *
 *  @param connection RegisterConnection (I²C) pointing at the device.
 */
class STDS75Minimal {
public:
    /** @brief Default 7-bit I²C address (A2 = A1 = A0 = GND). Valid range 0x48–0x4F. */
    static constexpr uint8_t I2C_ADDRESS = 0x48;

    explicit STDS75Minimal(RegisterConnection& connection);

    /** @brief Initialise the driver; the Minimal stage makes no bus access. */
    void init() {}

    /** @brief Read the temperature (two's-complement TEMP word / 256; the LSB
     *  follows the resolution, 0.5 °C at the default 9 bit).
     *  @return Temperature in °C. */
    float readTemperature();

protected:
    static constexpr uint8_t REG_TEMP  = 0x00;
    static constexpr uint8_t REG_CONF  = 0x01;
    static constexpr uint8_t REG_THYS = 0x02;
    static constexpr uint8_t REG_TOS   = 0x03;

    RegisterConnection& _connection;

    uint16_t _readWord(uint8_t reg);
    void _writeWord(uint8_t reg, uint16_t value);
    int16_t _readRaw();
};

/** @brief STDS75 full interface — extends Minimal with the raw value, the CONF
 *  register, resolution, the TOS/THYS limits, fault tolerance, polarity,
 *  thermostat mode, shutdown/wake and the OS/INT interrupt API.
 *
 *  init() reads CONF once into a shadow copy; every configuration change is
 *  a read-modify-write on that shadow so unrelated bits are preserved (if
 *  init() was skipped, the first change reads CONF first).
 *
 *  @param connection RegisterConnection (I²C) pointing at the device.
 */
class STDS75Full : public STDS75Minimal {
public:
    explicit STDS75Full(RegisterConnection& connection);

    /** @brief Initialise the driver: read CONF into the shadow copy. */
    void init();

    /** @brief Read the raw signed temperature count.
     *  @return Signed 16-bit register value; temperature = raw / 256 °C. */
    int16_t readRaw();

    /** @brief Read the CONF register (reset value 0x00) and refresh the shadow copy.
     *  @return Register value. */
    uint8_t readConfig();

    /** @brief Write the CONF register; the reserved bit 7 is forced to 0.
     *  @param value Register value (RC, FT, POL, M, SD). */
    void writeConfig(uint8_t value);

    /** @brief Set the over-temperature limit TOS (reset 80 °C).
     *  @param celsius Limit in °C, rounded to 0.0625 °C and clamped to −55…+125 °C. */
    void setTos(float celsius);
    /** @brief Read the over-temperature limit TOS.
     *  @return Limit in °C. */
    float getTos();

    /** @brief Set the hysteresis limit THYS (reset 75 °C).
     *  @param celsius Limit in °C, rounded to 0.0625 °C and clamped to −55…+125 °C. */
    void setThys(float celsius);
    /** @brief Read the hysteresis limit THYS.
     *  @return Limit in °C. */
    float getThys();

    /** @brief Set the temperature resolution (RC1:RC0).
     *
     *  The conversion time follows the setting; see conversionTime().
     *  @param bits 9, 10, 11 or 12 (LSB 0.5 / 0.25 / 0.125 / 0.0625 °C).
     *  @return true if written, false for a value outside 9–12 (no write). */
    bool setResolution(uint8_t bits);

    /** @brief Read the configured resolution (reads CONF).
     *  @return Resolution in bits (9–12). */
    uint8_t getResolution();

    /** @brief Conversion time for the configured resolution (datasheet
     *  maximum), from the CONF shadow; no bus access.
     *  @return 0.15 / 0.3 / 0.6 / 1.2 s for 9 / 10 / 11 / 12 bit. */
    float conversionTime();

    /** @brief Set the number of consecutive faults that activate OS/INT (FT1:FT0).
     *  @param count 1, 2, 4 or 6 conversions.
     *  @return true if written, false for an unsupported count (no write). */
    bool setFaultTolerance(uint8_t count);

    /** @brief Set the OS/INT output polarity (POL).
     *  @param activeHigh true for active high, false for active low (default). */
    void setPolarity(bool activeHigh);

    /** @brief Select the thermostat mode (M).
     *  @param interrupt true for interrupt mode, false for comparator mode (default). */
    void setThermostatMode(bool interrupt);

    /** @brief Enter shutdown mode (SD = 1); also clears an interrupt-mode alert. */
    void shutdown();

    /** @brief Return to continuous conversion (SD = 0); the first result is available after one conversion time. */
    void wake();

    /** @brief Report whether the device is in shutdown mode (reads CONF bit 0).
     *  @return true if SD is set. */
    bool isShutdown();

    /** @brief Subscribe to OS/INT edges.
     *
     *  The edge direction follows POL (falling for active low, rising for
     *  active high). Requires an InputPin — either @p intPin or connection.intPin().
     *
     *  @param callback Called with the temperature in °C on every active edge.
     *  @param intPin   Optional InputPin for this call, overriding connection.intPin(). */
    void onInterrupt(void (*callback)(float temperatureC), InputPin* intPin = nullptr);

    /** @brief Unsubscribe and stop delivery. */
    void offInterrupt();

    /** @brief Read the temperature and update the driver's alert model.
     *
     *  Reads TEMP (which also clears an interrupt-mode alert), then TOS and
     *  THYS. The model becomes active when the temperature exceeds TOS and
     *  inactive again when it falls to or below THYS; the fault tolerance is not
     *  modelled.
     *
     *  @return true while the modelled alert state is active. */
    bool pollInterrupt();

protected:
    // CONF (0x01) bits.
    static constexpr uint8_t CONF_SHUTDOWN       = 0x01;
    static constexpr uint8_t CONF_M    = 0x02;
    static constexpr uint8_t CONF_POL         = 0x04;
    static constexpr uint8_t CONF_FT_SHIFT = 3;
    static constexpr uint8_t CONF_FT_MASK  = 0x18;
    static constexpr uint8_t CONF_RC_SHIFT = 5;
    static constexpr uint8_t CONF_RC_MASK  = 0x60;
    static constexpr uint8_t CONF_WRITABLE       = 0x7F;  // bit 7 reserved, kept 0

    void _updateConf(uint8_t clear, uint8_t set);
    float _getLimit(uint8_t reg);
    static uint16_t _encodeLimit(float celsius);

    uint8_t _conf = 0;
    bool _confValid = false;
    bool _alertActive = false;

    void (*_callback)(float temperatureC) = nullptr;
    InputPin* _intPinUsed = nullptr;

    static STDS75Full* _activeInstance;
    static void _edgeTrampoline();
    void _handleEdge();
};
