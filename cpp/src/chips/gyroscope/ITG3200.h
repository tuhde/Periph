#pragma once
#include <stdint.h>
#include <stddef.h>
#include "../../connection/RegisterConnection.h"
#include "../../connection/InputPin.h"

/** @brief ITG3200 three-axis MEMS gyroscope (InvenSense) — minimal interface.
 *
 *  Three 16-bit ADCs, fixed full-scale range of ±2000 °/s (14.375 LSB per
 *  °/s), programmable low-pass filter and sample rate, die temperature,
 *  selectable clock source and a data-ready / PLL-ready interrupt. I²C address
 *  0x68 (AD0 = 0) or 0x69 (AD0 = 1).
 *
 *  init() writes the working configuration: DLPF_FS = 0x18 (±2000 °/s, 256 Hz,
 *  8 kHz internal rate), SMPLRT_DIV = 7 (1 kHz output rate) and PWR_MGM = 0x01
 *  (PLL on the X gyro). Wait at least 20 ms after power-on before calling it.
 *
 *  @param connection RegisterConnection (I²C) pointing at the device.
 */
class ITG3200Minimal {
public:
    /** @brief Default 7-bit I²C address (AD0 = 0). The other valid address is 0x69. */
    static constexpr uint8_t I2C_ADDRESS = 0x68;

    explicit ITG3200Minimal(RegisterConnection& connection);

    /** @brief Write the default configuration (±2000 °/s, 256 Hz low-pass, 1 kHz output, X-gyro PLL). */
    void init();

    /** @brief Read the angular rates of all three axes in one 6-byte burst.
     *  @param x X rate in °/s, minus the software offset.
     *  @param y Y rate in °/s.
     *  @param z Z rate in °/s. */
    void readGyro(float& x, float& y, float& z);

protected:
    static constexpr uint8_t REG_WHO_AM_I    = 0x00;
    static constexpr uint8_t REG_SMPLRT_DIV  = 0x15;
    static constexpr uint8_t REG_DLPF_FS     = 0x16;
    static constexpr uint8_t REG_INT_CFG     = 0x17;
    static constexpr uint8_t REG_INT_STATUS  = 0x1A;
    static constexpr uint8_t REG_TEMP_OUT_H  = 0x1B;
    static constexpr uint8_t REG_GYRO_XOUT_H = 0x1D;
    static constexpr uint8_t REG_PWR_MGM     = 0x3E;

    RegisterConnection& _connection;
    float _offset[3] = { 0.0f, 0.0f, 0.0f };
    uint8_t _dlpf = 0;
    uint8_t _div = 7;
    uint8_t _intCfg = 0;
    uint8_t _pwr = 0x01;

    void _applyDefaults();
    void _readCounts(uint8_t reg, int16_t* out, uint8_t words);
};

/** @brief ITG3200 full interface — extends Minimal with raw values, the
 *  temperature, sample rate, low-pass filter, clock source, axis standby,
 *  sleep/reset, a software zero-rate offset and the INT interrupt API.
 *
 *  @param connection RegisterConnection (I²C) pointing at the device.
 */
class ITG3200Full : public ITG3200Minimal {
public:
    /** @brief Interrupt source: new data available (RAW_RDY). */
    static constexpr uint8_t SOURCE_DATA_READY = 0x01;
    /** @brief Interrupt source: PLL ready after a clock change (ITG_RDY). */
    static constexpr uint8_t SOURCE_PLL_READY  = 0x04;

    explicit ITG3200Full(RegisterConnection& connection);

    /** @brief Read the raw rate counts (14.375 LSB per °/s). */
    void readRaw(int16_t& x, int16_t& y, int16_t& z);

    /** @brief Read the die temperature.
     *  @return Temperature in °C (35 + (raw + 13200) / 280); for compensation, not a calibrated thermometer. */
    float readTemperature();

    /** @brief Read temperature and the three rates in one 8-byte burst.
     *  @param temperatureC Die temperature in °C.
     *  @param x X rate in °/s (offset subtracted).
     *  @param y Y rate in °/s.
     *  @param z Z rate in °/s. */
    void readAll(float& temperatureC, float& x, float& y, float& z);

