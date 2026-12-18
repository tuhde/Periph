#pragma once
#include <stdint.h>
#include <stddef.h>
#include "../../connection/RegisterConnection.h"

/** @brief LSM6DSL 6-axis IMU (STMicroelectronics) — minimal interface.
 *
 * Provides 3-axis acceleration and 3-axis angular rate with no configuration
 * beyond the connection. The constructor runs the initialisation sequence:
 * soft reset, WHO_AM_I check, block data update and address auto-increment on,
 * both sensors on.
 *
 * Default configuration (written at construction):
 * - Accelerometer ±2 g, gyroscope ±250 dps
 * - Both output data rates 104 Hz, high-performance mode
 * - FIFO bypass, all interrupt routes off, embedded functions off
 *
 * initialized() is false if WHO_AM_I does not read 0x6A. The sensor-hub I²C
 * master, wrist tilt and 3-wire SPI are out of scope.
 *
 * @param connection   RegisterConnection (I²C at 0x6A with SDO/SA0 = GND /
 *                     0x6B with SA0 = VDD_IO, SMBus, or SPI built with read
 *                     bit 0x80 and no multi-byte bit) pointing at the device.
 */
class LSM6DSLMinimal {
public:
    /** @brief Whether the chip was found and initialised.
     *
     *  false if the identity check or another init step failed (no chip, wrong
     *  chip, wiring problem). Measurement reads fail while it is false: floats
     *  are NAN, integers 0, bool results false.
     *  @return true if the driver is usable. */
    bool initialized() const { return _initialized; }

protected:
    bool _initialized = true;

public:
    LSM6DSLMinimal(RegisterConnection& connection);

    /** @brief Read 3-axis linear acceleration.
     *  @param[out] x  X acceleration in m/s².
     *  @param[out] y  Y acceleration in m/s².
     *  @param[out] z  Z acceleration in m/s².
     */
    void accel(float& x, float& y, float& z);

    /** @brief Read 3-axis angular rate.
     *  @param[out] x  X angular rate in rad/s.
     *  @param[out] y  Y angular rate in rad/s.
     *  @param[out] z  Z angular rate in rad/s.
     */
    void gyro(float& x, float& y, float& z);

protected:
    static constexpr uint8_t REG_FUNC_CFG_ACCESS = 0x01;
    static constexpr uint8_t REG_FIFO_CTRL1      = 0x06;
    static constexpr uint8_t REG_FIFO_CTRL2      = 0x07;
    static constexpr uint8_t REG_FIFO_CTRL3      = 0x08;
    static constexpr uint8_t REG_FIFO_CTRL4      = 0x09;
    static constexpr uint8_t REG_FIFO_CTRL5      = 0x0A;
    static constexpr uint8_t REG_DRDY_PULSE      = 0x0B;
    static constexpr uint8_t REG_INT1_CTRL       = 0x0D;
    static constexpr uint8_t REG_INT2_CTRL       = 0x0E;
    static constexpr uint8_t REG_WHO_AM_I        = 0x0F;
    static constexpr uint8_t REG_CTRL1_XL        = 0x10;
    static constexpr uint8_t REG_CTRL2_G         = 0x11;
    static constexpr uint8_t REG_CTRL3_C         = 0x12;
    static constexpr uint8_t REG_CTRL4_C         = 0x13;
    static constexpr uint8_t REG_CTRL5_C         = 0x14;
    static constexpr uint8_t REG_CTRL6_C         = 0x15;
    static constexpr uint8_t REG_CTRL7_G         = 0x16;
    static constexpr uint8_t REG_CTRL8_XL        = 0x17;
    static constexpr uint8_t REG_CTRL10_C        = 0x19;
    static constexpr uint8_t REG_WAKE_UP_SRC     = 0x1B;
    static constexpr uint8_t REG_STATUS          = 0x1E;
    static constexpr uint8_t REG_OUT_TEMP_L      = 0x20;
    static constexpr uint8_t REG_OUTX_L_G        = 0x22;
    static constexpr uint8_t REG_OUTX_L_XL       = 0x28;
    static constexpr uint8_t REG_FIFO_STATUS1    = 0x3A;
    static constexpr uint8_t REG_FIFO_STATUS2    = 0x3B;
    static constexpr uint8_t REG_FIFO_STATUS3    = 0x3C;
    static constexpr uint8_t REG_FIFO_DATA       = 0x3E;
    static constexpr uint8_t REG_TIMESTAMP0      = 0x40;
    static constexpr uint8_t REG_TIMESTAMP2      = 0x42;
    static constexpr uint8_t REG_STEP_COUNTER    = 0x4B;
    static constexpr uint8_t REG_FUNC_SRC1       = 0x53;
    static constexpr uint8_t REG_TAP_CFG         = 0x58;
    static constexpr uint8_t REG_TAP_THS_6D      = 0x59;
    static constexpr uint8_t REG_INT_DUR2        = 0x5A;
    static constexpr uint8_t REG_WAKE_UP_THS     = 0x5B;
    static constexpr uint8_t REG_WAKE_UP_DUR     = 0x5C;
    static constexpr uint8_t REG_FREE_FALL       = 0x5D;
    static constexpr uint8_t REG_MD1_CFG         = 0x5E;
    static constexpr uint8_t REG_MD2_CFG         = 0x5F;
    static constexpr uint8_t REG_X_OFS_USR       = 0x73;

