#pragma once
#include <stdint.h>
#include <stddef.h>
#include "../../connection/Connection.h"

/** @brief SX1272 / SX1273 LoRa transceiver (Semtech, 860-1020 MHz), LoRa mode only.
 *
 * The register layout differs from the SX1276 used by the RFM9x modules, so
 * this driver shares no code with RFM9x. The SPI address byte carries the
 * write bit in bit 7 (1 = write), so the driver takes a plain Connection and
 * builds the address byte itself.
 *
 * Default configuration (baked in at construction): SF7, BW 125 kHz, CR 4/5,
 * explicit header, CRC on, preamble 8, sync word 0x12, +17 dBm on PA_BOOST
 * (+14 dBm on RFO), AGC and LNA boost on.
 *
 * Regulation: the default +17 dBm exceeds what some bands allow (for example
 * 14 dBm ERP in most of the EU 863-870 MHz band). The user is responsible for
 * transmit power and duty cycle. Which of RFO and PA_BOOST reaches the antenna
 * depends on the board; the wrong choice gives very short range without an
 * error.
 *
 * There are no exceptions: construction failures (wrong RegVersion, frequency
 * out of range) are reported by valid(); operations return bool.
 */
class _SX1272Base {
public:
    /** @brief Lowest carrier frequency in Hz. */
    static constexpr uint32_t FREQ_MIN_HZ = 860000000UL;
    /** @brief Highest carrier frequency in Hz. */
    static constexpr uint32_t FREQ_MAX_HZ = 1020000000UL;

    /** @brief Interrupt source flags: the bits of RegIrqFlags reported by poll_interrupt(). */
    static constexpr uint8_t SOURCE_RX_TIMEOUT        = 0x80;
    static constexpr uint8_t SOURCE_RX_DONE           = 0x40;
    static constexpr uint8_t SOURCE_PAYLOAD_CRC_ERROR = 0x20;
    static constexpr uint8_t SOURCE_VALID_HEADER      = 0x10;
    static constexpr uint8_t SOURCE_TX_DONE           = 0x08;
    static constexpr uint8_t SOURCE_CAD_DONE          = 0x04;
    static constexpr uint8_t SOURCE_FHSS_CHANGE_CH    = 0x02;
    static constexpr uint8_t SOURCE_CAD_DETECTED      = 0x01;

    /** @brief True if construction succeeded (frequency in range and RegVersion == 0x22). */
    bool valid() const { return _valid; }

    /** @brief Transmit one packet and wait for TxDone.
     *  @param data Payload bytes.
     *  @param len  Payload length, 1-255; in implicit header mode exactly the configured
     *              implicit length.
     *  @return false if the length is invalid or TxDone did not arrive within
     *          2 x time on air + 100 ms (the chip is returned to STDBY).
     */
    bool send(const uint8_t* data, size_t len);

    /** @brief Receive a single packet.
     *  @param buf Output buffer, at least 255 bytes.
     *  @param len Output: payload length (0 when nothing was received).
     *  @param timeout_ms Receive timeout in milliseconds (default 2000).
     *  @return true if a packet without payload CRC error was received.
     */
    bool receive(uint8_t* buf, size_t& len, uint32_t timeout_ms = 2000);

protected:
    /** @brief Construct, reset (RESET pin or 10 ms wait), verify the chip and run the init sequence.
     *
     *  These are constructor arguments rather than fields a derived class sets afterwards:
     *  the base constructor already runs the register sequence.
     *  @param connection  SPI connection (mode 0, at most 10 MHz).
     *  @param frequency_hz Carrier frequency in Hz (860-1020 MHz).
     *  @param pa_boost    true if the antenna is wired to PA_BOOST, false for RFO.
     *  @param max_sf      Highest spreading factor of the variant (12 or 9).
     *  @param reset_pin   Optional OutputPin wired to RESET (active high).
     */
    _SX1272Base(Connection& connection, uint32_t frequency_hz, bool pa_boost,
                uint8_t max_sf, OutputPin* reset_pin);

