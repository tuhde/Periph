#include <cstdio>
#include <cstring>
#include <cmath>
#include <time.h>
#include <unistd.h>
#include "SPIConnectionLinux.h"
#include "OutputPinLinux.h"
#include "InputPinLinux.h"
#include "SX1272.h"

#ifndef TEST_SPI_BUS
#define TEST_SPI_BUS 0
#endif
#ifndef TEST_SPI_DEVICE
#define TEST_SPI_DEVICE 0
#endif

#ifndef TEST_GPIO_CHIP
#define TEST_GPIO_CHIP "/dev/gpiochip0"
#endif
#ifndef TEST_RESET_LINE
#define TEST_RESET_LINE 17
#endif
#ifndef TEST_DIO0_LINE
#define TEST_DIO0_LINE 27
#endif

static void on_irq(uint8_t status) {
    (void)status;     // keep short: no I/O beyond reading registers (see SX1272Full::SOURCE_*)
}

int main() {
    OutputPinLinux reset_pin(TEST_GPIO_CHIP, TEST_RESET_LINE);             // Create RESET pin, (chip_path, offset=17) — active high
    InputPinLinux  dio0_pin(TEST_GPIO_CHIP, TEST_DIO0_LINE, 5, false);     // Create DIO0 pin, (chip_path, offset=27, pollIntervalMs=5, pull_up=false)
    SPIConnectionLinux connection(TEST_SPI_BUS, TEST_SPI_DEVICE, 0, 5000000, 0x80, 0, &dio0_pin); // Create SPI connection, (bus, device, mode=0, max_speed_hz=5e6, readBit=0x80, multiByteBit=0, intPin=&dio0_pin) → SPIConnectionLinux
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
        usleep(100 * 1000);
    }
    radio.off_interrupt();                                           // Unsubscribe, () → void
    uint8_t pending = radio.poll_interrupt();                        // Read and clear RegIrqFlags, () → uint8_t — SOURCE_* bits
    (void)pending;
    radio.stop_receive();                                            // Return to STDBY, () → void

    radio.sleep();                                                   // Enter SLEEP mode, () → void — lowest power; FIFO contents are lost
    usleep(250 * 1000);
    radio.standby();                                                 // Enter STANDBY mode, () → void
    radio.reset();                                                   // Pulse RESET and re-run init, () → bool — restores all defaults; false without a reset pin
    return 0;
}