    static constexpr uint8_t BANKA_PEDO_THS = 0x0F;
    static constexpr uint8_t BANKA_SM_THS   = 0x13;
    static constexpr uint8_t BANKA_PEDO_DEB = 0x14;

    static constexpr uint8_t WHO_AM_I_VALUE = 0x6A;

    RegisterConnection& _connection;
    uint8_t _ctrl1 = 0x00;
    uint8_t _ctrl2 = 0x00;
    uint8_t _ctrl3 = 0x04;
    uint8_t _ctrl4 = 0x00;
    uint8_t _ctrl6 = 0x00;
    uint8_t _ctrl7 = 0x00;
    uint8_t _ctrl8 = 0x00;
    uint8_t _ctrl10 = 0x00;
    uint8_t _accel_fs = 0;
    uint8_t _gyro_fs = 1;
    float   _accel_sens = 0.061f;   // mg/LSB
    float   _gyro_sens = 8.75f;     // mdps/LSB

    void _w(uint8_t reg, uint8_t value);
    uint8_t _r1(uint8_t reg);
    void _update_sens();
    void _soft_reset();
    void _vec(uint8_t reg, float sens, float scale, float& x, float& y, float& z);
    void _reset_and_configure();
};

/** @brief LSM6DSL full interface — extends LSM6DSLMinimal with complete functionality.
 *
 * Adds raw and burst reads, temperature, timestamp, full-scale / ODR / filter
 * configuration, accelerometer offsets, the FIFO, the embedded functions
 * (wake-up, free-fall, tap, orientation, inactivity, pedometer, tilt,
 * significant motion), self-test and interrupts.
 */
class LSM6DSLFull : public LSM6DSLMinimal {
public:
    static constexpr uint16_t SOURCE_DATA_READY_XL        = 0x0001;
    static constexpr uint16_t SOURCE_DATA_READY_G         = 0x0002;
    static constexpr uint16_t SOURCE_DATA_READY_TEMP      = 0x0004;
    static constexpr uint16_t SOURCE_FIFO_THRESHOLD       = 0x0008;
    static constexpr uint16_t SOURCE_FIFO_OVERRUN         = 0x0010;
    static constexpr uint16_t SOURCE_FIFO_FULL            = 0x0020;
    static constexpr uint16_t SOURCE_WAKE_UP              = 0x0040;
    static constexpr uint16_t SOURCE_FREE_FALL            = 0x0080;
    static constexpr uint16_t SOURCE_SLEEP                = 0x0100;
    static constexpr uint16_t SOURCE_SINGLE_TAP           = 0x0200;
    static constexpr uint16_t SOURCE_DOUBLE_TAP           = 0x0400;
    static constexpr uint16_t SOURCE_ORIENTATION          = 0x0800;
    static constexpr uint16_t SOURCE_TILT                 = 0x1000;
    static constexpr uint16_t SOURCE_STEP_DETECTED        = 0x2000;
    static constexpr uint16_t SOURCE_SIGNIFICANT_MOTION   = 0x4000;
    static constexpr uint16_t SOURCE_STEP_OVERFLOW        = 0x8000;