    // Full-stage methods, protected here and re-exposed by _SX1272FullT.
    bool reset();
    bool configure(uint8_t sf, uint16_t bandwidth_khz, uint8_t coding_rate,
                   bool crc = true, uint8_t implicit_length = 0);
    bool set_frequency(uint32_t frequency_hz);
    void set_tx_power(int8_t power_dbm);
    void set_tx_power(int8_t power_dbm, bool pa_boost);
    bool set_preamble_length(uint16_t symbols);
    void set_sync_word(uint8_t sync_word);
    void set_invert_iq(bool rx = false, bool tx = false);
    bool receive(uint8_t* buf, size_t& len, uint32_t timeout_ms, bool use_interrupt);
    bool receive_continuous();
    bool read_packet(uint8_t* buf, size_t& len);
    void stop_receive();
    bool channel_active();
    float time_on_air(uint8_t length) const;
    float rssi();
    float last_packet_rssi();
    float last_packet_snr();
    void on_interrupt(void (*callback)(uint8_t status));
    void off_interrupt();
    uint8_t poll_interrupt();
    void sleep();
    void standby();
    uint8_t version();
    bool timed_out() const { return _timed_out; }

private:
    Connection& _connection;

    static constexpr uint8_t REG_FIFO            = 0x00;
    static constexpr uint8_t REG_OP_MODE         = 0x01;
    static constexpr uint8_t REG_FRF_MSB         = 0x06;
    static constexpr uint8_t REG_FRF_MID         = 0x07;
    static constexpr uint8_t REG_FRF_LSB         = 0x08;
    static constexpr uint8_t REG_PA_CONFIG       = 0x09;
    static constexpr uint8_t REG_OCP             = 0x0B;
    static constexpr uint8_t REG_LNA             = 0x0C;
    static constexpr uint8_t REG_FIFO_ADDR_PTR   = 0x0D;
    static constexpr uint8_t REG_FIFO_TX_BASE    = 0x0E;
    static constexpr uint8_t REG_FIFO_RX_BASE    = 0x0F;
    static constexpr uint8_t REG_FIFO_RX_CURRENT = 0x10;
    static constexpr uint8_t REG_IRQ_FLAGS_MASK  = 0x11;
    static constexpr uint8_t REG_IRQ_FLAGS       = 0x12;
    static constexpr uint8_t REG_RX_NB_BYTES     = 0x13;
    static constexpr uint8_t REG_PKT_SNR         = 0x19;
    static constexpr uint8_t REG_PKT_RSSI        = 0x1A;
    static constexpr uint8_t REG_RSSI            = 0x1B;
    static constexpr uint8_t REG_MODEM_CONFIG_1  = 0x1D;
    static constexpr uint8_t REG_MODEM_CONFIG_2  = 0x1E;
    static constexpr uint8_t REG_SYMB_TIMEOUT    = 0x1F;
    static constexpr uint8_t REG_PREAMBLE_MSB    = 0x20;
    static constexpr uint8_t REG_PREAMBLE_LSB    = 0x21;
    static constexpr uint8_t REG_PAYLOAD_LENGTH  = 0x22;
    static constexpr uint8_t REG_MAX_PAYLOAD_LEN = 0x23;
    static constexpr uint8_t REG_HOP_PERIOD      = 0x24;
    static constexpr uint8_t REG_DETECT_OPTIMIZE = 0x31;
    static constexpr uint8_t REG_INVERT_IQ       = 0x33;
    static constexpr uint8_t REG_DETECT_THRESH   = 0x37;
    static constexpr uint8_t REG_SYNC_WORD       = 0x39;
    static constexpr uint8_t REG_INVERT_IQ2      = 0x3B;
    static constexpr uint8_t REG_DIO_MAPPING_1   = 0x40;
    static constexpr uint8_t REG_VERSION         = 0x42;
    static constexpr uint8_t REG_PA_DAC          = 0x5A;

    static constexpr uint8_t LORA         = 0x80;
    static constexpr uint8_t MODE_SLEEP   = 0x00;
    static constexpr uint8_t MODE_STANDBY = 0x01;
    static constexpr uint8_t MODE_TX      = 0x03;
    static constexpr uint8_t MODE_RX_CONT = 0x05;
    static constexpr uint8_t MODE_RX_SINGLE = 0x06;
    static constexpr uint8_t MODE_CAD     = 0x07;

    static constexpr uint8_t DIO0_RX_DONE  = 0x00;
    static constexpr uint8_t DIO0_TX_DONE  = 0x40;
    static constexpr uint8_t DIO0_CAD_DONE = 0x80;

    static constexpr uint8_t  EXPECTED_VERSION = 0x22;
    static constexpr uint32_t FXOSC            = 32000000UL;

