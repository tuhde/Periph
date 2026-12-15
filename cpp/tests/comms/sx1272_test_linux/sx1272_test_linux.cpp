#include <cstdio>
#include <cstring>
#include <cmath>
#include <time.h>
#include <unistd.h>
#include "SPIConnectionLinux.h"
#include "SX1272.h"

#ifndef TEST_SPI_BUS
#define TEST_SPI_BUS 0
#endif
#ifndef TEST_SPI_DEVICE
#define TEST_SPI_DEVICE 0
#endif

static int passed = 0;
static int failed = 0;

static void check_true(const char* label, bool condition) {
    if (condition) { printf("PASS %s\n", label); passed++; }
    else           { printf("FAIL %s\n", label); failed++; }
}

int main() {
    SPIConnectionLinux connection(TEST_SPI_BUS, TEST_SPI_DEVICE, 0, 5000000); // Create SPI connection, (bus=0, device=0, mode=0, max_speed_hz=5e6) → SPIConnectionLinux
    SX1272Full radio(connection, 868000000UL, true, nullptr);        // Construct and initialise the SX1272, (connection, frequency_hz=860e6–1020e6, pa_boost=true, reset_pin=nullptr) → SX1272Full
                                                                     // without a reset pin the driver waits 10 ms for the power-on reset

    uint8_t buf[255];
    size_t len = 0;
    check_true("init_valid", radio.valid());                         // Construction check, () → bool
    check_true("version", radio.version() == 0x22);                  // Read silicon revision, () → uint8_t
    check_true("configure_sf7", radio.configure(7, 125, 5));         // Configure LoRa modem, (sf, bandwidth_khz, coding_rate, crc=true, implicit_length=0) → bool
    check_true("set_frequency", radio.set_frequency(868500000UL));   // Change carrier frequency, (frequency_hz) → bool
    check_true("set_frequency_range", !radio.set_frequency(100000000UL));
    radio.standby();                                                 // Enter STANDBY mode, () → void
    const uint8_t msg[7] = { 't', 'e', 's', 't', '1', '2', '3' };
    check_true("send_completes", radio.send(msg, sizeof(msg)));      // Send packet, (data, len) → bool
    radio.channel_active();                                          // Channel activity detection, () → bool
    check_true("cad_completes", !radio.timed_out());
    check_true("receive_times_out", !radio.receive(buf, len, 100));  // Receive single packet, (buf, len, timeout_ms) → bool
    radio.sleep();                                                   // Enter SLEEP mode, () → void
    radio.standby();
    check_true("version_after_wake", radio.version() == 0x22);

    printf("===DONE: %d passed, %d failed===\n", passed, failed);
    return failed == 0 ? 0 : 1;
}