    LSM6DSLFull(RegisterConnection& connection);

    /** @brief Read raw acceleration counts (signed 16-bit, one 6-byte burst). */
    void accel_raw(int16_t& x, int16_t& y, int16_t& z);

    /** @brief Read raw angular-rate counts (signed 16-bit, one 6-byte burst). */
    void gyro_raw(int16_t& x, int16_t& y, int16_t& z);

    /** @brief Read temperature, angular rate and acceleration in one 14-byte burst.
     *  @param[out] accel   Acceleration x, y, z in m/s².
     *  @param[out] gyro    Angular rate x, y, z in rad/s.
     *  @param[out] temp_c  Die temperature in °C.
     */
    void read_all(float accel[3], float gyro[3], float& temp_c);

    /** @brief Read the die temperature in °C. */
    float temperature();

    /** @brief Read the new-data flags (accelerometer, gyroscope, temperature). */
    void data_ready(bool& accel, bool& gyro, bool& temp);

    /** @brief Configure the accelerometer.
     *  @param full_scale  0 = ±2 g, 1 = ±4 g, 2 = ±8 g, 3 = ±16 g.
     *  @param odr         Output data rate code 0–11 (0 power-down, 1 = 12.5 Hz … 10 = 6.66 kHz, 11 = 1.6 Hz low power).
     *  @param low_power   Disable high-performance mode (low power / normal).
     */
    void configure_accel(uint8_t full_scale = 0, uint8_t odr = 4, bool low_power = false);

    /** @brief Configure the gyroscope.
     *  @param full_scale  0 = ±125, 1 = ±250, 2 = ±500, 3 = ±1000, 4 = ±2000 dps.
     *  @param odr         Output data rate code 0–10 (0 power-down, 1 = 12.5 Hz … 10 = 6.66 kHz).
     *  @param low_power   Disable high-performance mode (low power / normal).
     */
    void configure_gyro(uint8_t full_scale = 1, uint8_t odr = 4, bool low_power = false);

    /** @brief Configure the accelerometer filter chain (CTRL1_XL, CTRL8_XL).
     *  @param lpf1_odr_div4    LPF1 bandwidth ODR/4 instead of ODR/2.
     *  @param analog_bw_400hz  Analog bandwidth 400 Hz instead of 1.5 kHz.
     *  @param lpf2             Select LPF2.
     *  @param cutoff           HPCF_XL 0–3.
     *  @param high_pass        Use the high-pass / slope path.
     *  @param low_noise        Composite filter input ODR/4.
     */
    void configure_accel_filters(bool lpf1_odr_div4 = false, bool analog_bw_400hz = false,
                                 bool lpf2 = false, uint8_t cutoff = 0,
                                 bool high_pass = false, bool low_noise = false);

    /** @brief Configure the gyroscope filters (LPF1 bandwidth FTYPE 0–3, high-pass cutoff HPM_G 0–3). */
    void configure_gyro_filters(bool lpf1 = false, uint8_t bandwidth = 0,
                                bool high_pass = false, uint8_t hp_cutoff = 0);

    /** @brief Enable or disable gyroscope sleep mode (CTRL4_C.SLEEP). */
    void set_gyro_sleep(bool enabled);

    /** @brief Read the 24-bit timestamp counter (needs enable_timestamp()). */
    uint32_t timestamp();

    /** @brief Enable the timestamp counter; @p high_resolution selects 25 µs instead of 6.4 ms per LSB. */
    void enable_timestamp(bool enabled = true, bool high_resolution = false);

    /** @brief Reset the timestamp counter (writes 0xAA to TIMESTAMP2_REG). */
    void reset_timestamp();

    /** @brief Set the accelerometer user offsets in m/s² (volatile; fine weight when every value fits, else coarse; Z is negated). */
    void set_accel_offset(float x, float y, float z);

