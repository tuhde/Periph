#include <stdio.h>
#include <vector>
#include "HUB75ConnectionMock.h"
#include "HUB75Panel.h"

static int passed = 0, failed = 0;

static void check_true(bool cond, const char* label) {
    if (cond) { printf("PASS %s\n", label); passed++; }
    else      { printf("FAIL %s\n", label); failed++; }
}

// Frame coordinates of the single non-black pixel of the last frame, or (-1, -1).
static bool onlyLit(const HUB75ConnectionMock& conn, uint32_t x, uint32_t y) {
    const std::vector<uint8_t>& frame = conn.frames().back();
    size_t count = 0, at = 0;
    for (size_t i = 0; i < frame.size(); i += 3) {
        if (frame[i] || frame[i + 1] || frame[i + 2]) { count++; at = i / 3; }
    }
    return count == 1 && at % conn.columns() == x && at / conn.columns() == y;
}

static bool is(const HUB75Color& c, uint8_t r, uint8_t g, uint8_t b) {
    return c.r == r && c.g == g && c.b == b;
}

static HUB75Arrangement arrangement(uint16_t px, uint16_t py,
                                    HUB75ChainStart start = HUB75ChainStart::kTopRight,
                                    HUB75ChainOrder order = HUB75ChainOrder::kProgressive,
                                    uint16_t rotation = 0) {
    HUB75Arrangement a;
    a.panelsX = px;
    a.panelsY = py;
    a.chainStart = start;
    a.chainOrder = order;
    a.rotation = rotation;
    return a;
}

// 64x32 panel with 1/8 scan: 128 columns by 16 rows on the wire.
static void folded(uint16_t u, uint16_t v, uint16_t& ex, uint16_t& ey) {
    ex = (uint16_t)(u + 64 * ((v / 8) % 2));
    ey = (uint16_t)(v % 8 + 8 * (v / 16));
}
static void collides(uint16_t u, uint16_t v, uint16_t& ex, uint16_t& ey) {
    ex = u;
    ey = (uint16_t)(v % 16);
}

static void testMinimal() {
    HUB75ConnectionMock conn;
    HUB75PanelMinimal panel(conn);
    check_true(panel.valid() && panel.ok() && conn.columns() == 64 && conn.rows() == 32,
               "init_starts_64x32");
    check_true(conn.frames().empty() && conn.level(0, 0, 0) == 0, "init_black");
    panel.fill(10, 20, 30);
    const std::vector<uint8_t>& frame = conn.frames().back();
    bool all = frame.size() == 6144;
    for (size_t i = 0; all && i < frame.size(); i += 3) {
        all = frame[i] == 10 && frame[i + 1] == 20 && frame[i + 2] == 30;
    }
    check_true(all, "fill");
    panel.fill(-5, 300, 7);
    check_true(conn.frames().back()[0] == 0 && conn.frames().back()[1] == 255, "fill_clamps");
    panel.off();
    check_true(conn.frames().back() == std::vector<uint8_t>(6144, 0), "off");
}

static void testVectors() {
    struct Vector {
        HUB75Arrangement a;
        int x, y;
        uint32_t n, fx, fy;
    };
    const HUB75ChainStart tr = HUB75ChainStart::kTopRight;
    const HUB75ChainOrder serp = HUB75ChainOrder::kSerpentine;
    const HUB75ChainOrder prog = HUB75ChainOrder::kProgressive;
    const Vector vectors[] = {
        {arrangement(2, 1), 0, 0, 1, 0, 0},
        {arrangement(2, 1), 127, 31, 0, 127, 31},
        {arrangement(2, 1, HUB75ChainStart::kTopLeft), 0, 0, 0, 127, 31},
        {arrangement(2, 2, tr, serp), 0, 0, 1, 128, 0},
        {arrangement(2, 2, tr, serp), 127, 0, 0, 255, 0},
        {arrangement(2, 2, tr, serp), 0, 32, 2, 127, 31},
        {arrangement(2, 2, tr, serp), 127, 63, 3, 0, 0},
        {arrangement(2, 2, tr, prog), 0, 32, 3, 0, 0},
        {arrangement(1, 1, tr, prog, 90), 0, 0, 0, 63, 0},
        {arrangement(1, 1, tr, prog, 90), 31, 63, 0, 0, 31},
    };
    int index = 0;
    for (const Vector& v : vectors) {
        HUB75ConnectionMock conn;
        HUB75PanelFull panel(conn, 64, 32, v.a);
        panel.setPixel(v.x, v.y, 1, 2, 3);
        panel.show();
        const uint32_t chain = (uint32_t)v.a.panelsX * v.a.panelsY;
        char label[32];
        snprintf(label, sizeof(label), "vector_%d", index++);
        check_true(panel.ok() && onlyLit(conn, v.fx, v.fy) && chain - 1 - v.fx / 64 == v.n, label);
    }
}

