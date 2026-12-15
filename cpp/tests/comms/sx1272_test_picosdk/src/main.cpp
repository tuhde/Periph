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

static int passed = 0, failed = 0;
static void check_true(bool cond, const char *label) {
    if (cond) { printf("PASS %s\n", label); passed++; }
    else       { printf("FAIL %s\n", label); failed++; }
}

int main(void) {
    stdio_init_all();
    sleep_ms(2000);

    spi_init(spi0, 5000000);
    gpio_set_function(MOSI_PIN, GPIO_FUNC_SPI);
    gpio_set_function(MISO_PIN, GPIO_FUNC_SPI);
    gpio_set_function(SCLK_PIN, GPIO_FUNC_SPI);

    SPIConnectionPicoSDK connection(spi0, CS_PIN);                         // Create SPI connection, (spi0, cs_pin=5) → SPIConnectionPicoSDK
    SX1272Full radio(connection, 868000000UL, true, nullptr);        // Construct and initialise the SX1272, (connection, frequency_hz=860e6–1020e6, pa_boost=true, reset_pin=nullptr) → SX1272Full
                                                                     // without a reset pin the driver waits 10 ms for the power-on reset

    uint8_t buf[255];
    size_t len = 0;
    check_true(radio.valid(), "init_valid");                         // Construction check, () → bool
    check_true(radio.version() == 0x22, "version");                  // Read silicon revision, () → uint8_t
    check_true(radio.configure(7, 125, 5), "configure_sf7");         // Configure LoRa modem, (sf, bandwidth_khz, coding_rate, crc=true, implicit_length=0) → bool
    check_true(radio.set_frequency(868500000UL), "set_frequency");   // Change carrier frequency, (frequency_hz) → bool
    check_true(!radio.set_frequency(100000000UL), "set_frequency_range");
    radio.standby();                                                 // Enter STANDBY mode, () → void
    const uint8_t msg[7] = { 't', 'e', 's', 't', '1', '2', '3' };
    check_true(radio.send(msg, sizeof(msg)), "send_completes");      // Send packet, (data, len) → bool
    radio.channel_active();                                          // Channel activity detection, () → bool
    check_true(!radio.timed_out(), "cad_completes");
    check_true(!radio.receive(buf, len, 100), "receive_times_out");  // Receive single packet, (buf, len, timeout_ms) → bool
    radio.sleep();                                                   // Enter SLEEP mode, () → void
    radio.standby();
    check_true(radio.version() == 0x22, "version_after_wake");

    printf("===DONE: %d passed, %d failed===\n", passed, failed);
    while (1) sleep_ms(1000);
    return 0;
}
