#pragma once
#include <stdint.h>
#include "../../connection/Connection.h"

/** @brief Decoded TEA5767 status, from one 5-byte read. */
struct TEA5767Status {
    float frequency_mhz;   ///< Tuned frequency in MHz, rounded to 0.05 MHz.
    bool ready;            ///< RF: the last preset or search has completed.
    bool band_limit;       ///< BLF: a search ran into the band limit.
    bool stereo;           ///< STEREO: stereo reception.
    uint8_t signal_level;  ///< Level ADC, 0-15.
    uint8_t if_counter;    ///< Raw IF counter, 0-127.
};

/** @brief TEA5767 single-chip FM stereo radio — minimal interface.
 *
 * Tunes to a station, mutes, and seeks the next station. No configuration
 * required beyond the connection.
 *
 * The TEA5767 has no registers: every write sends five control bytes in
 * fixed order and every read returns five status bytes. This driver keeps a
 * 5-byte shadow of the control bytes and always writes all of them.
 * Defaults match the common modules: 32.768 kHz crystal, high-side
 * injection, US/Europe search band, 50 µs de-emphasis, soft mute, high cut
 * control and stereo noise cancelling on.
 *
 * @param connection     I²C connection bound to address 0x60 (plain read/write).
 * @param frequency_mhz  Initial frequency in MHz, 76.0-108.0 (default 100.0;
 *                       out-of-range values are clamped).
 */
class TEA5767Minimal {
public:
    TEA5767Minimal(Connection& connection, float frequency_mhz = 100.0f);

    /** @brief Preset-tune to a frequency, blocking until the tuning has settled.
     *  @param frequency_mhz Target frequency in MHz, 76.0-108.0.
     *  @return false (and nothing written) if the frequency is out of range.
     */
    bool set_frequency(float frequency_mhz);

    /** @brief Read the currently tuned frequency from the chip.
     *  @return Frequency in MHz from the PLL word in R1/R2, rounded to 0.05 MHz.
     */
    float frequency();

    /** @brief Mute or unmute the audio output.
     *  @param enable true to mute both channels, false to unmute.
     */
    void mute(bool enable);

    /** @brief Search for the next station, blocking until the search ends.
     *
     * The audio is muted during the search. At the band limit (or after a
     * 10 s timeout) the tuner is re-tuned to the frequency it had before.
     *
     *  @param up                 true to search upward, false downward.
     *  @param[out] frequency_mhz Found frequency in MHz if a station was found.
     *  @return true if a station was found, false at the band limit or on timeout.
     */
    bool seek(bool up, float& frequency_mhz);

protected:
    static constexpr uint8_t _MUTE = 0x80;
    static constexpr uint8_t _SM = 0x40;
    static constexpr uint8_t _SUD = 0x80;
    static constexpr uint8_t _SSL_SHIFT = 5;
    static constexpr uint8_t _SSL_MASK = 0x60;
    static constexpr uint8_t _HLSI = 0x10;
    static constexpr uint8_t _MS = 0x08;
    static constexpr uint8_t _MR = 0x04;
    static constexpr uint8_t _ML = 0x02;
    static constexpr uint8_t _SWP1 = 0x01;
    static constexpr uint8_t _SWP2 = 0x80;
    static constexpr uint8_t _STBY = 0x40;
    static constexpr uint8_t _BL = 0x20;
    static constexpr uint8_t _XTAL = 0x10;
    static constexpr uint8_t _SMUTE = 0x08;
    static constexpr uint8_t _HCC = 0x04;
    static constexpr uint8_t _SNC = 0x02;
    static constexpr uint8_t _SI = 0x01;
    static constexpr uint8_t _PLLREF = 0x80;
    static constexpr uint8_t _DTC = 0x40;
    static constexpr uint8_t _RF = 0x80;
    static constexpr uint8_t _BLF = 0x40;
    static constexpr uint8_t _STEREO = 0x80;

    Connection& _connection;
    uint8_t _w[5];
    uint8_t _clock;
    bool _high_side;
    bool _muted;
    float _freq;

    static uint16_t _freq_to_pll(float frequency_mhz, bool high_side, uint8_t clock);
    static float _pll_to_freq(uint16_t pll, bool high_side, uint8_t clock);

    void _write();
    void _read(uint8_t* r);
    void _set_pll(uint16_t pll);
    void _set_bit(uint8_t index, uint8_t mask, bool enable);
    void _wait_tuned();
    void _tune(float frequency_mhz);
};

