#include <SPI.h>
#include <Periph.h>

#ifndef TEST_CS_PIN
#define TEST_CS_PIN 10
#endif
#ifndef TEST_RESET_PIN
#define TEST_RESET_PIN 9
#endif
#ifndef TEST_DIO0_PIN
#define TEST_DIO0_PIN 2
#endif

SPISettings settings(5000000, MSBFIRST, SPI_MODE0);

class ResetPinArduino : public OutputPin {
public:
    ResetPinArduino(uint8_t pin) : _pin(pin) { pinMode(_pin, OUTPUT); digitalWrite(_pin, LOW); }
    void set(bool high) override { digitalWrite(_pin, high ? HIGH : LOW); }
private:
    uint8_t _pin;
};

    ResetPinArduino reset_pin(TEST_RESET_PIN);                       // Create RESET pin, (pin=9) — active high
    InputPinArduino dio0_pin(TEST_DIO0_PIN);                         // Create DIO0 pin, (pin=2) — needs an interrupt-capable pin
    SPIConnection connection(SPI, TEST_CS_PIN, settings, 0x80, 0, &dio0_pin); // Create SPI connection, (SPI, cs_pin=10, settings, readBit=0x80, multiByteBit=0, intPin=&dio0_pin) → SPIConnection

static void on_irq(uint8_t status) {
    (void)status;     // keep short: no I/O beyond reading registers (see SX1272Full::SOURCE_*)
}

void setup() {
    Serial.begin(115200);
    delay(2000);
    SPI.begin();
    char line[96];
    (void)line;

    SX1272Full radio(connection, 868000000UL, true, &reset_pin);     // Construct and initialise the SX1272, (connection, frequency_hz=860e6–1020e6, pa_boost=true, reset_pin=nullptr) → SX1272Full
                                                                     // RESET is active high; the driver pulses it for 1 ms, then waits 5 ms

    uint8_t buf[255];
    size_t len = 0;

    bool valid = radio.valid();                                      // Construction check, () → bool — wrong RegVersion or frequency out of range gives false
    uint8_t ver = radio.version();                                   // Read silicon revision, () → uint8_t — 0x22 for SX1272 and SX1273
    snprintf(line, sizeof(line), "valid=%d version=0x%02X\n", valid ? 1 : 0, (unsigned)ver); Serial.print(line);

    radio.configure(9, 125, 5, true, 0);                             // Configure LoRa modem, (sf=6–12, bandwidth_khz=125|250|500, coding_rate=5–8, crc=true, implicit_length=0) → bool
                                                                     // implicit_length > 0 selects implicit header with that payload length; SF6 requires it
    radio.set_frequency(868100000UL);                                // Change carrier frequency, (frequency_hz=860e6–1020e6) → bool
    radio.set_tx_power(14);                                          // Set TX power, (power_dbm) → void — keeps the current pin
                                                                     // PA_BOOST +2…+17 dBm (or +20 dBm high power, duty cycle at most 1 %), RFO -1…+14 dBm
    radio.set_tx_power(14, true);                                    // Set TX power, (power_dbm, pa_boost) → void — true = PA_BOOST, false = RFO
    radio.set_preamble_length(8);                                    // Set preamble length, (symbols=6–65535) → bool
    radio.set_sync_word(0x12);                                       // Set sync word, (sync_word) → void — 0x12 private network, 0x34 LoRaWAN
    radio.set_invert_iq(false, false);                               // Invert I/Q, (rx=false, tx=false) → void

    float toa = radio.time_on_air(10);                               // Time on air, (length) → float s — for the current settings
    snprintf(line, sizeof(line), "time on air (10 B): %d ms\n", (int)lroundf(toa * 1000.0f)); Serial.print(line);
    bool busy = radio.channel_active();                              // Channel activity detection, () → bool — true if a LoRa preamble is on the channel
                                                                     // false and timed_out() == true if CadDone never arrived

    const uint8_t msg[12] = { 'h', 'e', 'l', 'l', 'o', ' ', 's', 'x', '1', '2', '7', '2' };
    if (!busy) radio.send(msg, sizeof(msg));                         // Send packet, (data, len=1–255) → bool
    bool got = radio.receive(buf, len, 2000, true);                  // Receive single packet, (buf[255], len, timeout_ms=2000, use_interrupt=false) → bool
                                                                     // use_interrupt waits on the DIO0 level of connection.intPin()
    if (got) {
    snprintf(line, sizeof(line), "packet len=%u rssi=%d dBm snr=%d dB\n", (unsigned)len, (int)lroundf(radio.last_packet_rssi()), (int)lroundf(radio.last_packet_snr())); Serial.print(line);
                                                                     // last_packet_rssi() → float dBm, last_packet_snr() → float dB (0.25 dB steps)
    }

    radio.on_interrupt(on_irq);                                      // Subscribe to DIO0, (callback(uint8_t status)) → void — rising edge on connection.intPin()
                                                                     // the callback gets the RegIrqFlags value; test it against SX1272Full::SOURCE_*
    radio.receive_continuous();                                      // Enter continuous receive, () → bool
    for (int i = 0; i < 100; i++) {
        if (radio.read_packet(buf, len)) {                           // Fetch continuous-mode packet, (buf[255], len) → bool
            snprintf(line, sizeof(line), "got %u bytes\n", (unsigned)len); Serial.print(line);
        }
        float level = radio.rssi();                                  // Current channel RSSI, () → float dBm
        (void)level;
        delay(100);
    }
    radio.off_interrupt();                                           // Unsubscribe, () → void
    uint8_t pending = radio.poll_interrupt();                        // Read and clear RegIrqFlags, () → uint8_t — SOURCE_* bits
    (void)pending;
    radio.stop_receive();                                            // Return to STDBY, () → void

    radio.sleep();                                                   // Enter SLEEP mode, () → void — lowest power; FIFO contents are lost
    delay(250);
    radio.standby();                                                 // Enter STANDBY mode, () → void
    radio.reset();                                                   // Pulse RESET and re-run init, () → bool — restores all defaults; false without a reset pin
}

void loop() {
}
