#include <stdio.h>
#include <string.h>
#include <vector>
#include "HUB75ConnectionMock.h"

static int passed = 0, failed = 0;

static void check_true(bool cond, const char* label) {
    if (cond) { printf("PASS %s\n", label); passed++; }
    else      { printf("FAIL %s\n", label); failed++; }
}

static void check_eq(long long got, long long want, const char* label) {
    if (got == want) { printf("PASS %s\n", label); passed++; }
    else { printf("FAIL %s: got %lld, want %lld\n", label, got, want); failed++; }
}

static void timing_reference_values() {
    struct Ref { uint32_t columns, scan, clock, sepBase, sepHz, strBase, strHz; };
    const Ref refs[] = {
        {64, 16, 10000000, 24, 101, 15, 150},
        {64, 16, 20000000, 48, 102, 28, 153},
        {256, 16, 20000000, 47, 100, 31, 144},
        {64, 32, 10000000, 11, 106, 7, 144},
        {256, 32, 20000000, 21, 103, 15, 128},
    };
    for (const Ref& r : refs) {
        char label[80];
        HUB75Timing s = hub75Timing(HUB75OeMode::kSeparate, r.columns, r.scan, 8, r.clock, 100, 400);
        snprintf(label, sizeof(label), "separate base %ux%u @%u", r.columns, r.scan, r.clock);
        check_eq(s.base, r.sepBase, label);
        check_eq((r.clock + s.framePeriod / 2) / s.framePeriod, r.sepHz, "separate refresh");
        HUB75Timing t = hub75Timing(HUB75OeMode::kStream, r.columns, r.scan, 8, r.clock, 100, 400);
        snprintf(label, sizeof(label), "stream base %ux%u @%u", r.columns, r.scan, r.clock);
        check_eq(t.base, r.strBase, label);
        check_eq((r.clock + t.framePeriod / 2) / t.framePeriod, r.strHz, "stream refresh");
    }
    check_true(!hub75Timing(HUB75OeMode::kSeparate, 64, 16, 8, 100000, 100, 400).valid,
               "separate: too slow is invalid");
    check_true(!hub75Timing(HUB75OeMode::kStream, 64, 16, 8, 100000, 100, 400).valid,
               "stream: too slow is invalid");
    check_eq(hub75OnTime(24, 255), 24, "full brightness keeps the on-time");
    check_eq(hub75OnTime(24, 128), 12, "half brightness");
    check_eq(hub75OnTime(1, 127), 0, "low planes round to zero");
    check_eq(hub75OnTime(1, 128), 1, "on-time rounds half up");
}

// Replays two frames of the stream buffer and measures how long each
// (row, plane) buffer is lit and on which row address.
static void stream_weights(uint32_t columns, uint32_t scan, uint8_t depth, uint32_t clock,
                           uint8_t brightness, uint32_t swapMask) {
    HUB75Timing t = hub75Timing(HUB75OeMode::kStream, columns, scan, depth, clock, 100, 400);
    std::vector<uint16_t> buffer((size_t)scan * depth * columns, 0x2A);
    hub75StreamControl(buffer.data(), columns, scan, depth, t, brightness, swapMask);
    std::vector<uint32_t> lit((size_t)scan * depth, 0);
    bool rowsRight = true, kept = true, latchRight = true, blankRight = true;
    int latched = -1;
    uint32_t dark = 0;
    uint64_t period = 0;
    for (int frame = 0; frame < 2; frame++) {
        for (uint32_t row = 0; row < scan; row++) {
            for (uint8_t p = 0; p < depth; p++) {
                const uint32_t reps = p > t.k ? 1u << (p - t.k) : 1u;
                for (uint32_t rep = 0; rep < reps; rep++) {
                    for (uint32_t x = 0; x < columns; x++) {
                        const uint16_t word = buffer[((size_t)row * depth + p) * columns + (x ^ swapMask)];
                        if (frame) period++;
                        kept = kept && (word & 0x3F) == 0x2A;
                        latchRight = latchRight && (((word >> 6) & 1) == (x == columns - 1));
                        if (!(word & 0x80)) {
                            if (frame && latched >= 0) {
                                lit[latched]++;
                                rowsRight = rowsRight && (uint32_t)((word >> 8) & 31) == (uint32_t)latched / depth;
                                if (dark) blankRight = blankRight && dark >= t.blanking;
                            }
                            dark = 0;
                        } else {
                            dark++;
                        }
                    }
                    latched = (int)(row * depth + p);
                }
            }
        }
    }
    bool weights = true;
    for (uint32_t row = 0; row < scan; row++) {
        for (uint8_t p = 0; p < depth; p++) {
            const uint32_t reps = p > t.k ? 1u << (p - t.k) : 1u;
            const uint8_t window = p > t.k ? t.k : p;
            weights = weights && lit[row * depth + p] == reps * hub75OnTime(t.base << window, brightness);
            if (brightness == 255) weights = weights && lit[row * depth + p] == (t.base << p);
        }
    }
    check_true(weights, "stream: every plane has its binary weight");
    check_true(rowsRight, "stream: lit words carry the row of the latched data");
    check_true(kept, "stream: data bits preserved");
    check_true(latchRight, "stream: LAT on the last word only");
    check_true(blankRight, "stream: blanking between windows");
    check_eq((long long)period, (long long)t.framePeriod, "stream: frame period matches the formula");
}

