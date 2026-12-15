#pragma once
#include <stdint.h>
#include "../../connection/Connection.h"
#include "../../connection/InputPin.h"
#include "../../connection/OutputPin.h"

/** @brief Si4702/03 FM stereo radio tuner (Silicon Labs, 76-108 MHz) — minimal interface.
 *
 * One driver serves both parts: the Si4703 adds an RDS/RBDS decoder to the
 * otherwise identical Si4702. Tunes, sets the volume, mutes and seeks.
 *
 * The chip has no register pointer on I2C: writes always start at register
 * 0x02 and reads at 0x0A (wrapping from 0x0F to 0x00). The driver keeps a
 * shadow of registers 0x02-0x07 and resends 0x02 upward on every change;
 * register 0x07 is only written during crystal start-up and in standby().
 *
 * The chip must be reset into 2-wire mode (reset_2wire()) since power-on,
 * before the I2C bus is created. Its 3-wire interface is not SPI compatible
 * and is not supported.
 *
 * The constructor runs the initialization sequence (about 0.3 s, 0.9 s with
 * the crystal oscillator). Check found() afterwards.
 */
class Si4703Minimal {
public:
    static constexpr uint8_t BAND_US_EUROPE = 0;   ///< 87.5-108 MHz
    static constexpr uint8_t BAND_JAPAN_WIDE = 1;  ///< 76-108 MHz
    static constexpr uint8_t BAND_JAPAN = 2;       ///< 76-90 MHz

    static constexpr uint8_t SPACE_200K = 0;
    static constexpr uint8_t SPACE_100K = 1;
    static constexpr uint8_t SPACE_50K = 2;

    static constexpr uint8_t GPIO_HIGH_Z = 0;
    static constexpr uint8_t GPIO_FUNCTION = 1;
    static constexpr uint8_t GPIO_LOW = 2;
    static constexpr uint8_t GPIO_HIGH = 3;

    static constexpr uint8_t SOURCE_RDS_READY = 0x01;
    static constexpr uint8_t SOURCE_SEEK_TUNE_COMPLETE = 0x02;

    /** @brief Reset the chip into 2-wire (I2C) mode. Call before creating the I2C bus.
     *
     * With @p sdio (datasheet method 1) SDIO is held low during the rising edge
     * of RST; SEN must be high. Without it (method 2) the board straps GPIO1
     * and GPIO3 high and only RST is pulsed. The caller releases SDIO afterwards.
     *
     *  @param rst  OutputPin wired to RST (active low).
     *  @param sdio Optional OutputPin wired to SDIO (nullptr for method 2).
     */
    static void reset_2wire(OutputPin& rst, OutputPin* sdio = nullptr);

    /** @brief Construct and initialise the tuner.
     *  @param connection         I2C connection bound to address 0x10 (plain read/write).
     *  @param frequency_mhz      Initial frequency in MHz (default 100.0).
     *  @param volume             Initial volume, 0 (mute) to 15 (default 8).
     *  @param crystal_oscillator true if a 32.768 kHz crystal sits on RCLK and GPIO3.
     */
    Si4703Minimal(Connection& connection, float frequency_mhz = 100.0f, uint8_t volume = 8,
                  bool crystal_oscillator = false);

    /** @brief True if DEVICEID read 0x1242 and the initialization completed. */
    bool found() const { return _found; }

    /** @brief Tune to the nearest channel, blocking until the tune completes.
     *  @param frequency_mhz Target frequency in MHz.
     *  @return false (and nothing happens) if the frequency is outside the band or the chip is
     *  in standby; false if the tune timed out.
     */
    bool set_frequency(float frequency_mhz);

    /** @brief Read the tuned frequency.
     *  @return Frequency in MHz, from READCHAN.
     */
    float frequency();

    /** @brief Set the output volume.
     *  @param level 0 (mute) to 15 (maximum); larger values do nothing.
     */
    void set_volume(uint8_t level);

    /** @brief Mute or unmute the audio output.
     *  @param enable true to mute (DMUTE = 0), false for normal operation.
     */
    void mute(bool enable);

