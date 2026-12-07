// Interactive HUB75 bring-up for a 64x64 panel on a Pico / Pico 2.
//
// Starts at 1/32 scan (A-E, frame 64x64). Key 'k' switches to 1/16 scan (A-D) for
// panels without E: the frame is then 128x32 in electrical coordinates, and how
// it lands depends on the panel; key 'x' lights single pixels to find that out.
//
// Wiring (GPIO -> connector): GP0-GP5 R1 G1 B1 R2 G2 B2, GP6-GP9 A B C D
// (GP10 E, not connected at 1/16 scan), GP11 CLK, GP12 LAT, GP13 OE, and ground. The panel needs its own 5 V supply.
//
// Build:  cmake -B build -DPICO_BOARD=pico2 && cmake --build build
// Flash:  picotool load -f -x build/hub75_bringup_picosdk.uf2
// Use:    open the USB serial port and press h for the key list.
//
// Key 'a' is the logic analyser mode (2 MHz, 50 Hz minimum refresh, fixed image);
// check a capture with sigrok/tests/hub75/compare_capture.py. A connected panel
// shows the image at full brightness.
#include <stdio.h>
#include <stdlib.h>
#include <pico/stdlib.h>
#include "HUB75ConnectionPicoSDK.h"

static const uint32_t kClocks[] = {2000000, 5000000, 10000000, 15000000, 20000000, 25000000};
static const uint32_t kBlanking[] = {400, 1000, 2000, 4000};
// FM6126A start-up words as used by common open-source libraries.
static const HUB75DriverInit kFm6126a[] = {{0x7FFF, 11}, {0x0040, 12}};

struct Settings {
    bool analyser = false;
    int clock = 2;      // index into kClocks
    int blanking = 0;   // index into kBlanking
    uint8_t brightness = 64;
    bool dither = false;
    bool gamma = true;
    bool invertClk = false;
    bool fm6126a = false;
    bool enabled = true;
    char pattern = '1';
    int scan = 32;      // 32: E on GP10; 16: no E line
    int probeX = 0;     // electrical position lit by pattern 'x'
    int probeY = 0;
};

static Settings settings;
static HUB75ConnectionPicoSDK* connection = nullptr;
static uint8_t frame[64 * 64 * 3];
// Electrical frame size; both layouts of a 64x64 panel hold the same pixel count.
static int width = 64;
static int height = 64;

static void pixel(int x, int y, int r, int g, int b) {
    uint8_t* p = &frame[(y * width + x) * 3];
    p[0] = (uint8_t)r;
    p[1] = (uint8_t)g;
    p[2] = (uint8_t)b;
}

// Must match expected() in sigrok/tests/hub75/compare_capture.py.
static void analyserImage() {
    for (int y = 0; y < height; y++)
        for (int x = 0; x < width; x++)
            pixel(x, y, (4 * x + 9 * y) % 256, (7 * x + 4 * y + 85) % 256,
                  (11 * x + 13 * y + 170) % 256);
}

static void draw(char pattern, int step) {
    for (int y = 0; y < height; y++) {
        for (int x = 0; x < width; x++) {
            int r = 0, g = 0, b = 0;
            switch (pattern) {
            case '1':  // orientation: white border, red/green/blue corners, diagonal
                if (x == 0 || y == 0 || x == width - 1 || y == height - 1) r = g = b = 255;
                else if (x < 8 && y < 8) r = 255;                       // top left
                else if (x >= width - 8 && y < 8) g = 255;              // top right
                else if (x < 8 && y >= height - 8) b = 255;             // bottom left
                else if (x == y) r = g = 255;                           // yellow diagonal
                break;
            case '2': r = 255; break;
            case '3': g = 255; break;
            case '4': b = 255; break;
            case '5': r = g = b = 255; break;
            case '6': {  // eight colour bars: white, yellow, cyan, green, magenta, red, blue, black
                const int bar = 7 - x * 8 / width;
                g = (bar & 4) ? 255 : 0;
                r = (bar & 2) ? 255 : 0;
                b = (bar & 1) ? 255 : 0;
                break;
            }
            case '7':    // ramps over the full range: red, green, blue, grey bands
            case '8': {  // dark ramps 0..31, to compare dithering
                const int value = pattern == '7' ? x * 255 / (width - 1) : x * 31 / (width - 1);
                const int band = y * 4 / height;
                if (band == 0 || band == 3) r = value;
                if (band == 1 || band == 3) g = value;
                if (band == 2 || band == 3) b = value;
                break;
            }
            case '9':  // ghosting: single lit lines on black, one pixel wide
                if (y % 8 == 0) r = g = b = 255;
                else if (x % 16 == 0) g = 255;
                break;
            case 'm':  // moving bar and line, to check tear-free swapping
                if (x == step % width) r = g = b = 255;
                if (y == step % height) r = 255;
                break;
            case 'x':  // probe: one white pixel followed by three red ones
                if (y == settings.probeY && x >= settings.probeX && x < settings.probeX + 4) {
                    r = 255;
                    if (x == settings.probeX) g = b = 255;
                }
                break;
            default:
                break;
            }
            pixel(x, y, r, g, b);
        }
    }
}

static void show(int step = 0) {
    if (!connection) return;
    if (settings.analyser) analyserImage();
    else draw(settings.pattern, step);
    connection->writeFrame(frame, connection->frameBytes());
}

