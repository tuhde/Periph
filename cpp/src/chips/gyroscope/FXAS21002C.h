#pragma once
#include <stdint.h>
#include <stddef.h>
#include "../../connection/RegisterConnection.h"
#include "../../connection/Register.h"

/** @brief FXAS21002C three-axis MEMS gyroscope (NXP) — minimal interface.
 *
 *  16-bit angular rate on X, Y and Z (big-endian, MSB at the lower address)
 *  behind I²C address 0x20 (SA0 = GND) or 0x21 (SA0 = VDDIO); SPI uses mode 0.
 *  Every register access auto-increments the register address, so one 6-byte
 *  burst at 0x01 reads all three axes.
 *
 *  Default configuration (written by init()):
 *  - ±250 dps full scale (7.8125 mdps/LSB), 100 Hz ODR, LPF code 0 (32 Hz), HPF off
 *  - FIFO off, no interrupts
 *  - Active mode after the 70 ms start-up wait (1/ODR + 60 ms)
 *
 *  @param connection RegisterConnection (I²C, SMBus or SPI) bound to the device.
 */
class FXAS21002CMinimal {
public:
    /** @brief I²C address for SA0 = GND (default). */
    static constexpr uint8_t I2C_ADDRESS = 0x20;

    explicit FXAS21002CMinimal(RegisterConnection& connection);

    /** @brief Run the datasheet initialization sequence.
     *
     *  Verifies WHO_AM_I (0xD7), writes the defaults in Standby, then enters
     *  Active mode and waits 1/ODR + 60 ms.
     *
     *  @return true if the chip was found, false for a wrong WHO_AM_I (wrong
     *          chip, wrong address or wiring problem); nothing is configured then.
     */
    bool init();

    /** @brief True if the last init() found an FXAS21002C. */
    bool found() const { return _found; }

    /** @brief Read the angular rate on all three axes as one 6-byte burst.
     *  @param[out] x X angular rate in rad/s.
     *  @param[out] y Y angular rate in rad/s.
     *  @param[out] z Z angular rate in rad/s.
     */
    void gyro(float& x, float& y, float& z);

protected:
    static constexpr uint8_t REG_OUT_X_MSB    = 0x01;
    static constexpr uint8_t REG_DR_STATUS    = 0x07;
    static constexpr uint8_t REG_F_STATUS     = 0x08;
    static constexpr uint8_t REG_F_SETUP      = 0x09;
    static constexpr uint8_t REG_INT_SRC_FLAG = 0x0B;
    static constexpr uint8_t REG_WHO_AM_I     = 0x0C;
    static constexpr uint8_t REG_CTRL_REG0    = 0x0D;
    static constexpr uint8_t REG_RT_CFG       = 0x0E;
    static constexpr uint8_t REG_RT_SRC       = 0x0F;
    static constexpr uint8_t REG_RT_THS       = 0x10;
    static constexpr uint8_t REG_RT_COUNT     = 0x11;
    static constexpr uint8_t REG_TEMP         = 0x12;
    static constexpr uint8_t REG_CTRL_REG1    = 0x13;
    static constexpr uint8_t REG_CTRL_REG2    = 0x14;
    static constexpr uint8_t REG_CTRL_REG3    = 0x15;

    static constexpr uint8_t WHO_AM_I_VALUE   = 0xD7;
    static constexpr uint8_t CTRL_REG0_DEFAULT = 0x03;  // FS = 11 (±250 dps), BW = 00, HPF off
    static constexpr uint8_t CTRL_REG1_DEFAULT = 0x0C;  // DR = 011 (100 Hz), Standby
    static constexpr uint8_t MODE_MASK        = 0x03;
    static constexpr uint8_t ACTIVE           = 0x02;
    static constexpr uint8_t READY            = 0x01;

    RegisterConnection& _conn;

    // Cached configuration, kept in sync with the registers.
    uint16_t _fullScale = 250;
    bool     _doubleRange = false;
    float    _odr = 100.0f;
    bool     _found = false;

    uint8_t  _readReg(uint8_t reg);
    void     _writeReg(uint8_t reg, uint8_t value);
    void     _modify(uint8_t reg, uint8_t mask, uint8_t value);
    void     _readCounts(int16_t& x, int16_t& y, int16_t& z);
    float    _sensitivityMdps() const;
    uint32_t _activeWaitMs(bool fromReady) const;
};

