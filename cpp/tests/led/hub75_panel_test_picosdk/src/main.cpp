#include <stdio.h>
#include <pico/stdlib.h>
#include "HUB75ConnectionPicoSDK.h"
#include "HUB75Panel.h"

static HUB75Pins wiring() {
    HUB75Pins pins;
    // R1..B2 on GP0-5, A-E on GP6-10, CLK GP11, LAT GP12, OE GP13.
    pins.r1 = 0; pins.g1 = 1; pins.b1 = 2; pins.r2 = 3; pins.g2 = 4; pins.b2 = 5;
    pins.a = 6; pins.b = 7; pins.c = 8; pins.d = 9; pins.e = 10;
    pins.clk = 11; pins.lat = 12; pins.oe = 13;
    return pins;
}

static int passed = 0;
static int failed = 0;

static void report(const char* label, bool ok) {
    if (ok) { printf("PASS %s\n", label); passed++; }
    else    { printf("FAIL %s\n", label); failed++; }
}

// Hardware smoke test of the panel driver; no panel needed.
template <typename Conn>
static void hub75PanelSmoke() {
    {
        Conn connection(wiring());
        HUB75PanelConfig settings;
        settings.brightness = 32;
        HUB75PanelFull panel(connection, 64, 32, HUB75Arrangement(), settings);
        report("init", panel.valid() && panel.ok());
        report("canvas_size", panel.width() == 64 && panel.height() == 32);
        panel.fill(0, 0, 64);
        report("fill", panel.ok());
        for (int x = 0; x < 64; x++) panel.setPixel(x, x % 32, 255, 255, 255);
        panel.fillRect(40, 2, 8, 8, 255, 0, 0);
        static const uint8_t image[12] = {0, 255, 0, 0, 255, 0, 0, 255, 0, 0, 255, 0};
        report("blit", panel.blit(2, 20, 2, 2, image, sizeof(image)));
        panel.scroll(1, 1);
        report("get_pixel", panel.getPixel(1, 1).g == 255);
        panel.show();
        panel.waitFrame();
        report("show_wait_frame", panel.ok());
        sleep_ms(2000);  // keep refreshing long enough for a logic analyser capture
        panel.setBrightness(255);
        report("set_brightness", panel.ok() && connection.brightness() == 255);
        report("blit_wrong_length", !panel.blit(0, 0, 2, 2, image, 11) && !panel.ok());
        panel.off();
        panel.close();
        panel.show();
        report("closed_rejects_show", !panel.ok());
    }
    {
        Conn connection(wiring());
        HUB75PanelMinimal panel(connection);
        panel.fill(8, 8, 8);
        panel.off();
        report("minimal", panel.valid() && panel.ok());
    }
}

int main(void) {
    stdio_init_all();
    sleep_ms(2000);
    hub75PanelSmoke<HUB75ConnectionPicoSDK>();
    printf("===DONE: %d passed, %d failed===\n", passed, failed);
    return failed == 0 ? 0 : 1;
}
