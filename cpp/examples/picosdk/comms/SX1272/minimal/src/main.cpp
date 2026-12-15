#include <stdio.h>
#include <string.h>
#include <math.h>
#include "pico/stdlib.h"
#include <hardware/spi.h>
#include "SPIConnectionPicoSDK.h"
#include "SX1272.h"

static const uint MOSI_PIN = 19;
static const uint MISO_PIN = 16;
static const uint SCLK_PIN = 18;
static const uint CS_PIN   = 5;

int main(void) {
    stdio_init_all();
    sleep_ms(2000);

    spi_init(spi0, 5000000);
    gpio_set_function(MOSI_PIN, GPIO_FUNC_SPI);
    gpio_set_function(MISO_PIN, GPIO_FUNC_SPI);
    gpio_set_function(SCLK_PIN, GPIO_FUNC_SPI);

    SPIConnectionPicoSDK connection(spi0, CS_PIN);                         // Create SPI connection, (spi0, cs_pin=5) → SPIConnectionPicoSDK
    SX1272Minimal radio(connection, 868000000UL);                    // Construct and initialise the SX1272, (connection, frequency_hz=860e6–1020e6, pa_boost=true) → SX1272Minimal
                                                                     // SF7, 125 kHz, CR 4/5, CRC on, +17 dBm on PA_BOOST; check radio.valid() after construction

    uint8_t buf[255];
    size_t len = 0;
    const uint8_t msg[5] = { 'h', 'e', 'l', 'l', 'o' };

    for (int i = 0; i < 3; i++) {
        bool sent = radio.send(msg, sizeof(msg));                    // Send packet, (data, len=1–255) → bool
                                                                     // false on an invalid length or a TX timeout; STDBY → fill FIFO → TX → wait TxDone → STDBY
        bool got = radio.receive(buf, len, 2000);                    // Receive single packet, (buf[255], len, timeout_ms=2000) → bool
                                                                     // false on timeout or a payload CRC error; len = payload length
        printf("sent=%d received=%d len=%u\n", sent ? 1 : 0, got ? 1 : 0, (unsigned)len);
        sleep_ms(2000);
    }
    return 0;
}
