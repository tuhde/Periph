#include <stdio.h>
#include <string.h>
#include <math.h>
#include "pico/stdlib.h"
#include <hardware/spi.h>
#include "SPIConnectionPicoSDK.h"
#include "OutputPinPicoSDK.h"
#include "InputPinPicoSDK.h"
#include "SX1272.h"

static const uint MOSI_PIN = 19;
static const uint MISO_PIN = 16;
static const uint SCLK_PIN = 18;
static const uint CS_PIN   = 5;
static const uint RESET_PIN = 14;
static const uint DIO0_PIN  = 15;

static int passed = 0, failed = 0;
static void check_true(bool cond, const char *label) {
    if (cond) { printf("PASS %s\n", label); passed++; }
    else       { printf("FAIL %s\n", label); failed++; }
}

static void on_irq(uint8_t status) {
    (void)status;     // keep short: no I/O beyond reading registers (see SX1272Full::SOURCE_*)
}

int main(void) {
    stdio_init_all();
    sleep_ms(2000);

    spi_init(spi0, 5000000);
    gpio_set_function(MOSI_PIN, GPIO_FUNC_SPI);
    gpio_set_function(MISO_PIN, GPIO_FUNC_SPI);
    gpio_set_function(SCLK_PIN, GPIO_FUNC_SPI);

    OutputPinPicoSDK reset_pin(RESET_PIN);                                 // Create RESET pin, (pin=14) — active high
    InputPinPicoSDK  dio0_pin(DIO0_PIN);                                   // Create DIO0 pin, (pin=15)
    SPIConnectionPicoSDK connection(spi0, CS_PIN, 0x80, 0, &dio0_pin);     // Create SPI connection, (spi0, cs_pin=5, readBit=0x80, multiByteBit=0, intPin=&dio0_pin) → SPIConnectionPicoSDK
    SX1272Full radio(connection, 868000000UL, true, &reset_pin);     // Construct and initialise the SX1272, (connection, frequency_hz=860e6–1020e6, pa_boost=true, reset_pin=nullptr) → SX1272Full
                                                                     // RESET is active high; the driver pulses it for 1 ms, then waits 5 ms

    uint8_t buf[255];
    size_t len = 0;

    bool valid = radio.valid();                                      // Construction check, () → bool — wrong RegVersion or frequency out of range gives false
    uint8_t ver = radio.version();                                   // Read silicon revision, () → uint8_t — 0x22 for SX1272 and SX1273
    printf("valid=%d version=0x%02X\n", valid ? 1 : 0, (unsigned)ver);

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
    printf("time on air (10 B): %.1f ms\n", toa * 1000.0f);
    bool busy = radio.channel_active();                              // Channel activity detection, () → bool — true if a LoRa preamble is on the channel
                                                                     // false and timed_out() == true if CadDone never arrived

    const uint8_t msg[12] = { 'h', 'e', 'l', 'l', 'o', ' ', 's', 'x', '1', '2', '7', '2' };
    if (!busy) radio.send(msg, sizeof(msg));                         // Send packet, (data, len=1–255) → bool
    bool got = radio.receive(buf, len, 2000, true);                  // Receive single packet, (buf[255], len, timeout_ms=2000, use_interrupt=false) → bool
                                                                     // use_interrupt waits on the DIO0 level of connection.intPin()
    if (got) {
    printf("packet len=%u rssi=%.1f dBm snr=%.1f dB\n", (unsigned)len, radio.last_packet_rssi(), radio.last_packet_snr());
                                                                     // last_packet_rssi() → float dBm, last_packet_snr() → float dB (0.25 dB steps)
    }

    radio.on_interrupt(on_irq);                                      // Subscribe to DIO0, (callback(uint8_t status)) → void — rising edge on connection.intPin()
                                                                     // the callback gets the RegIrqFlags value; test it against SX1272Full::SOURCE_*
    radio.receive_continuous();                                      // Enter continuous receive, () → bool
    for (int i = 0; i < 100; i++) {
        if (radio.read_packet(buf, len)) {                           // Fetch continuous-mode packet, (buf[255], len) → bool
            printf("got %u bytes\n", (unsigned)len);
        }
        float level = radio.rssi();                                  // Current channel RSSI, () → float dBm
        (void)level;
        sleep_ms(100);
    }
    radio.off_interrupt();                                           // Unsubscribe, () → void
    uint8_t pending = radio.poll_interrupt();                        // Read and clear RegIrqFlags, () → uint8_t — SOURCE_* bits
    (void)pending;
    radio.stop_receive();                                            // Return to STDBY, () → void

    radio.sleep();                                                   // Enter SLEEP mode, () → void — lowest power; FIFO contents are lost
    sleep_ms(250);
    radio.standby();                                                 // Enter STANDBY mode, () → void
    radio.reset();                                                   // Pulse RESET and re-run init, () → bool — restores all defaults; false without a reset pin
    return 0;
}