    void _write_reg(uint8_t reg, uint8_t value);
    uint8_t _read_reg(uint8_t reg);
    void _burst_write(uint8_t reg, const uint8_t* data, size_t len);
    void _burst_read(uint8_t reg, uint8_t* buf, size_t len);
    void _pulse_reset();
    bool _init_registers();
    void _write_modem_config();
    void _write_frequency(uint32_t frequency_hz);
    void _write_tx_power(int8_t power_dbm, bool pa_boost);
    void _start_operation(uint8_t dio0);
    bool _read_payload(uint8_t* buf, size_t& len);
    float _symbol_time_s() const;
    bool _receive(uint8_t* buf, size_t& len, uint32_t timeout_ms, bool use_pin);
    static void _delay_ms(uint32_t ms);
    static uint32_t _millis();
    void _handle_edge();
    static void _edge_trampoline();

    OutputPin* _reset_pin;
    InputPin*  _int_pin = nullptr;
    void (*_callback)(uint8_t status) = nullptr;
    static _SX1272Base* _activeInstance;

    uint32_t _frequency_hz;
    uint8_t  _max_sf;
    bool     _pa_boost;
    bool     _valid = false;
    bool     _timed_out = false;
    bool     _rx_pending = false;
    bool     _crc_on = true;
    uint8_t  _sf = 7;
    uint8_t  _bw_code = 0;
    uint16_t _bw_khz = 125;
    uint8_t  _cr_code = 1;
    uint8_t  _ldro = 0;
    uint8_t  _implicit_length = 0;
    uint16_t _preamble = 8;
    uint16_t _symb_timeout = 0x64;
};

/** @brief SX1272 minimal driver: send and receive LoRa packets (SF 6-12). */
class SX1272Minimal : public _SX1272Base {
public:
    /** @brief Construct and initialise the SX1272.
     *  @param connection   SPI connection (mode 0, at most 10 MHz).
     *  @param frequency_hz Carrier frequency in Hz (860-1020 MHz).
     *  @param pa_boost     true if the antenna is wired to PA_BOOST (default), false for RFO.
     */
    SX1272Minimal(Connection& connection, uint32_t frequency_hz, bool pa_boost = true)
        : _SX1272Base(connection, frequency_hz, pa_boost, 12, nullptr) {}

protected:
    SX1272Minimal(Connection& connection, uint32_t frequency_hz, bool pa_boost, OutputPin* reset_pin)
        : _SX1272Base(connection, frequency_hz, pa_boost, 12, reset_pin) {}
};

/** @brief SX1273 minimal driver: send and receive LoRa packets (SF 6-9). */
class SX1273Minimal : public _SX1272Base {
public:
    /** @brief Construct and initialise the SX1273.
     *  @param connection   SPI connection (mode 0, at most 10 MHz).
     *  @param frequency_hz Carrier frequency in Hz (860-1020 MHz).
     *  @param pa_boost     true if the antenna is wired to PA_BOOST (default), false for RFO.
     */
    SX1273Minimal(Connection& connection, uint32_t frequency_hz, bool pa_boost = true)
        : _SX1272Base(connection, frequency_hz, pa_boost, 9, nullptr) {}

protected:
    SX1273Minimal(Connection& connection, uint32_t frequency_hz, bool pa_boost, OutputPin* reset_pin)
        : _SX1272Base(connection, frequency_hz, pa_boost, 9, reset_pin) {}
};

/** @brief Full-stage API shared by SX1272Full and SX1273Full; extends a Minimal class.
 *
 * Adds the optional RESET pin, complete LoRa configuration, channel activity
 * detection, RSSI/SNR and the DIO0 interrupt (rising edge on connection.intPin()).
 */
template <class Minimal>
class _SX1272FullT : public Minimal {
public:
    /** @brief Construct and initialise the chip.
     *  @param connection   SPI connection (mode 0, at most 10 MHz); its intPin() is DIO0 (active high).
     *  @param frequency_hz Carrier frequency in Hz (860-1020 MHz).
     *  @param pa_boost     true for the PA_BOOST pin (default), false for RFO.
     *  @param reset_pin    Optional OutputPin wired to RESET (active high). The driver drives it low
     *                      after the pulse; a board that can float the pin may do so instead.
     */
    _SX1272FullT(Connection& connection, uint32_t frequency_hz, bool pa_boost = true,
                 OutputPin* reset_pin = nullptr)
        : Minimal(connection, frequency_hz, pa_boost, reset_pin) {}