    /** @brief Configure the FIFO (puts it in bypass first, which empties it).
     *  @param mode              0 bypass, 1 FIFO, 3 continuous-to-FIFO, 4 bypass-to-continuous, 6 continuous.
     *  @param odr               FIFO ODR code 0–10.
     *  @param gyro_decimation   0 = not stored, 1 = none, 2–7 = ÷2 ÷3 ÷4 ÷8 ÷16 ÷32.
     *  @param accel_decimation  Same codes for the accelerometer.
     *  @param watermark         Threshold in 16-bit words (0–2047, 0 = off).
     *  @param stop_on_threshold Limit the FIFO depth to the threshold.
     *  @param temperature       Store temperature as the 4th data set.
     */
    void configure_fifo(uint8_t mode = 6, uint8_t odr = 4, uint8_t gyro_decimation = 1,
                        uint8_t accel_decimation = 1, uint16_t watermark = 0,
                        bool stop_on_threshold = false, bool temperature = false);

    /** @brief Raw FIFO_STATUS2 byte (bit 7 watermark, 6 overrun, 5 smart-full, 4 empty). */
    uint8_t fifo_status();

    /** @brief Unread FIFO words (DIFF_FIFO[10:0]). */
    uint16_t fifo_count();

    /** @brief 10-bit FIFO_PATTERN: index of the word the next read returns. */
    uint16_t fifo_pattern();

    /** @brief Read FIFO words, one word per transaction.
     *  @param buf    Receives little-endian words (2 bytes each).
     *  @param words  Capacity of @p buf in words.
     *  @return Number of words read (at most the unread count).
     */
    uint16_t read_fifo(uint8_t* buf, uint16_t words);

    /** @brief Empty the FIFO (bypass, then the configured mode again). */
    void reset_fifo();

    /** @brief Configure wake-up detection (threshold in g, duration 0–3 ODR periods, slope or high-pass filter). */
    void configure_wake_up(float threshold_g = 0.5f, uint8_t duration = 0, bool slope_filter = true);

    /** @brief Configure free-fall detection (nearest of 156 / 219 / 250 / 312 / 344 / 406 / 469 / 500 mg, duration 0–63 ODR periods). */
    void configure_free_fall(uint16_t threshold_mg = 312, uint8_t duration = 3);

    /** @brief Configure tap detection.
     *  @param threshold_g  Threshold in g (resolution full scale / 32).
     *  @param axes         Axis mask (bit 0 X, 1 Y, 2 Z).
     *  @param shock        Shock duration code 0–3.
     *  @param quiet        Quiet time code 0–3.
     *  @param duration     Double-tap gap code 0–15.
     *  @param double_tap   Enable double-tap besides single-tap.
     */
    void configure_tap(float threshold_g = 1.0f, uint8_t axes = 0x07, uint8_t shock = 2,
                       uint8_t quiet = 2, uint8_t duration = 3, bool double_tap = true);

    /** @brief Read the tap source register (clears latched flags): count 0/1/2, axis mask bit 0 X / 1 Y / 2 Z, sign. */
    void tap_status(uint8_t& count, uint8_t& axes, bool& negative);

    /** @brief Configure 4D/6D orientation detection (80, 70, 60 or 50 degrees; four_d disables Z). */
    void configure_orientation(uint8_t threshold_deg = 80, bool four_d = false);

    /** @brief Read the raw D6D_SRC register (clears latched flags). */
    uint8_t orientation();

    /** @brief Configure activity / inactivity (mode 0 off, 1 accel to 12.5 Hz, 2 plus gyro sleep, 3 plus gyro power-down; sleep_duration 0–15). */
    void configure_inactivity(uint8_t mode = 1, uint8_t sleep_duration = 1);

    /** @brief Set TAP_CFG.INTERRUPTS_ENABLE (wake-up, free-fall, tap, 6D, inactivity). */
    void enable_basic_interrupts(bool enabled = true);

    /** @brief Configure the pedometer (bank A; sensors are powered down meanwhile).
     *  @param threshold       Minimum peak threshold ths_min (0–31).
     *  @param use_4g          Process 4 g data instead of 2 g.
     *  @param debounce_time   DEB_TIME 0–31 (× 80 ms).
     *  @param debounce_steps  DEB_STEP 0–7.
     */
    void configure_pedometer(uint8_t threshold = 16, bool use_4g = false,
                             uint8_t debounce_time = 13, uint8_t debounce_steps = 6);