    /** @brief Seek to the next station, blocking until the seek completes.
     *  @param up                 true to seek upward, false downward.
     *  @param[out] frequency_mhz New frequency in MHz if a station was found.
     *  @return true if a station was found, false on band limit (SF/BL) or timeout.
     */
    bool seek(bool up, float& frequency_mhz);

protected:
    static constexpr uint16_t _DSMUTE = 0x8000;
    static constexpr uint16_t _DMUTE = 0x4000;
    static constexpr uint16_t _MONO = 0x2000;
    static constexpr uint16_t _RDSM = 0x0800;
    static constexpr uint16_t _SKMODE = 0x0400;
    static constexpr uint16_t _SEEKUP = 0x0200;
    static constexpr uint16_t _SEEK = 0x0100;
    static constexpr uint16_t _DISABLE = 0x0040;
    static constexpr uint16_t _ENABLE = 0x0001;
    static constexpr uint16_t _TUNE = 0x8000;
    static constexpr uint16_t _RDSIEN = 0x8000;
    static constexpr uint16_t _STCIEN = 0x4000;
    static constexpr uint16_t _RDS = 0x1000;
    static constexpr uint16_t _DE = 0x0800;
    static constexpr uint16_t _AGCD = 0x0400;
    static constexpr uint16_t _VOLEXT = 0x0100;
    static constexpr uint16_t _AHIZEN = 0x4000;
    static constexpr uint16_t _RDSR = 0x8000;
    static constexpr uint16_t _STC = 0x4000;
    static constexpr uint16_t _SFBL = 0x2000;
    static constexpr uint16_t _AFCRL = 0x1000;
    static constexpr uint16_t _RDSS = 0x0800;
    static constexpr uint16_t _ST = 0x0100;

    Connection& _connection;
    uint16_t _regs[6];   // registers 0x02-0x07
    uint8_t _band = BAND_US_EUROPE;
    uint8_t _space = SPACE_100K;
    bool _xosc;
    bool _found = false;
    bool _standby = false;
    bool _ahiz = false;
    bool _rds_before = false;
    bool _mute_before = false;
    float _freq_mhz;
    uint8_t _device = 0;
    uint8_t _revision = 0;
    uint8_t _firmware = 0;

    void _write_regs(uint8_t last);
    void _read_words(uint16_t* words, uint8_t count);
    bool _wait_stc(bool set, uint16_t poll_ms, uint32_t timeout_ms, uint16_t* status);
    bool _in_band(float frequency_mhz) const;
    uint16_t _chan(float frequency_mhz) const;
    float _chan_to_freq(uint16_t chan) const;
};

/** @brief Si4702/03 full interface — extends Si4703Minimal with band and seek
 *  configuration, RDS, status, standby and the GPIO2 interrupt.
 *
 *  Constructor arguments are those of Si4703Minimal.
 */
class Si4703Full : public Si4703Minimal {
public:
    Si4703Full(Connection& connection, float frequency_mhz = 100.0f, uint8_t volume = 8,
               bool crystal_oscillator = false);

    /** @brief Select band, channel spacing, de-emphasis and seek limit behaviour; re-tunes.
     *  @param band           BAND_US_EUROPE, BAND_JAPAN_WIDE or BAND_JAPAN.
     *  @param space          SPACE_200K, SPACE_100K or SPACE_50K.
     *  @param de_emphasis_us 50 or 75 microseconds.
     *  @param seek_wrap      true to wrap at the band limit, false to stop.
     *  Invalid arguments do nothing.
     */
    void configure(uint8_t band = BAND_US_EUROPE, uint8_t space = SPACE_100K,
                   uint8_t de_emphasis_us = 50, bool seek_wrap = false);

    /** @brief Set the seek qualifiers.
     *  @param threshold RSSI threshold, 0-127.
     *  @param snr       SNR threshold, 0 (off) to 7.
     *  @param impulse   Impulse-noise threshold, 0 (off) to 15.
     */
    void configure_seek(uint8_t threshold = 25, uint8_t snr = 4, uint8_t impulse = 8);

