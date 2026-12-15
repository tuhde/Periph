#include <SPI.h>
#include <Periph.h>

#ifndef TEST_CS_PIN
#define TEST_CS_PIN 10
#endif

SPISettings settings(5000000, MSBFIRST, SPI_MODE0);
    SPIConnection connection(SPI, TEST_CS_PIN, settings);                  // Create SPI connection, (SPI, cs_pin=10, settings) → SPIConnection

void setup() {
    Serial.begin(115200);
    delay(2000);
    SPI.begin();
    char line[96];
    (void)line;

    SX1272Full radio(connection, 868000000UL, true, nullptr);        // Construct and initialise the SX1272, (connection, frequency_hz=860e6–1020e6, pa_boost=true, reset_pin=nullptr) → SX1272Full
                                                                     // without a reset pin the driver waits 10 ms for the power-on reset

    radio.configure(7, 125, 5);                                      // Configure LoRa modem, (sf=7, bandwidth_khz=125, coding_rate=5, crc=true, implicit_length=0) → bool
                                                                     // SF7 / 125 kHz / 4/5 keeps the airtime low so the round trip fits in a 1 s window

    uint8_t buf[255];
    size_t len = 0;
    int lost = 0;
    const int total = 10;

    for (int n = 0; n < total; n++) {
        // Listen before talk
        if (radio.channel_active()) {                                // Channel activity detection, () → bool
            snprintf(line, sizeof(line), "[%2d] channel busy, skipping\n", n); Serial.print(line);
            lost++;
            continue;
        }

        // Send a 4-byte big-endian counter
        uint8_t tx[4] = { 0, 0, (uint8_t)(n >> 8), (uint8_t)n };
        uint32_t t0 = millis();
        radio.send(tx, sizeof(tx));                                  // Send packet, (data, len=1–255) → bool

        // Wait for the echo from the second node
        bool got = radio.receive(buf, len, 1000);                    // Receive single packet, (buf[255], len, timeout_ms=1000) → bool
        uint32_t t1 = millis();

        if (got && len == sizeof(tx) && memcmp(buf, tx, len) == 0) {
            snprintf(line, sizeof(line), "[%2d] echo=%u B  rtt=%lu ms  rssi=%d dBm  snr=%d dB\n", n, (unsigned)len, (unsigned long)(t1 - t0), (int)lroundf(radio.last_packet_rssi()), (int)lroundf(radio.last_packet_snr())); Serial.print(line);
                                                                     // last_packet_rssi() → float dBm, last_packet_snr() → float dB
        } else {
            lost++;
            snprintf(line, sizeof(line), "[%2d] no echo\n", n); Serial.print(line);
        }
        delay(200);
    }

    snprintf(line, sizeof(line), "done: %d/%d successful, %d lost\n", total - lost, total, lost); Serial.print(line);
}

void loop() {
}
