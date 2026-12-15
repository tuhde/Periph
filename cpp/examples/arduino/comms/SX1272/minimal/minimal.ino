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

    SX1272Minimal radio(connection, 868000000UL);                    // Construct and initialise the SX1272, (connection, frequency_hz=860e6–1020e6, pa_boost=true) → SX1272Minimal
                                                                     // SF7, 125 kHz, CR 4/5, CRC on, +17 dBm on PA_BOOST; check radio.valid() after construction

    uint8_t buf[255];
    size_t len = 0;
    const uint8_t msg[5] = { 'h', 'e', 'l', 'l', 'o' };

    while (true) {
        bool sent = radio.send(msg, sizeof(msg));                    // Send packet, (data, len=1–255) → bool
                                                                     // false on an invalid length or a TX timeout; STDBY → fill FIFO → TX → wait TxDone → STDBY
        bool got = radio.receive(buf, len, 2000);                    // Receive single packet, (buf[255], len, timeout_ms=2000) → bool
                                                                     // false on timeout or a payload CRC error; len = payload length
        snprintf(line, sizeof(line), "sent=%d received=%d len=%u\n", sent ? 1 : 0, got ? 1 : 0, (unsigned)len); Serial.print(line);
        delay(2000);
    }
}

void loop() {
}