/** @brief FXAS21002C full interface — the complete chip functionality.
 *
 *  Extends FXAS21002CMinimal with ODR / full scale / filter configuration,
 *  power modes, temperature, self-test, FIFO, rate-threshold detection and
 *  interrupts. Registers the chip only accepts in Standby or Ready mode are
 *  changed by briefly dropping to Standby and then restoring the previous mode.
 *
 *  @param connection RegisterConnection (I²C, SMBus or SPI) bound to the device.
 */
class FXAS21002CFull : public FXAS21002CMinimal {
public:
    /** @brief Interrupt source: new sample ready (SRC_DRDY). */
    static constexpr uint8_t SOURCE_DATA_READY = 0x01;
    /** @brief Interrupt source: rate-threshold event (SRC_RT). */
    static constexpr uint8_t SOURCE_RATE_THRESHOLD = 0x02;
    /** @brief Interrupt source: FIFO watermark or overflow (SRC_FIFO). */
    static constexpr uint8_t SOURCE_FIFO = 0x04;

    /** @brief Power mode: Standby (register access only). */
    static constexpr uint8_t MODE_STANDBY = 0;
    /** @brief Power mode: Ready (drive circuits running, no measurement). */
    static constexpr uint8_t MODE_READY = 1;
    /** @brief Power mode: Active (measuring). */
    static constexpr uint8_t MODE_ACTIVE = 2;

    /** @brief FIFO disabled. */
    static constexpr uint8_t FIFO_OFF = 0;
    /** @brief FIFO circular mode (oldest sample discarded). */
    static constexpr uint8_t FIFO_CIRCULAR = 1;
    /** @brief FIFO stop mode (stops accepting when full). */
    static constexpr uint8_t FIFO_STOP = 2;

    explicit FXAS21002CFull(RegisterConnection& connection);

    /** @brief Configure ODR, full scale, low-pass bandwidth and range doubling.
     *
     *  Goes to Standby, writes CTRL_REG0 / CTRL_REG3 / DR and returns to the
     *  previous mode.
     *
     *  @param odrHz       12.5, 25, 50, 100, 200, 400 or 800.
     *  @param fullScaleDps 250, 500, 1000 or 2000.
     *  @param bandwidth   Low-pass cutoff code 0-2 (BW; 0 = widest).
     *  @param doubleRange True to double every full scale (FS_DOUBLE).
     *  @return true if written, false for an invalid argument.
     */
    bool configure(float odrHz = 100.0f, uint16_t fullScaleDps = 250, uint8_t bandwidth = 0,
                   bool doubleRange = false);

    /** @brief Set the power mode, waiting the datasheet transition time when entering Active.
     *  @param mode MODE_STANDBY, MODE_READY or MODE_ACTIVE.
     *  @return true if written, false for an invalid mode. */
    bool setMode(uint8_t mode);

    /** @brief Software-reset the chip and re-apply the Minimal defaults.
     *
     *  The RST write is not acknowledged; the NACK is ignored. The chip is
     *  left in Standby: call setMode(MODE_ACTIVE) to resume measurement. */
    void reset();

    /** @brief Read the device ID register (0xD7). */
    uint8_t whoAmI();

    /** @brief Read the raw signed 16-bit counts. */
    void gyroRaw(int16_t& x, int16_t& y, int16_t& z);

    /** @brief Read the angular rate in degrees per second. */
    void gyroDps(float& x, float& y, float& z);

    /** @brief Read the die temperature (TEMP, 1 °C/LSB, valid only in Active mode).
     *  @return Temperature in °C. */
    int8_t temperature();

    /** @brief True if DR_STATUS[ZYXDR] reports a new sample on all axes. */
    bool dataReady();

    /** @brief Read DR_STATUS (data-ready and overwrite flags). */
    uint8_t readStatus();

    /** @brief Run the built-in self-test.
     *
     *  Measures at ±2000 dps with ST = 0 and ST = 1 and returns the per-axis
     *  difference. The datasheet expects an absolute delta of 7000-25000
     *  counts; the device must be stationary. Configuration and mode are
     *  restored afterwards.
     *
     *  @param[out] dx,dy,dz Count deltas. */
    void selfTest(int16_t& dx, int16_t& dy, int16_t& dz);

