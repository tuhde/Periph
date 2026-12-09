#ifndef TEST_SPI_BUS
#define TEST_SPI_BUS 0
#endif
#ifndef TEST_SPI_DEVICE
#define TEST_SPI_DEVICE 0
#endif
#ifndef TEST_DC
#define TEST_DC 25
#endif
#ifndef TEST_RES
#define TEST_RES 24
#endif
#ifndef TEST_BUSY
#define TEST_BUSY 23
#endif

#include <cstdio>
#include <cstdlib>
#include "DisplayConnectionLinux.h"
#include "OutputPinLinux.h"
#include "InputPinLinux.h"
#include "IL0376F.h"
#include "../il0376f_smoke.h"

static int passed = 0;
static int failed = 0;

static void report(const char* label, bool ok) {
    if (ok) { std::printf("PASS %s\n", label); passed++; }
    else    { std::printf("FAIL %s\n", label); failed++; }
}

// The chip has no OTP waveform: kWaveform must be the module vendor's eight 15-byte LUTs (0x20..0x27).
// This all-zero placeholder drives nothing; replace it before expecting a picture.
static const uint8_t kWaveform[120] = {0};
static uint8_t bwBuffer[15000];

int main() {
    const char* chip_path = getenv("GPIO_CHIP");
    if (!chip_path) chip_path = "/dev/gpiochip0";

    OutputPinLinux dc(chip_path, TEST_DC);
    OutputPinLinux res(chip_path, TEST_RES, true);
    InputPinLinux  busy(chip_path, TEST_BUSY);

    DisplayConnectionLinux connection(TEST_SPI_BUS, TEST_SPI_DEVICE, &dc, &res, &busy);
    IL0376FFull<DisplayConnectionLinux> chip(connection, kWaveform, bwBuffer);
    il0376fChecks(chip, report);

    std::printf("===DONE: %d passed, %d failed===\n", passed, failed);
    return failed == 0 ? 0 : 1;
}