static HUB75PanelConfig config_for(uint16_t width, uint16_t height) {
    HUB75PanelConfig c;
    c.width = width;
    c.height = height;
    return c;
}

// Counts the pixels per level in one uniform 4x4 cell.
static void check_cell(uint8_t depth, uint8_t value, HUB75Dither dither, float gain,
                       uint16_t low, int lowCount, const char* label) {
    HUB75ConnectionMock conn;
    HUB75PanelConfig c = config_for(64, 32);
    c.bitDepth = depth;
    c.dither = dither;
    c.gain = gain;
    c.minRefreshHz = 50;
    conn.start(c);
    std::vector<uint8_t> frame(conn.frameBytes(), value);
    conn.writeFrame(frame.data(), frame.size());
    int atLow = 0, atHigh = 0;
    for (uint32_t y = 0; y < 4; y++) {
        for (uint32_t x = 0; x < 4; x++) {
            const uint16_t level = conn.level(x, y, 0);
            if (level == low) atLow++;
            else if (level == low + 1) atHigh++;
            if (conn.level(x, y, 1) != level || conn.level(x, y + 16, 2) != level) atLow = -100;
        }
    }
    check_true(atLow == lowCount && atHigh == 16 - lowCount, label);
}

static void conversion_vectors() {
    check_eq(hub75TableValue(8, 1.0f, 2.2f, 10), 7, "table D=8 v=10");
    check_eq(hub75TableValue(8, 1.0f, 2.2f, 15), 16, "table D=8 v=15");
    check_eq(hub75TableValue(8, 1.0f, 2.2f, 64), 390, "table D=8 v=64");
    check_eq(hub75TableValue(8, 1.0f, 2.2f, 255), 8160, "table D=8 v=255");
    check_eq(hub75TableValue(6, 1.0f, 2.2f, 128), 443, "table D=6 v=128");
    check_eq(hub75TableValue(8, 0.5f, 2.2f, 128), 896, "table gain 0.5 v=128");
    check_eq(hub75TableValue(8, 0.5f, 2.2f, 255), 4080, "table gain 0.5 v=255");

    check_cell(8, 10, HUB75Dither::kNone, 1.0f, 0, 16, "none D=8 v=10");
    check_cell(8, 10, HUB75Dither::kOrdered, 1.0f, 0, 12, "ordered D=8 v=10");
    check_cell(8, 15, HUB75Dither::kNone, 1.0f, 1, 16, "none D=8 v=15");
    check_cell(8, 15, HUB75Dither::kOrdered, 1.0f, 0, 8, "ordered D=8 v=15");
    check_cell(8, 64, HUB75Dither::kNone, 1.0f, 12, 16, "none D=8 v=64");
    check_cell(8, 64, HUB75Dither::kOrdered, 1.0f, 12, 13, "ordered D=8 v=64");
    check_cell(8, 255, HUB75Dither::kNone, 1.0f, 255, 16, "none D=8 v=255");
    check_cell(8, 255, HUB75Dither::kOrdered, 1.0f, 255, 16, "ordered D=8 v=255");
    check_cell(6, 128, HUB75Dither::kNone, 1.0f, 14, 16, "none D=6 v=128");
    check_cell(6, 128, HUB75Dither::kOrdered, 1.0f, 13, 2, "ordered D=6 v=128");
    check_cell(8, 128, HUB75Dither::kNone, 0.5f, 28, 16, "none gain 0.5 v=128");
    check_cell(8, 128, HUB75Dither::kOrdered, 0.5f, 28, 16, "ordered gain 0.5 v=128");
    check_cell(8, 255, HUB75Dither::kNone, 0.5f, 128, 16, "none gain 0.5 v=255");
    check_cell(8, 255, HUB75Dither::kOrdered, 0.5f, 127, 8, "ordered gain 0.5 v=255");

    // Black ranges of the spec's table.
    int lastBlack8 = 0, lastBlack6 = 0;
    for (int v = 0; v < 256; v++) {
        if (hub75Quantise(hub75TableValue(8, 1, 2.2f, (uint8_t)v), HUB75Dither::kNone, 0, 0) == 0) lastBlack8 = v;
        if (hub75Quantise(hub75TableValue(6, 1, 2.2f, (uint8_t)v), HUB75Dither::kNone, 0, 0) == 0) lastBlack6 = v;
    }
    check_eq(lastBlack8, 14, "none D=8 black range");
    check_eq(lastBlack6, 27, "none D=6 black range");
}