    /** @brief Enable the pedometer and step detector. */
    void enable_pedometer(bool enabled = true);

    /** @brief Read the 16-bit step counter. */
    uint16_t step_count();

    /** @brief Reset the step counter (pulses CTRL10_C.PEDO_RST_STEP). */
    void reset_step_count();

    /** @brief Enable tilt detection. */
    void enable_tilt(bool enabled = true);

    /** @brief Configure the significant-motion threshold (bank A SM_THS; the datasheet states no units). */
    void configure_significant_motion(uint8_t threshold = 6);

    /** @brief Enable significant-motion detection. */
    void enable_significant_motion(bool enabled = true);

    /** @brief Accelerometer self-test; @p xyz receives the output change in m/s². @return true if every axis changes by 90–1700 mg. */
    bool self_test_accel(float xyz[3]);

    /** @brief Gyroscope self-test; @p xyz receives the output change in rad/s. @return true if every axis changes by 150–700 dps. */
    bool self_test_gyro(float xyz[3]);

    /** @brief Soft reset and wait 35 ms; cached state returns to the reset values. */
    void reset();

    /** @brief Configure the interrupt pads (polarity, open-drain, latched events, pulsed data ready, all sources on INT1). */
    void configure_interrupt_pins(bool active_low = false, bool open_drain = false,
                                  bool latched = false, bool pulsed_data_ready = false,
                                  bool all_on_int1 = false);

    /** @brief Route one interrupt source (SOURCE_* constant) to INT1 (1) or INT2 (2). */
    void enable_interrupt(uint16_t source, uint8_t pin = 1);

    /** @brief Remove one interrupt source from INT1 (1) or INT2 (2). */
    void disable_interrupt(uint16_t source, uint8_t pin = 1);

    /** @brief Read the status and source registers (clears latched flags) and return the combined SOURCE_* bits. */
    uint16_t poll_interrupt();

    /** @brief Subscribe to rising edges on the connection's interrupt pin.
     *  The callback receives the poll_interrupt() status for a non-zero status.
     *  Only one LSM6DSLFull instance can be subscribed at a time.
     */
    void on_interrupt(void (*callback)(uint16_t status));

    /** @brief Unsubscribe from interrupt-pin edges. */
    void off_interrupt();

protected:
    uint8_t  _tap_cfg = 0, _tap_ths = 0, _wake_ths = 0, _wake_dur = 0;
    uint8_t  _int1 = 0, _int2 = 0, _md1 = 0, _md2 = 0;
    uint8_t  _fifo_mode_odr = 0;
    uint8_t  _func_users = 0;
    void (*_int_callback)(uint16_t) = nullptr;
    InputPin* _int_pin = nullptr;
    static LSM6DSLFull* _active_instance;

    void _set_ctrl1(uint8_t v);
    void _set_ctrl2(uint8_t v);
    void _set_ctrl3(uint8_t v);
    void _set_ctrl4(uint8_t v);
    void _set_ctrl6(uint8_t v);
    void _set_ctrl7(uint8_t v);
    void _set_ctrl8(uint8_t v);
    void _set_ctrl10(uint8_t v);
    void _set_tap_cfg(uint8_t v);
    void _basic_ints();
    void _func(uint8_t user, bool on);
    void _bank_a_write(const uint8_t regs[], const uint8_t vals[], uint8_t n);
    uint8_t _full_scale_g() const;
    bool _wait_sample(uint8_t mask);
    bool _avg(uint8_t reg, uint8_t mask, float out[3]);
    bool _self_test(uint8_t ctrl_reg, uint8_t ctrl_val, uint8_t st_val, uint8_t data_reg,
                    uint8_t mask, uint8_t saved, float lo, float hi, float lsb, float scale,
                    float out[3]);
    void _route(uint16_t source, uint8_t pin, bool on);
    void _handle_edge();
    static void _edge_trampoline();
};