static void testOneToOne() {
    bool ok = true;
    for (int start = 0; start < 4; start++) {
        for (int order = 0; order < 2; order++) {
            for (uint16_t rotation = 0; rotation < 360; rotation += 90) {
                HUB75ConnectionMock conn;
                HUB75PanelFull panel(conn, 8, 16,
                                     arrangement(3, 2, (HUB75ChainStart)start,
                                                 (HUB75ChainOrder)order, rotation));
                // Every canvas pixel gets its own colour; none may overwrite another.
                int id = 1;
                for (int y = 0; y < panel.height(); y++)
                    for (int x = 0; x < panel.width(); x++, id++)
                        panel.setPixel(x, y, id & 255, id >> 8, 1);
                panel.show();
                std::vector<bool> seen((size_t)id, false);
                const std::vector<uint8_t>& frame = conn.frames().back();
                for (size_t i = 0; i < frame.size(); i += 3) {
                    const size_t value = (size_t)frame[i] | (size_t)frame[i + 1] << 8;
                    if (frame[i + 2] != 1 || value >= seen.size() || seen[value]) ok = false;
                    else seen[value] = true;
                }
                ok = ok && frame.size() == 8u * 16u * 6u * 3u;
            }
        }
    }
    check_true(ok, "mapping_one_to_one");
}

static void testDrawing() {
    HUB75ConnectionMock conn;
    HUB75PanelFull panel(conn);
    check_true(panel.width() == 64 && panel.height() == 32, "canvas_size");
    panel.setPixel(3, 4, 9, 8, 7);
    check_true(conn.frames().empty(), "drawing_does_not_show");
    check_true(is(panel.getPixel(3, 4), 9, 8, 7), "get_pixel");
    panel.setPixel(64, 0, 1, 1, 1);
    panel.setPixel(-1, 0, 1, 1, 1);
    check_true(is(panel.getPixel(64, 0), 0, 0, 0) && is(panel.getPixel(-1, 0), 0, 0, 0),
               "outside_ignored");

    panel.off();
    panel.fillRect(-2, 30, 4, 10, 5, 5, 5);
    panel.fillRect(10, 10, -3, 3, 5, 5, 5);
    panel.fillRect(2147483600, 0, 100, 100, 5, 5, 5);
    int lit = 0;
    for (int y = 0; y < 32; y++)
        for (int x = 0; x < 64; x++) lit += panel.getPixel(x, y).r != 0;
    check_true(lit == 4 && is(panel.getPixel(1, 31), 5, 5, 5), "fill_rect_clipped");

    panel.off();
    uint8_t image[12];
    for (int i = 0; i < 12; i++) image[i] = (uint8_t)(i + 1);
    check_true(panel.blit(-1, 31, 2, 2, image, 12) && is(panel.getPixel(0, 31), 4, 5, 6),
               "blit_clipped");
    check_true(panel.blit(10, 10, 2, 2, image, 12) && is(panel.getPixel(11, 11), 10, 11, 12),
               "blit");
    check_true(!panel.blit(0, 0, 2, 2, image, 11) && !panel.ok(), "blit_wrong_length");
    check_true(!panel.blit(0, 0, -2, -2, image, 12), "blit_negative_size");
    panel.show();
    check_true(panel.ok(), "ok_again");
}