static void geometry_and_panels() {
    // Chain of 3: position 0 (wired to the controller) is shifted last.
    HUB75ConnectionMock conn;
    HUB75PanelConfig c = config_for(32, 16);
    c.chain = 3;
    c.gamma = 1.0f;
    HUB75Correction corr[3];
    corr[0].hasGain = true;
    corr[0].gain = HUB75Rgb(0.5f, 1.0f, 1.0f);
    corr[2].hasGamma = true;
    corr[2].gamma = 2.0f;
    c.panelCorrection = corr;
    c.panelCorrectionCount = 3;
    check_true(conn.start(c), "chain start");
    check_eq(conn.columns(), 96, "columns of a chain");
    check_eq(conn.rows(), 16, "rows");
    std::vector<uint8_t> frame(conn.frameBytes(), 128);
    conn.writeFrame(frame.data(), frame.size());
    check_eq(conn.level(0, 0, 0), 64, "column 0 is chain position 2 (gamma 2)");
    check_eq(conn.level(40, 0, 0), 128, "middle panel uses the defaults");
    check_eq(conn.level(95, 0, 0), 64, "last column is position 0 (red gain 0.5)");
    check_eq(conn.level(95, 0, 1), 128, "position 0 green unchanged");

    HUB75ConnectionMock quarter;
    HUB75PanelConfig q = config_for(32, 16);
    q.scan = 4;
    check_true(quarter.start(q), "1/4 scan start");
    check_eq(quarter.columns(), 64, "1/4 scan doubles the columns");
    check_eq(quarter.rows(), 8, "1/4 scan rows");

    // Pixel placement: one pixel lit in each half.
    HUB75ConnectionMock place;
    HUB75PanelConfig pc = config_for(64, 32);
    place.start(pc);
    std::vector<uint8_t> img(place.frameBytes(), 0);
    img[(3 * 64 + 5) * 3 + 0] = 255;
    img[(20 * 64 + 7) * 3 + 2] = 255;
    place.write(img.data(), img.size());
    check_eq(place.level(5, 3, 0), 255, "upper-half red pixel");
    check_eq(place.level(7, 20, 2), 255, "lower-half blue pixel");
    check_eq(place.level(7, 4, 2), 0, "other half of that column is dark");
    place.clear();
    check_eq(place.level(5, 3, 0), 0, "clear blacks the planes");
    check_eq((long long)place.frames().size(), 2, "frames recorded");
}

static void driver_init() {
    HUB75ConnectionMock conn;
    HUB75PanelConfig c = config_for(32, 16);
    const HUB75DriverInit init[] = {{0xFFC0, 11}, {0x0040, 12}};
    c.driverInit = init;
    c.driverInitCount = 2;
    check_true(conn.start(c), "start with driver init");
    const std::vector<uint8_t>& clocks = conn.initClocks();
    check_eq((long long)clocks.size(), 64, "one clock per column and entry");
    bool data = true, latch = true;
    for (size_t i = 0; i < clocks.size() && clocks.size() == 64; i++) {
        const uint16_t word = i < 32 ? 0xFFC0 : 0x0040;
        const uint32_t latchClocks = i < 32 ? 11 : 12;
        const bool bit = (word >> (15 - (i % 16))) & 1;
        data = data && (clocks[i] & 0x3F) == (bit ? 0x3F : 0);
        latch = latch && ((clocks[i] >> 6) & 1) == ((i % 32) >= 32 - latchClocks);
    }
    check_true(data, "init word on all six data lines, MSB first");
    check_true(latch, "LAT high during the last latch_clocks");
}

static bool starts(const HUB75PanelConfig& c, const HUB75Pins& pins = HUB75ConnectionMock::defaultPins(),
                   uint32_t clock = 10000000) {
    HUB75ConnectionMock conn(pins, HUB75OeMode::kSeparate, clock);
    const bool ok = conn.start(c);
    if (ok != conn.valid()) return !ok;  // inconsistent: report the wrong answer
    return ok;
}

class RecordingPin : public OutputPin {
public:
    int last = -1;
    void set(bool high) override { last = high ? 1 : 0; }
};