    /** @brief Enable or disable the high-pass filter and select its cutoff.
     *  @param enable True to enable (HPF_EN).
     *  @param cutoff SEL code 0-3 (0 = highest cutoff).
     *  @return true if written, false for a cutoff outside 0-3. */
    bool setHighPass(bool enable, uint8_t cutoff = 0);

    /** @brief Configure the 32-sample FIFO.
     *  @param mode      FIFO_OFF, FIFO_CIRCULAR or FIFO_STOP.
     *  @param watermark 0-32 (0 = no watermark flag).
     *  @return true if written, false for an invalid argument. */
    bool setFifo(uint8_t mode, uint8_t watermark = 0);

    /** @brief Number of samples in the FIFO (F_STATUS[F_CNT], 0-32). */
    uint8_t fifoCount();

    /** @brief Drain the FIFO, one 6-byte burst per sample.
     *  @param samples    Output buffer for @p maxSamples × 3 floats (x, y, z in rad/s).
     *  @param maxSamples Capacity of @p samples in sample sets.
     *  @return Number of samples read. */
    size_t readFifo(float* samples, size_t maxSamples);

    /** @brief Select where the register auto-increment wraps after OUT_Z_LSB.
     *  @param enable true to wrap to OUT_X_MSB (0x01), false to wrap to STATUS. */
    void setWrapToOne(bool enable);

    /** @brief Configure rate-threshold detection.
     *
     *  THS = round(threshold / (256 × sensitivity)) − 1, clamped 0-127.
     *
     *  @param thresholdDps Threshold in °/s (absolute value).
     *  @param axes         Axis mask X=1, Y=2, Z=4.
     *  @param count        Debounce count in ODR periods, 0-255.
     *  @param latch        Latch events until readRateThreshold() (ELE).
     *  @param clearOnBelow Reset the debounce counter when the rate falls below the threshold (DBCNTM). */
    void setRateThreshold(float thresholdDps, uint8_t axes = 7, uint8_t count = 1, bool latch = false,
                          bool clearOnBelow = false);

    /** @brief Read RT_SRC; this clears latched events. */
    uint8_t readRateThreshold();

    /** @brief Configure the INT1/INT2 polarity and driver (IPOL, PP_OD).
     *  @param activeHigh True for active-high (default active-low).
     *  @param openDrain  True for open-drain (open-source when active-high). */
    void setInterruptPin(bool activeHigh = false, bool openDrain = false);

    /** @brief Enable one interrupt source and route it to INT1 or INT2.
     *  @param source One SOURCE_* constant.
     *  @param pin    1 for INT1, 2 for INT2.
     *  @return true if written, false for an invalid source or pin. */
    bool enableInterrupt(uint8_t source, uint8_t pin = 1);

    /** @brief Disable one interrupt source.
     *  @return true if written, false for an invalid source. */
    bool disableInterrupt(uint8_t source);

    /** @brief Read INT_SRC_FLAG and return the source bits (mask of SOURCE_*). */
    uint8_t pollInterrupt();

    /** @brief Subscribe to the INT1 or INT2 line.
     *
     *  The edge direction follows the configured polarity. Requires an
     *  InputPin — either the one on the connection or an explicit override.
     *
     *  @param callback Called with the pollInterrupt() mask on every edge.
     *  @param pin      1 for INT1, 2 for INT2.
     *  @param intPin   Optional InputPin overriding the connection's own INT pin. */
    void onInterrupt(void (*callback)(uint8_t status), uint8_t pin = 1, InputPin* intPin = nullptr);

    /** @brief Unsubscribe from the INT line. */
    void offInterrupt();

private:
    uint8_t _enterStandby();
    void    _restore(uint8_t prev);
    static bool _sourceBits(uint8_t source, uint8_t& enable, uint8_t& route);
    void    _handleEdge();
    static void _edgeTrampoline();

    void (*_callback)(uint8_t status) = nullptr;
    InputPin* _intPinUsed = nullptr;
    static FXAS21002CFull* _activeInstance;
};
