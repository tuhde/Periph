#include <stdio.h>
#include <pico/stdlib.h>
#include "HUB75ConnectionPicoSDK.h"
#include "hub75_smoke.h"

static int passed = 0;
static int failed = 0;

static void report(const char* label, bool ok) {
    if (ok) { printf("PASS %s\n", label); passed++; }
    else    { printf("FAIL %s\n", label); failed++; }
}

static uint64_t nowUs() { return time_us_64(); }

int main(void) {
    stdio_init_all();
    sleep_ms(2000);

    // R1..B2 on GP0-5, A-D on GP6-9, CLK GP11, LAT GP12, OE GP13.
    HUB75Pins pins;
    pins.r1 = 0; pins.g1 = 1; pins.b1 = 2; pins.r2 = 3; pins.g2 = 4; pins.b2 = 5;
    pins.a = 6; pins.b = 7; pins.c = 8; pins.d = 9;
    pins.clk = 11; pins.lat = 12; pins.oe = 13;

    hub75Smoke<HUB75ConnectionPicoSDK>(pins, report, nowUs);

    printf("===DONE: %d passed, %d failed===\n", passed, failed);
    return failed == 0 ? 0 : 1;
}