static void errors_and_state() {
    check_true(starts(config_for(64, 32)), "default config starts");
    check_true(!starts(config_for(0, 32)), "zero width");
    check_true(!starts(config_for(64, 48)), "unsupported height");
    HUB75PanelConfig c = config_for(64, 32);
    c.scan = 3;
    check_true(!starts(c), "unsupported scan");
    c = config_for(64, 32); c.scan = 32;
    check_true(!starts(c), "scan does not divide height / 2");
    c = config_for(64, 32); c.bitDepth = 11;
    check_true(!starts(c), "bit depth 11");
    c = config_for(64, 32); c.gamma = 0.0f;
    check_true(!starts(c), "gamma 0");
    c = config_for(64, 32); c.gain = 1.5f;
    check_true(!starts(c), "gain above 1");
    c = config_for(64, 32); c.minRefreshHz = 0;
    check_true(!starts(c), "min refresh 0");
    c = config_for(64, 32); c.minRefreshHz = 60000;
    check_true(!starts(c), "refresh cannot be met");
    c = config_for(64, 32);
    HUB75Correction corr[2];
    c.panelCorrection = corr; c.panelCorrectionCount = 2;
    check_true(!starts(c), "panel_correction length differs from chain");
    c = config_for(40, 16);
    const HUB75DriverInit init[] = {{0xFFC0, 11}};
    c.driverInit = init; c.driverInitCount = 1;
    check_true(!starts(c), "driver init needs a multiple of 16 columns");
    check_true(!starts(config_for(64, 32), HUB75ConnectionMock::defaultPins(), 26000000), "clock above 25 MHz");
    HUB75Pins pins = HUB75ConnectionMock::defaultPins();
    pins.d = -1;
    check_true(!starts(config_for(64, 32), pins), "missing address line D");
    pins = HUB75ConnectionMock::defaultPins();
    pins.e = -1;
    check_true(starts(config_for(64, 32), pins), "E not needed for 1/16 scan");
    pins = HUB75ConnectionMock::defaultPins();
    pins.lat = pins.clk;
    check_true(!starts(config_for(64, 32), pins), "duplicate pin");

    HUB75ConnectionMock failing;
    failing.failStart();
    check_true(!failing.start(config_for(64, 32)) && !failing.valid(), "engine failure invalidates");

    c = config_for(64, 32);
    c.maxClockHz = 5000000;
    HUB75ConnectionMock limited;
    limited.start(c);
    check_eq(limited.clockHz(), 5000000, "max_clock_hz limits the clock");

    RecordingPin en;
    HUB75ConnectionMock conn(HUB75ConnectionMock::defaultPins(), HUB75OeMode::kSeparate, 10000000, &en);
    uint8_t byte = 0;
    conn.writeFrame(&byte, 1);
    check_true(!conn.ok(), "write before start fails");
    check_true(conn.start(config_for(64, 32)), "start");
    check_true(!conn.start(config_for(64, 32)) && !conn.ok() && conn.valid(), "second start fails");
    std::vector<uint8_t> frame(conn.frameBytes(), 255);
    conn.writeFrame(frame.data(), frame.size());
    check_true(conn.ok(), "write ok");
    conn.writeFrame(frame.data(), frame.size() - 1);
    check_true(!conn.ok(), "wrong frame size fails");
    check_eq((long long)conn.frames().size(), 1, "wrong frame size keeps the picture");
    conn.read(&byte, 1);
    check_true(!conn.ok(), "read unsupported");

    Connection& base = conn;
    base.disable();
    check_true(conn.blanked() && en.last == 0, "disable through the base blanks and drops EN");
    std::vector<uint8_t> black(conn.frameBytes(), 0);
    conn.write(black.data(), black.size());
    conn.writeFrame(black.data(), black.size());
    check_eq((long long)conn.frames().size(), 1, "writes are no-ops while disabled");
    base.enable();
    check_true(!conn.blanked() && en.last == 1, "enable resumes");
    check_eq(conn.level(0, 0, 0), 255, "last accepted frame kept");

    conn.setBrightness(40);
    check_eq(conn.brightness(), 40, "brightness stored");
    conn.close();
    check_true(!conn.running(), "close stops the engine");
    conn.writeFrame(frame.data(), frame.size());
    check_true(!conn.ok(), "write after close fails");
    check_true(!conn.start(config_for(64, 32)), "start after close fails");
}

int main() {
    timing_reference_values();
    stream_weights(64, 16, 8, 10000000, 255, 0);
    stream_weights(64, 32, 8, 20000000, 255, 1);
    stream_weights(256, 32, 8, 20000000, 100, 0);
    stream_weights(64, 8, 4, 10000000, 255, 0);
    conversion_vectors();
    geometry_and_panels();
    driver_init();
    errors_and_state();
    printf("%d passed, %d failed\n", passed, failed);
    return failed ? 1 : 0;
}
