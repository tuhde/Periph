#include <stdio.h>
#include <esp_timer.h>
#include <freertos/FreeRTOS.h>
#include <freertos/task.h>
#include "HUB75ConnectionESPIDF.h"
#include "hub75_smoke.h"

static int passed = 0;
static int failed = 0;

static void report(const char* label, bool ok) {
    if (ok) { printf("PASS %s\n", label); passed++; }
    else    { printf("FAIL %s\n", label); failed++; }
}

static uint64_t nowUs() { return (uint64_t)esp_timer_get_time(); }

extern "C" void app_main(void) {
    vTaskDelay(pdMS_TO_TICKS(2000));

    HUB75Pins pins;
#if CONFIG_IDF_TARGET_ESP32S3
    pins.r1 = 4;  pins.g1 = 5;  pins.b1 = 6;  pins.r2 = 7;  pins.g2 = 15; pins.b2 = 16;
    pins.a = 18;  pins.b = 8;   pins.c = 3;   pins.d = 42;
    pins.clk = 41; pins.lat = 40; pins.oe = 2;
#else
    pins.r1 = 25; pins.g1 = 26; pins.b1 = 27; pins.r2 = 14; pins.g2 = 12; pins.b2 = 13;
    pins.a = 23;  pins.b = 19;  pins.c = 5;   pins.d = 17;
    pins.clk = 16; pins.lat = 4; pins.oe = 15;
#endif

    hub75Smoke<HUB75ConnectionESPIDF>(pins, report, nowUs);

    printf("===DONE: %d passed, %d failed===\n", passed, failed);
}