static void testScroll(uint16_t rotation) {
    HUB75ConnectionMock conn;
    HUB75PanelFull panel(conn, 64, 32,
                         arrangement(2, 1, HUB75ChainStart::kTopRight,
                                     HUB75ChainOrder::kProgressive, rotation));
    const int w = panel.width(), h = panel.height();
    for (int y = 0; y < h; y++)
        for (int x = 0; x < w; x++) panel.setPixel(x, y, x, y, 1);
    panel.scroll(6, -3);
    bool ok = true;
    for (int y = 0; y < h; y++)
        for (int x = 0; x < w; x++)
            ok = ok && is(panel.getPixel((x + 6) % w, (y - 3 + h) % h),
                          (uint8_t)x, (uint8_t)y, 1);
    check_true(ok, rotation ? "scroll_wraps_90" : "scroll_wraps_0");
    panel.scroll(-6 - w, 3 + 2 * h);
    check_true(is(panel.getPixel(5, 7), 5, 7, 1), rotation ? "scroll_back_90" : "scroll_back_0");
}

static void testSettings() {
    HUB75ConnectionMock conn;
    HUB75PanelConfig settings;
    settings.brightness = 10;
    settings.bitDepth = 6;
    settings.width = 7;  // replaced by the driver
    HUB75PanelFull panel(conn, 64, 32, HUB75Arrangement(), settings);
    check_true(panel.valid() && conn.brightness() == 10 && conn.bitDepth() == 6 &&
               conn.columns() == 64, "settings_reach_connection");
    panel.setBrightness(99);
    check_true(conn.brightness() == 99 && panel.ok(), "set_brightness");
    panel.waitFrame();
    check_true(panel.ok(), "wait_frame");
    panel.close();
    check_true(!conn.running(), "close");
    panel.show();
    check_true(!panel.ok(), "show_after_close");
}

static void testFolded() {
    HUB75ConnectionMock conn;
    HUB75Arrangement a;
    a.pixelMap = folded;
    HUB75PanelConfig settings;
    settings.scan = 8;
    HUB75PanelFull panel(conn, 64, 32, a, settings);
    check_true(panel.valid() && conn.columns() == 128 && conn.rows() == 16, "folded_geometry");
    panel.setPixel(1, 25, 1, 1, 1);
    panel.show();
    check_true(onlyLit(conn, 65, 9), "folded_position");

    HUB75ConnectionMock missing;
    HUB75PanelFull noMap(missing, 64, 32, HUB75Arrangement(), settings);
    check_true(!noMap.valid() && !noMap.ok() && !missing.running(), "pixel_map_missing");
    HUB75ConnectionMock other;
    a.pixelMap = collides;
    HUB75PanelFull bad(other, 64, 32, a, settings);
    check_true(!bad.valid() && !other.running(), "pixel_map_not_one_to_one");
}

static bool rejected(uint16_t width, uint16_t height, const HUB75Arrangement& a) {
    HUB75ConnectionMock conn;
    HUB75PanelFull panel(conn, width, height, a);
    panel.fill(1, 1, 1);
    panel.setPixel(0, 0, 1, 1, 1);
    panel.scroll(1, 1);
    panel.show();
    return !panel.valid() && !panel.ok() && !conn.running();
}

static void testInvalid() {
    check_true(rejected(64, 32, arrangement(0, 1)), "panels_x_zero");
    check_true(rejected(64, 32, arrangement(1, 1, (HUB75ChainStart)9)), "bad_chain_start");
    check_true(rejected(64, 32, arrangement(1, 1, HUB75ChainStart::kTopRight,
                                            HUB75ChainOrder::kProgressive, 45)), "bad_rotation");
    check_true(rejected(64, 48, HUB75Arrangement()), "bad_height");
    check_true(rejected(0, 32, HUB75Arrangement()), "bad_width");
    check_true(rejected(64, 32, arrangement(65535, 65535)), "huge_grid");
}

int main() {
    testMinimal();
    testVectors();
    testOneToOne();
    testDrawing();
    testScroll(0);
    testScroll(90);
    testSettings();
    testFolded();
    testInvalid();
    printf("===DONE: %d passed, %d failed===\n", passed, failed);
    return failed ? 1 : 0;
}
