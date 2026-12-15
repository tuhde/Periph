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

int main() {
    SPIConnectionLinux connection(TEST_SPI_BUS, TEST_SPI_DEVICE, 0, 5000000); // Create SPI connection, (bus=0, device=0, mode=0, max_speed_hz=5e6) → SPIConnectionLinux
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
        usleep(2000 * 1000);
    }
    return 0;
}