static void status() {
    if (!connection) return;
    connection->waitFrame();
    // Swapping right after a swap takes one whole refresh; black needs hardly any
    // conversion time, so the panel blinks briefly.
    const bool measure = settings.enabled;
    float measured = 0;
    if (measure) {
        connection->clear();
        connection->waitFrame();
        const uint64_t begin = time_us_64();
        for (int i = 0; i < 20; i++) {
            connection->clear();
            connection->waitFrame();
        }
        measured = 20e6f / (float)(time_us_64() - begin);
        show();
    }
    printf("%s, 1/%d scan, frame %dx%d, pattern %c, clock %lu Hz, refresh %.1f Hz (measured %.1f Hz), base %lu\n",
           settings.analyser ? "analyser" : "panel", settings.scan, width, height, settings.pattern,
           (unsigned long)connection->clockHz(), connection->refreshHz(), measured,
           (unsigned long)connection->timing().base);
    printf("brightness %u, blanking %lu ns, dither %s, gamma %s, invert_clk %s, FM6126A init %s, "
           "%s\n",
           settings.brightness, (unsigned long)kBlanking[settings.blanking],
           settings.dither ? "on" : "off", settings.gamma ? "2.2" : "1.0",
           settings.invertClk ? "on" : "off", settings.fm6126a ? "on" : "off",
           settings.enabled ? "enabled" : "disabled");
}

static void restart() {
    delete connection;
    HUB75Pins pins;
    pins.r1 = 0; pins.g1 = 1; pins.b1 = 2; pins.r2 = 3; pins.g2 = 4; pins.b2 = 5;
    pins.a = 6; pins.b = 7; pins.c = 8; pins.d = 9;
    if (settings.scan == 32) pins.e = 10;
    pins.clk = 11; pins.lat = 12; pins.oe = 13;

    HUB75PanelConfig config;
    config.height = 64;
    config.scan = (uint8_t)settings.scan;
    config.brightness = settings.analyser ? 255 : settings.brightness;
    config.blankingNs = kBlanking[settings.blanking];
    config.invertClk = settings.invertClk;
    if (settings.analyser) {
        config.gamma = 1.0f;     // level = input value
        config.minRefreshHz = 50;  // longer on-times, easier to sample
    } else {
        config.gamma = settings.gamma ? 2.2f : 1.0f;
        config.dither = settings.dither ? HUB75Dither::kOrdered : HUB75Dither::kNone;
    }
    if (settings.fm6126a) {
        config.driverInit = kFm6126a;
        config.driverInitCount = 2;
    }
    connection = new HUB75ConnectionPicoSDK(
        pins, kClocks[settings.analyser ? 0 : settings.clock]);
    if (!connection->start(config)) {
        printf("start failed\n");
        delete connection;
        connection = nullptr;
        return;
    }
    width = (int)connection->columns();
    height = (int)connection->rows();
    settings.probeX %= width;
    settings.probeY %= height;
    settings.enabled = true;
    show();
    status();
}

static void help() {
    printf("patterns: 1 orientation, 2 red, 3 green, 4 blue, 5 white, 6 bars, 7 ramps,\n"
           "          8 dark ramps, 9 lines (ghosting), m moving, 0 black\n"
           "settings: + - brightness, c clock, b blanking, d dither, g gamma, i invert CLK,\n"
           "          f FM6126A init, t disable/enable\n"
           "probe:    x show, j l column -1 +1, J L column -16 +16, u n row -1 +1\n"
           "modes:    a logic analyser, p panel, k scan 1/16 or 1/32, s status, h help\n");
}

int main(void) {
    stdio_init_all();
    while (!stdio_usb_connected()) sleep_ms(100);
    sleep_ms(500);
    help();
    restart();

    int step = 0;
    while (true) {
        const int key = getchar_timeout_us(20000);
        if (key == PICO_ERROR_TIMEOUT) {
            if (!settings.analyser && settings.pattern == 'm') show(step++);
            continue;
        }
        if ((key >= '0' && key <= '9') || key == 'm' || key == 'x') {
            settings.pattern = (char)key;
            if (settings.analyser) {
                settings.analyser = false;
                restart();
            } else {
                show();
                printf("pattern %c\n", key);
            }
            continue;
        }
        switch (key) {
        case '+':
        case '-': {
            const int level = settings.brightness + (key == '+' ? 16 : -16);
            settings.brightness = (uint8_t)(level < 0 ? 0 : level > 255 ? 255 : level);
            if (connection && !settings.analyser) connection->setBrightness(settings.brightness);
            printf("brightness %u\n", settings.brightness);
            break;
        }
        case 'c': settings.clock = (settings.clock + 1) % 6; restart(); break;
        case 'b': settings.blanking = (settings.blanking + 1) % 4; restart(); break;
        case 'd': settings.dither = !settings.dither; restart(); break;
        case 'g': settings.gamma = !settings.gamma; restart(); break;
        case 'i': settings.invertClk = !settings.invertClk; restart(); break;
        case 'f': settings.fm6126a = !settings.fm6126a; restart(); break;
        case 't':
            if (!connection) break;
            settings.enabled = !settings.enabled;
            if (settings.enabled) connection->enable();
            else connection->disable();
            printf("%s\n", settings.enabled ? "enabled" : "disabled");
            break;
        case 'j':
        case 'l':
        case 'J':
        case 'L':
        case 'u':
        case 'n': {
            const int dx = key == 'j' ? -1 : key == 'l' ? 1 : key == 'J' ? -16 : key == 'L' ? 16 : 0;
            const int dy = key == 'u' ? -1 : key == 'n' ? 1 : 0;
            settings.probeX = (settings.probeX + dx + width) % width;
            settings.probeY = (settings.probeY + dy + height) % height;
            show();
            printf("probe x %d y %d\n", settings.probeX, settings.probeY);
            break;
        }
        case 'k': settings.scan = settings.scan == 16 ? 32 : 16; restart(); break;
        case 'a': settings.analyser = true; restart(); break;
        case 'p': settings.analyser = false; restart(); break;
        case 's': status(); break;
        case 'h': help(); break;
        default: break;
        }
    }
}