    /** @brief Pulse RESET and re-run the init sequence (restores all defaults).
     *  @return false if no reset pin was given or the chip no longer answers. */
    using _SX1272Base::reset;
    /** @brief Configure the LoRa modem.
     *  @param sf              Spreading factor 6-12 (SX1273: 6-9).
     *  @param bandwidth_khz   125, 250 or 500.
     *  @param coding_rate     Denominator 5-8 (4/5 ... 4/8).
     *  @param crc             true to append and check a payload CRC.
     *  @param implicit_length > 0 selects implicit header with this payload length; required for SF6.
     *  @return false (nothing written) if an argument is out of range. */
    using _SX1272Base::configure;
    /** @brief Set the carrier frequency (goes to STDBY first).
     *  @return false if outside 860-1020 MHz. */
    using _SX1272Base::set_frequency;
    /** @brief Set the TX power; set_tx_power(dbm) keeps the current pin,
     *         set_tx_power(dbm, pa_boost) selects it.
     *  RFO -1..+14 dBm; PA_BOOST +2..+17, or +20 (high power, duty cycle at most 1 %);
     *  18 and 19 dBm are clamped to 17. */
    using _SX1272Base::set_tx_power;
    /** @brief Set the preamble length, 6-65535 symbols.
     *  @return false if out of range. */
    using _SX1272Base::set_preamble_length;
    /** @brief Set the sync word (0x12 private, 0x34 LoRaWAN). */
    using _SX1272Base::set_sync_word;
    /** @brief Invert I/Q on the receive and/or transmit path. */
    using _SX1272Base::set_invert_iq;
    using _SX1272Base::receive;
    /** @brief Enter continuous receive mode (fetch packets with read_packet()). */
    using _SX1272Base::receive_continuous;
    /** @brief Fetch the next packet received in continuous mode.
     *  @param buf Output buffer, at least 255 bytes.
     *  @param len Output: payload length.
     *  @return true if a packet without CRC error was waiting. */
    using _SX1272Base::read_packet;
    /** @brief Leave receive mode and return to STDBY. */
    using _SX1272Base::stop_receive;
    /** @brief Run channel activity detection.
     *  @return true if a LoRa preamble was detected; false if idle (or timed_out()). */
    using _SX1272Base::channel_active;
    /** @brief Time on air of a packet with the current settings, in seconds.
     *  @param length Payload length in bytes. */
    using _SX1272Base::time_on_air;
    /** @brief Current channel RSSI in dBm (valid in RX modes). */
    using _SX1272Base::rssi;
    /** @brief RSSI of the last received packet in dBm. */
    using _SX1272Base::last_packet_rssi;
    /** @brief SNR of the last received packet in dB (0.25 dB resolution). */
    using _SX1272Base::last_packet_snr;
    /** @brief Subscribe to DIO0 (rising edge on connection.intPin()); the callback receives RegIrqFlags. */
    using _SX1272Base::on_interrupt;
    /** @brief Unsubscribe from DIO0. */
    using _SX1272Base::off_interrupt;
    /** @brief Read and clear RegIrqFlags; an RxDone without CRC error stays pending for read_packet().
     *  @return The flags before clearing (SOURCE_* bits). */
    using _SX1272Base::poll_interrupt;
    /** @brief Enter SLEEP mode (lowest power; FIFO contents are lost). */
    using _SX1272Base::sleep;
    /** @brief Enter STANDBY mode (crystal on, FIFO accessible). */
    using _SX1272Base::standby;
    /** @brief Read RegVersion (0x22). */
    using _SX1272Base::version;
    /** @brief True if the last channel_active() gave up waiting for CadDone. */
    using _SX1272Base::timed_out;
};

/** @brief SX1272 full driver: complete LoRa configuration, CAD, RSSI/SNR, interrupt. */
class SX1272Full : public _SX1272FullT<SX1272Minimal> {
public:
    /** @brief Construct and initialise the SX1272 (see _SX1272FullT). */
    SX1272Full(Connection& connection, uint32_t frequency_hz, bool pa_boost = true,
               OutputPin* reset_pin = nullptr)
        : _SX1272FullT<SX1272Minimal>(connection, frequency_hz, pa_boost, reset_pin) {}
};

/** @brief SX1273 full driver: complete LoRa configuration, CAD, RSSI/SNR, interrupt (SF 6-9). */
class SX1273Full : public _SX1272FullT<SX1273Minimal> {
public:
    /** @brief Construct and initialise the SX1273 (see _SX1272FullT). */
    SX1273Full(Connection& connection, uint32_t frequency_hz, bool pa_boost = true,
               OutputPin* reset_pin = nullptr)
        : _SX1272FullT<SX1273Minimal>(connection, frequency_hz, pa_boost, reset_pin) {}
};
