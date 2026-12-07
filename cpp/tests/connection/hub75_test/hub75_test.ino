// HUB75 smoke test for ESP32 and ESP32-S3; no panel needed.
#include <Periph.h>

#if !defined(ARDUINO_ARCH_ESP32)
#error "HUB75 is supported on ESP32 and ESP32-S3 only"
#endif

typedef void (*Hub75Report)(const char* label, bool ok);
typedef uint64_t (*Hub75Clock)();  // microseconds

static int passed = 0;
static int failed = 0;

static void report(const char* label, bool ok) {
    Serial.print(ok ? "PASS " : "FAIL ");
    Serial.println(label);
    if (ok) passed++;
    else failed++;
}

static uint64_t nowUs() { return micros(); }

// Same checks as cpp/tests/connection/hub75_smoke.h, inlined: the Arduino test
// runner copies each sketch on its own, so a relative include would not resolve.
template <typename Conn>
void hub75Smoke(const HUB75Pins& pins, Hub75Report report, Hub75Clock nowUs) {
    HUB75PanelConfig config;  // one 64x32 panel
    {
        Conn conn(pins);
        report("start", conn.start(config) && conn.valid());

        uint8_t* frame = (uint8_t*)malloc(conn.frameBytes());
        report("frame_buffer", frame != nullptr);
        if (!frame) return;
        for (size_t i = 0; i < conn.frameBytes(); i++) frame[i] = (uint8_t)(i % 256);
        conn.writeFrame(frame, conn.frameBytes());
        report("write_frame", conn.ok());
        conn.waitFrame();
        report("wait_frame", conn.ok());

        // Swapping right after a swap takes one whole refresh.
        conn.clear();
        conn.waitFrame();
        const uint64_t begin = nowUs();
        for (int i = 0; i < 20; i++) {
            conn.clear();
            conn.waitFrame();
        }
        const float measured = 20e6f / (float)(nowUs() - begin);
        const float expected = conn.refreshHz();
        report("refresh_rate_within_10_percent",
               measured > 0.9f * expected && measured < 1.1f * expected);

        conn.writeFrame(frame, conn.frameBytes() - 1);
        report("wrong_size_rejected", !conn.ok());
        conn.setBrightness(32);
        conn.setBrightness(255);
        report("set_brightness", conn.ok());
        conn.disable();
        conn.writeFrame(frame, conn.frameBytes());
        conn.enable();
        report("disable_enable", conn.ok());
        uint8_t byte;
        conn.read(&byte, 1);
        report("read_unsupported", !conn.ok());
        conn.close();
        conn.writeFrame(frame, conn.frameBytes());
        report("closed_rejects_write", !conn.ok());
        free(frame);
    }
    // close() must have released pins, peripherals and memory.
    for (int i = 0; i < 3; i++) {
        Conn again(pins);
        report("restart", again.start(config));
    }
    {
        Conn bad(pins);
        HUB75PanelConfig invalid;
        invalid.height = 48;
        report("invalid_config_rejected", !bad.start(invalid) && !bad.valid());
    }
}

void setup() {
    Serial.begin(115200);
    delay(2000);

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

    hub75Smoke<HUB75ConnectionArduino>(pins, report, nowUs);

    Serial.print("===DONE: ");
    Serial.print(passed);
    Serial.print(" passed, ");
    Serial.print(failed);
    Serial.println(" failed===");
}

void loop() {}