/** @brief TEA5767 full interface — extends TEA5767Minimal with band, clock,
 *  injection and audio-processing configuration, standby, the software
 *  ports, and status readout.
 *
 * @param connection     I²C connection bound to address 0x60 (plain read/write).
 * @param frequency_mhz  Initial frequency in MHz, 76.0-108.0 (default 100.0).
 */
class TEA5767Full : public TEA5767Minimal {
public:
    static constexpr uint8_t BAND_US_EUROPE = 0;
    static constexpr uint8_t BAND_JAPAN = 1;

    static constexpr uint8_t CLOCK_32K = 0;
    static constexpr uint8_t CLOCK_13M = 1;
    static constexpr uint8_t CLOCK_6M5 = 2;

    static constexpr uint8_t DE_EMPHASIS_50US = 0;
    static constexpr uint8_t DE_EMPHASIS_75US = 1;

    static constexpr uint8_t SSL_LOW = 1;
    static constexpr uint8_t SSL_MID = 2;
    static constexpr uint8_t SSL_HIGH = 3;

    TEA5767Full(Connection& connection, float frequency_mhz = 100.0f);

    /** @brief Change tuner-level settings and re-tune to the current frequency.
     *
     * The PLL word is recomputed because clock and injection side change its
     * meaning.
     *
     *  @param band                BAND_US_EUROPE (87.5-108 MHz) or BAND_JAPAN (76-91 MHz); bounds the search only.
     *  @param clock               CLOCK_32K, CLOCK_13M or CLOCK_6M5.
     *  @param high_side_injection true for high-side, false for low-side LO injection.
     *  @param de_emphasis         DE_EMPHASIS_50US or DE_EMPHASIS_75US.
     *  @param search_stop_level   SSL_LOW, SSL_MID or SSL_HIGH.
     *  @return false (nothing changed) if a constant is out of range.
     */
    bool configure(uint8_t band, uint8_t clock, bool high_side_injection,
                   uint8_t de_emphasis, uint8_t search_stop_level);

    /** @brief Force mono or allow stereo.
     *  @param enable true to force mono, false to allow stereo.
     */
    void set_mono(bool enable);

    /** @brief Mute the left and/or right channel; a muted channel forces mono.
     *  @param left  true to mute the left channel.
     *  @param right true to mute the right channel.
     */
    void set_channel_mute(bool left, bool right);

    /** @brief Enable or disable soft mute (attenuation at low RF level).
     *  @param enable true to enable soft mute.
     */
    void set_soft_mute(bool enable);

    /** @brief Enable or disable high cut control (signal-dependent audio bandwidth).
     *  @param enable true to enable high cut control.
     */
    void set_high_cut_control(bool enable);

    /** @brief Enable or disable stereo noise cancelling (signal-dependent blend).
     *  @param enable true to enable stereo noise cancelling.
     */
    void set_stereo_noise_cancel(bool enable);

    /** @brief Enter or leave standby (low-current mode, bus stays active).
     *
     * Leaving standby blocks until the tuning has settled.
     *  @param enable true to enter standby, false to wake up.
     */
    void standby(bool enable);

    /** @brief Drive one of the open-collector software ports.
     *  @param port 1 (SWPORT1) or 2 (SWPORT2).
     *  @param high true releases the pin (HIGH), false pulls it LOW.
     *  @return false (nothing written) if port is not 1 or 2.
     */
    bool set_port(uint8_t port, bool high);

    /** @brief Route the ready flag to pin SWPORT1 instead of software port 1.
     *  @param enable true to make SWPORT1 the ready-flag output.
     */
    void set_search_indicator(bool enable);

    /** @brief Check the ready flag.
     *  @return true if the last preset or search has completed.
     */
    bool is_ready();

    /** @brief Check the band limit flag.
     *  @return true if a search ran into the band limit.
     */
    bool band_limit_reached();

    /** @brief Check the stereo indicator.
     *  @return true if the station is received in stereo.
     */
    bool is_stereo();

    /** @brief Read the level ADC.
     *  @return Signal level 0-15 (about 3 dB per step, no absolute scale).
     */
    uint8_t signal_level();

    /** @brief Read the IF counter.
     *  @return Raw IF count 0-127; about 0x37 (225 kHz) when on tune.
     */
    uint8_t if_counter();

    /** @brief Read and decode all status fields from one 5-byte read.
     *  @return Decoded status snapshot.
     */
    TEA5767Status read_status();

private:
    uint8_t _band;
};
