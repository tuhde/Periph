#pragma once
#include <stdint.h>
#include <stddef.h>
#include "../../connection/RegisterConnection.h"

/** @brief LM75B digital temperature sensor and thermal watchdog (NXP) — minimal interface.
 *
 *  11-bit two's-complement temperature (0.125 °C per LSB, ±2 °C from −25 to
 *  +100 °C), one conversion every 100 ms. Registers are addressed through a
 *  1-byte pointer; Temp, Thyst and Tos are 16-bit big-endian, Conf is one
 *  byte. Eight addresses (0x48–0x4F) via A2/A1/A0.
 *
 *  Neither the constructor nor init() accesses the bus: the power-on default
 *  (normal mode, comparator OS active low, fault queue 1, Tos 80 °C,
 *  Thyst 75 °C) already serves the primary use case.
 *
 *  @param connection RegisterConnection (I²C) pointing at the device.
 */
class LM75BMinimal {
public:
    /** @brief Default 7-bit I²C address (A2 = A1 = A0 = GND). Valid range 0x48–0x4F. */
    static constexpr uint8_t I2C_ADDRESS = 0x48;

    explicit LM75BMinimal(RegisterConnection& connection);

    /** @brief Initialise the driver; the Minimal stage makes no bus access. */
    void init() {}

    /** @brief Read the temperature (11-bit two's complement, 0.125 °C per LSB).
     *  @return Temperature in °C. */
    float readTemperature();

protected:
    static constexpr uint8_t REG_TEMP  = 0x00;
    static constexpr uint8_t REG_CONF  = 0x01;
    static constexpr uint8_t REG_THYST = 0x02;
    static constexpr uint8_t REG_TOS   = 0x03;

    RegisterConnection& _connection;

    uint16_t _readWord(uint8_t reg);
    void _writeWord(uint8_t reg, uint16_t value);
    int16_t _readRaw();
};

/** @brief LM75B full interface — extends Minimal with the raw count, the Conf
 *  register, the Tos/Thyst thresholds, fault queue, OS polarity and mode,
 *  shutdown/wake and the OS interrupt API.
 *
 *  init() reads Conf once into a shadow copy; every configuration change is
 *  a read-modify-write on that shadow so unrelated bits are preserved (if
 *  init() was skipped, the first change reads Conf first).
 *
 *  @param connection RegisterConnection (I²C) pointing at the device.
 */
class LM75BFull : public LM75BMinimal {
public:
    explicit LM75BFull(RegisterConnection& connection);

    /** @brief Initialise the driver: read Conf into the shadow copy. */
    void init();

    /** @brief Read the raw signed temperature count.
     *  @return Signed 11-bit count; temperature = count × 0.125 °C. */
    int16_t readRaw();

    /** @brief Read the Conf register (reset value 0x00) and refresh the shadow copy.
     *  @return Register value. */
    uint8_t readConfig();

    /** @brief Write the Conf register; the reserved bits 7:5 are forced to 0.
     *  @param value Register value (OS_F_QUE, OS_POL, OS_COMP_INT, SHUTDOWN). */
    void writeConfig(uint8_t value);

    /** @brief Set the overtemperature shutdown threshold Tos (reset 80 °C).
     *  @param celsius Threshold in °C, rounded to 0.5 °C and clamped to −55…+125 °C. */
    void setTos(float celsius);
    /** @brief Read the overtemperature shutdown threshold Tos.
     *  @return Threshold in °C. */
    float getTos();

    /** @brief Set the hysteresis threshold Thyst (reset 75 °C).
     *  @param celsius Threshold in °C, rounded to 0.5 °C and clamped to −55…+125 °C. */
    void setThyst(float celsius);
    /** @brief Read the hysteresis threshold Thyst.
     *  @return Threshold in °C. */
    float getThyst();

    /** @brief Set the number of consecutive faults that activate OS (OS_F_QUE).
     *  @param count 1, 2, 4 or 6 conversions (100 ms each).
     *  @return true if written, false for an unsupported count (no write). */
    bool setFaultQueue(uint8_t count);

    /** @brief Set the OS output polarity (OS_POL).
     *  @param activeHigh true for active high, false for active low (default). */
    void setOsPolarity(bool activeHigh);

    /** @brief Select the OS output mode (OS_COMP_INT).
     *  @param interrupt true for interrupt mode, false for comparator mode (default). */
    void setOsMode(bool interrupt);

    /** @brief Enter shutdown mode (SHUTDOWN = 1); also resets an interrupt-mode OS output. */
    void shutdown();

    /** @brief Return to normal mode (SHUTDOWN = 0); the next result is ready after ≤ 100 ms. */
    void wake();

    /** @brief Report whether the device is in shutdown mode (reads Conf bit 0).
     *  @return true if SHUTDOWN is set. */
    bool isShutdown();

    /** @brief Subscribe to OS edges.
     *
     *  The edge direction follows OS_POL (falling for active low, rising for
     *  active high). Requires an InputPin — either @p intPin or connection.intPin().
     *
     *  @param callback Called with the temperature in °C on every active edge.
     *  @param intPin   Optional InputPin for this call, overriding connection.intPin(). */
    void onInterrupt(void (*callback)(float temperatureC), InputPin* intPin = nullptr);

    /** @brief Unsubscribe and stop delivery. */
    void offInterrupt();

    /** @brief Read the temperature and update the driver's OS model.
     *
     *  Reads Temp (which also resets an interrupt-mode OS output), then Tos and
     *  Thyst. The model becomes active when the temperature exceeds Tos and
     *  inactive again when it falls to or below Thyst; the fault queue is not
     *  modelled.
     *
     *  @return true while the modelled OS state is active. */
    bool pollInterrupt();

protected:
    // Conf (0x01) bits.
    static constexpr uint8_t CONF_SHUTDOWN       = 0x01;
    static constexpr uint8_t CONF_OS_COMP_INT    = 0x02;
    static constexpr uint8_t CONF_OS_POL         = 0x04;
    static constexpr uint8_t CONF_OS_F_QUE_SHIFT = 3;
    static constexpr uint8_t CONF_OS_F_QUE_MASK  = 0x18;
    static constexpr uint8_t CONF_WRITABLE       = 0x1F;  // bits 7:5 reserved, kept 0

    void _updateConf(uint8_t clear, uint8_t set);
    float _getLimit(uint8_t reg);
    static uint16_t _encodeLimit(float celsius);

    uint8_t _conf = 0;
    bool _confValid = false;
    bool _osActive = false;

    void (*_callback)(float temperatureC) = nullptr;
    InputPin* _intPinUsed = nullptr;

    static LM75BFull* _activeInstance;
    static void _edgeTrampoline();
    void _handleEdge();
};
