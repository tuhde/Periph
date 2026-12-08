// HUB75 panel driver smoke test for ESP32 and ESP32-S3; no panel needed.
#include <Periph.h>

#if !defined(ARDUINO_ARCH_ESP32)
#error "HUB75 is supported on ESP32 and ESP32-S3 only"
#endif

static HUB75Pins wiring() {
    HUB75Pins pins;
#if CONFIG_IDF_TARGET_ESP32S3
    pins.r1 = 4;  pins.g1 = 5;  pins.b1 = 6;  pins.r2 = 7;  pins.g2 = 15; pins.b2 = 16;
    pins.a = 18;  pins.b = 8;   pins.c = 3;   pins.d = 42;  pins.e = 17;
    pins.clk = 41; pins.lat = 40; pins.oe = 2;
#else
    pins.r1 = 25; pins.g1 = 26; pins.b1 = 27; pins.r2 = 14; pins.g2 = 12; pins.b2 = 13;
    pins.a = 23;  pins.b = 19;  pins.c = 5;   pins.d = 17;  pins.e = 18;
    pins.clk = 16; pins.lat = 4; pins.oe = 15;
#endif
    return pins;
}

static int passed = 0;
static int failed = 0;

static void report(const char* label, bool ok) {
    Serial.print(ok ? "PASS " : "FAIL ");
    Serial.println(label);
    if (ok) passed++;
    else failed++;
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
        delay(2000);  // keep refreshing long enough for a logic analyser capture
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

void setup() {
    Serial.begin(115200);
    delay(2000);

    hub75PanelSmoke<HUB75ConnectionArduino>();

    Serial.print("===DONE: ");
    Serial.print(passed);
    Serial.print(" passed, ");
    Serial.print(failed);
    Serial.println(" failed===");
}

void loop() {}