    /** @brief Force mono output. @param enable true to force mono. */
    void set_mono(bool enable);

    /** @brief Configure soft mute.
     *  @param enable      true to enable soft mute.
     *  @param rate        Attack/recover rate, 0 (fastest) to 3.
     *  @param attenuation 0 = 16 dB, 1 = 14 dB, 2 = 12 dB, 3 = 10 dB.
     */
    void set_softmute(bool enable, uint8_t rate = 0, uint8_t attenuation = 0);

    /** @brief Lower the volume range by 30 dB (VOLEXT). @param enable true for the quieter range. */
    void set_extended_volume_range(bool enable);

    /** @brief Stereo/mono blend range (BLNDADJ). @param range 0-3. */
    void set_stereo_blend(uint8_t range);

    /** @brief Enable or disable the AGC. @param enable true to enable. */
    void set_agc(bool enable);

    /** @brief Configure a general-purpose output.
     *  @param pin  1, 2 or 3.
     *  @param mode GPIO_HIGH_Z, GPIO_FUNCTION (pin 2: interrupt, pin 3: stereo), GPIO_LOW or GPIO_HIGH.
     *  Invalid combinations (function on pin 1, pin 3 with the crystal) do nothing.
     */
    void set_gpio(uint8_t pin, uint8_t mode);

    /** @brief RSSI in dBuV, 0-75. */
    uint8_t signal_strength();
    /** @brief true if the station is received in stereo. */
    bool is_stereo();
    /** @brief true if AFCRL is clear and RSSI is at least the seek threshold. */
    bool is_station();
    /** @brief true on a Si4703 (CHIPID.DEV), false on a Si4702. */
    bool has_rds() const { return _device == 9; }

    /** @brief Enable or disable the RDS decoder (RDS and verbose RDSM). Does nothing on a Si4702. */
    void enable_rds(bool enable);
    /** @brief true if RDSS is set (verbose mode). */
    bool rds_synchronized();
    /** @brief true if a new RDS group is ready (RDSR). */
    bool rds_ready();

    /** @brief Read the four RDS blocks if a group is ready.
     *  @param[out] block_a,block_b,block_c,block_d Raw blocks.
     *  @param max_errors Highest tolerated block error level, 0-2.
     *  @return true if filled; false if no group is ready or a block's error level exceeds @p max_errors.
     */
    bool read_rds_group(uint16_t& block_a, uint16_t& block_b, uint16_t& block_c, uint16_t& block_d,
                        uint8_t max_errors = 2);

    /** @brief Power down (true) or up (false) and re-tune.
     *  @param enable true to power down.
     *  @param audio_high_impedance With @p enable, hold the audio outputs at VIO/2.
     *  While in standby, set_frequency(), seek() and the status reads do nothing.
     */
    void standby(bool enable, bool audio_high_impedance = false);

    /** @brief Part identification: device (1 = Si4702, 9 = Si4703), revision, firmware. */
    void part_info(uint8_t& device, uint8_t& revision, uint8_t& firmware) const;

    /** @brief Enable interrupt sources on GPIO2 (SOURCE_* bits). */
    void enable_interrupt(uint8_t source);
    /** @brief Disable interrupt sources; GPIO2 returns to high impedance when none remain. */
    void disable_interrupt(uint8_t source);
    /** @brief Pending SOURCE_* bits from RDSR and STC. */
    uint8_t poll_interrupt();
    /** @brief Subscribe to GPIO2 (falling edge on connection.intPin()); the callback receives the SOURCE_* bits.
     *  Call enable_interrupt() first. Only one instance can be subscribed at a time. */
    void on_interrupt(void (*callback)(uint8_t status));
    /** @brief Unsubscribe. */
    void off_interrupt();

private:
    void _set_ahiz(bool enable);
    void _handle_edge();
    static void _edge_trampoline();

    InputPin* _int_pin = nullptr;
    void (*_callback)(uint8_t status) = nullptr;
    static Si4703Full* _activeInstance;
};