    /** @brief Set the output sample rate (SMPLRT_DIV).
     *  @param hz Rate in Hz; the internal rate is 8 kHz at the 256 Hz low-pass and 1 kHz otherwise, divided by SMPLRT_DIV + 1.
     *  @return true if written, false if the rate is unreachable (no write). */
    bool setSampleRate(float hz);

    /** @brief Return the configured output sample rate in Hz. */
    float getSampleRate();

    /** @brief Set the low-pass bandwidth (DLPF_CFG), keeping the output rate.
     *  @param bandwidthHz 256, 188, 98, 42, 20, 10 or 5.
     *  @return true if written, false for an unsupported bandwidth (no write). */
    bool setDlpf(uint16_t bandwidthHz);

    /** @brief Select the clock source (CLK_SEL) and wait for the PLL.
     *  @param source 0 internal, 1/2/3 PLL on X/Y/Z gyro, 4 external 32.768 kHz, 5 external 19.2 MHz.
     *  @return true if written, false for a source above 5 (no write). */
    bool setClockSource(uint8_t source);

    /** @brief Put individual gyro axes into standby. */
    void setStandby(bool x, bool y, bool z);

    /** @brief Enter sleep mode (SLEEP = 1). */
    void sleep();

    /** @brief Leave sleep mode (SLEEP = 0). */
    void wake();

    /** @brief Reset the device (H_RESET), wait 50 ms and re-apply the defaults. */
    void reset();

    /** @brief Average the rate at rest and store it as the zero-rate offset (replaces the old one).
     *  @param samples Number of readings (≥ 1).
     *  @param x Resulting X offset in °/s.
     *  @param y Resulting Y offset in °/s.
     *  @param z Resulting Z offset in °/s.
     *  @return true if calibrated, false if samples is 0. */
    bool calibrate(uint16_t samples, float& x, float& y, float& z);

    /** @brief Set the software zero-rate offset (°/s). */
    void setOffset(float x, float y, float z);

    /** @brief Read the software zero-rate offset (°/s). */
    void getOffset(float& x, float& y, float& z);

    /** @brief Read WHO_AM_I (0x68 at the default address). */
    uint8_t whoAmI();

    /** @brief Configure the INT pin without changing the enabled sources.
     *  @param activeLow true for active-low level.
     *  @param openDrain true for an open-drain output.
     *  @param latch true to latch until cleared, false for a 50 µs pulse.
     *  @param anyReadClear true to clear the latch on any read, false on INT_STATUS only. */
    void configureInterrupt(bool activeLow = false, bool openDrain = false, bool latch = true, bool anyReadClear = true);

    /** @brief Enable an interrupt source.
     *  @param source SOURCE_DATA_READY or SOURCE_PLL_READY.
     *  @return true if written, false for another value. */
    bool enableInterrupt(uint8_t source);

    /** @brief Disable an interrupt source.
     *  @param source SOURCE_DATA_READY or SOURCE_PLL_READY.
     *  @return true if written, false for another value. */
    bool disableInterrupt(uint8_t source);

    /** @brief Read INT_STATUS (this clears it).
     *  @return Mask of SOURCE_* constants. */
    uint8_t pollInterrupt();

    /** @brief Subscribe to data-ready edges.
     *
     *  Configures INT as push-pull, active high, latched with any-read clear,
     *  and enables the data-ready source. Requires an InputPin — either
     *  @p intPin or connection.intPin(); without one nothing is delivered
     *  (use pollInterrupt()).
     *
     *  @param callback Called with the pollInterrupt() mask on every rising edge.
     *  @param intPin   Optional InputPin for this call, overriding connection.intPin(). */
    void onInterrupt(void (*callback)(uint8_t status), InputPin* intPin = nullptr);

    /** @brief Unsubscribe and disable the interrupt sources. */
    void offInterrupt();

protected:
    void (*_callback)(uint8_t status) = nullptr;
    InputPin* _intPinUsed = nullptr;

    static ITG3200Full* _activeInstance;
    static void _edgeTrampoline();
    void _handleEdge();

    void _writePwr(uint8_t clear, uint8_t set);
    void _writeIntCfg(uint8_t clear, uint8_t set);
    float _internalRate() const;
};
