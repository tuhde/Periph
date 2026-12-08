#include "HUB75Panel.h"

#include <stdlib.h>
#include <string.h>

HUB75PanelMinimal::HUB75PanelMinimal(HUB75Connection& connection, uint16_t width,
                                     uint16_t height)
    : _conn(connection), _width(width), _height(height) {
    _setup(HUB75PanelConfig());
}

HUB75PanelMinimal::HUB75PanelMinimal(HUB75Connection& connection, uint16_t width,
                                     uint16_t height, const HUB75Arrangement& arrangement,
                                     const HUB75PanelConfig& settings)
    : _conn(connection), _arrangement(arrangement), _width(width), _height(height) {
    _setup(settings);
}

HUB75PanelMinimal::~HUB75PanelMinimal() { free(_buffer); }

void HUB75PanelMinimal::_setup(const HUB75PanelConfig& settings) {
    const HUB75Arrangement& a = _arrangement;
    if (a.panelsX < 1 || a.panelsY < 1) return;
    if (a.rotation != 0 && a.rotation != 90 && a.rotation != 180 && a.rotation != 270) return;
    if (a.chainStart > HUB75ChainStart::kBottomLeft ||
        a.chainOrder > HUB75ChainOrder::kSerpentine) return;

    const uint32_t rows = settings.scan ? 2u * settings.scan : _height;
    if (_width < 1 || _height < 1 || _height > 64 || rows < 1 || _height % rows) return;
    const uint32_t fold = _height / rows;

    // The connection accepts at most 8192 columns; checking it here keeps the
    // size calculations below from overflowing.
    const uint64_t chain = (uint64_t)a.panelsX * a.panelsY;
    const uint64_t columns = chain * _width * fold;
    if (chain > 0xFFFFu || columns > 8192u) return;
    const uint64_t size = chain * _width * _height * 3u;
    if (size > (uint64_t)(size_t)-1) return;

    _panelColumns = (uint32_t)_width * fold;
    _columns = (uint32_t)columns;
    _size = (size_t)size;
    // Stored directly in the connection's frame layout.
    _buffer = (uint8_t*)calloc(_size, 1);
    if (!_buffer) return;

    HUB75PanelConfig config = settings;
    config.width = _width;
    config.height = _height;
    config.chain = (uint16_t)chain;
    if ((fold != 1 && !_checkPixelMap(rows)) || !_conn.start(config)) {
        free(_buffer);
        _buffer = nullptr;
        return;
    }
    _ok = true;
}

bool HUB75PanelMinimal::_checkPixelMap(uint32_t rows) {
    if (!_arrangement.pixelMap) return false;
    // The frame buffer serves as scratch memory for the one-to-one check.
    bool unique = true;
    for (uint16_t v = 0; v < _height && unique; v++) {
        for (uint16_t u = 0; u < _width && unique; u++) {
            uint16_t ex = 0xFFFF;
            uint16_t ey = 0xFFFF;
            _arrangement.pixelMap(u, v, ex, ey);
            if (ex >= _panelColumns || ey >= rows || _buffer[(size_t)ey * _panelColumns + ex]) {
                unique = false;
            } else {
                _buffer[(size_t)ey * _panelColumns + ex] = 1;
            }
        }
    }
    memset(_buffer, 0, _size);
    return unique;
}

void HUB75PanelMinimal::_present() {
    if (!_buffer) return;
    _conn.writeFrame(_buffer, _size);
    _ok = _conn.ok();
}

void HUB75PanelMinimal::fill(int r, int g, int b) {
    if (!_buffer) return;
    const uint8_t red = _clamp(r);
    const uint8_t green = _clamp(g);
    const uint8_t blue = _clamp(b);
    for (size_t i = 0; i + 2 < _size; i += 3) {
        _buffer[i] = red;
        _buffer[i + 1] = green;
        _buffer[i + 2] = blue;
    }
    _present();
}

void HUB75PanelMinimal::off() { fill(0, 0, 0); }

uint32_t HUB75PanelMinimal::_canvasWidth() const {
    const bool turned = _arrangement.rotation == 90 || _arrangement.rotation == 270;
    return turned ? (uint32_t)_arrangement.panelsY * _height
                  : (uint32_t)_arrangement.panelsX * _width;
}

uint32_t HUB75PanelMinimal::_canvasHeight() const {
    const bool turned = _arrangement.rotation == 90 || _arrangement.rotation == 270;
    return turned ? (uint32_t)_arrangement.panelsX * _width
                  : (uint32_t)_arrangement.panelsY * _height;
}

size_t HUB75PanelMinimal::_offset(uint32_t x, uint32_t y) const {
    const HUB75Arrangement& a = _arrangement;
    const uint32_t gridWidth = (uint32_t)a.panelsX * _width;
    const uint32_t gridHeight = (uint32_t)a.panelsY * _height;
    uint32_t gx = x;
    uint32_t gy = y;
    if (a.rotation == 90) {
        gx = gridWidth - 1 - y;
        gy = x;
    } else if (a.rotation == 180) {
        gx = gridWidth - 1 - x;
        gy = gridHeight - 1 - y;
    } else if (a.rotation == 270) {
        gx = y;
        gy = gridHeight - 1 - x;
    }
    const uint32_t col = gx / _width;
    uint32_t row = gy / _height;
    uint32_t u = gx % _width;
    uint32_t v = gy % _height;
    if (a.chainStart == HUB75ChainStart::kBottomRight ||
        a.chainStart == HUB75ChainStart::kBottomLeft) {
        row = a.panelsY - 1 - row;
    }
    bool fromRight = a.chainStart == HUB75ChainStart::kTopRight ||
                     a.chainStart == HUB75ChainStart::kBottomRight;
    if (a.chainOrder == HUB75ChainOrder::kSerpentine && (row & 1)) fromRight = !fromRight;
    const uint32_t n = row * a.panelsX + (fromRight ? a.panelsX - 1 - col : col);
    if (!fromRight) {  // panels in left-to-right rows hang upside down
        u = _width - 1 - u;
        v = _height - 1 - v;
    }
    if (_panelColumns != _width) {
        uint16_t ex;
        uint16_t ey;
        a.pixelMap((uint16_t)u, (uint16_t)v, ex, ey);
        u = ex;
        v = ey;
    }
    const uint32_t frameX = ((uint32_t)a.panelsX * a.panelsY - 1 - n) * _panelColumns + u;
    return ((size_t)v * _columns + frameX) * 3;
}

void HUB75PanelFull::setPixel(int x, int y, int r, int g, int b) {
    if (!_inside(x, y)) return;
    uint8_t* pixel = _buffer + _offset((uint32_t)x, (uint32_t)y);
    pixel[0] = _clamp(r);
    pixel[1] = _clamp(g);
    pixel[2] = _clamp(b);
}

HUB75Color HUB75PanelFull::getPixel(int x, int y) const {
    if (!_inside(x, y)) return HUB75Color{0, 0, 0};
    const uint8_t* pixel = _buffer + _offset((uint32_t)x, (uint32_t)y);
    return HUB75Color{pixel[0], pixel[1], pixel[2]};
}

void HUB75PanelFull::fillRect(int x, int y, int w, int h, int r, int g, int b) {
    if (!_buffer) return;
    // 64-bit so that x + w cannot overflow.
    const int64_t right = (int64_t)x + w;
    const int64_t bottom = (int64_t)y + h;
    for (int64_t row = y < 0 ? 0 : y; row < bottom && row < (int64_t)_canvasHeight(); row++) {
        for (int64_t col = x < 0 ? 0 : x; col < right && col < (int64_t)_canvasWidth(); col++) {
            setPixel((int)col, (int)row, r, g, b);
        }
    }
}

bool HUB75PanelFull::blit(int x, int y, int w, int h, const uint8_t* data, size_t len) {
    if (!_buffer) return false;
    if (w < 0 || h < 0 || (uint64_t)w * (uint64_t)h > (uint64_t)len ||
        (uint64_t)w * (uint64_t)h * 3u != (uint64_t)len || (len && !data)) {
        _ok = false;
        return false;
    }
    const int64_t right = (int64_t)x + w;
    const int64_t bottom = (int64_t)y + h;
    for (int64_t row = y < 0 ? 0 : y; row < bottom && row < (int64_t)_canvasHeight(); row++) {
        for (int64_t col = x < 0 ? 0 : x; col < right && col < (int64_t)_canvasWidth(); col++) {
            const uint8_t* source = data + (size_t)(((row - y) * w + (col - x)) * 3);
            memcpy(_buffer + _offset((uint32_t)col, (uint32_t)row), source, 3);
        }
    }
    _ok = true;
    return true;
}

void HUB75PanelFull::_rotateLine(uint32_t first, uint32_t step, uint32_t count, uint32_t shift) {
    const uint32_t width = _canvasWidth();
    uint32_t a = count;
    uint32_t b = shift;
    while (b) {  // number of cycles = gcd(count, shift)
        const uint32_t t = a % b;
        a = b;
        b = t;
    }
    for (uint32_t start = 0; start < a; start++) {
        uint32_t position = first + start * step;
        uint8_t carried[3];
        memcpy(carried, _buffer + _offset(position % width, position / width), 3);
        uint32_t index = start;
        do {
            index = (index + shift) % count;
            position = first + index * step;
            uint8_t* target = _buffer + _offset(position % width, position / width);
            uint8_t displaced[3];
            memcpy(displaced, target, 3);
            memcpy(target, carried, 3);
            memcpy(carried, displaced, 3);
        } while (index != start);
    }
}

void HUB75PanelFull::scroll(int dx, int dy) {
    if (!_buffer) return;
    const int32_t width = (int32_t)_canvasWidth();
    const int32_t height = (int32_t)_canvasHeight();
    const uint32_t right = (uint32_t)(((int32_t)(dx % width) + width) % width);
    const uint32_t down = (uint32_t)(((int32_t)(dy % height) + height) % height);
    if (right) {
        for (int32_t y = 0; y < height; y++) {
            _rotateLine((uint32_t)(y * width), 1, (uint32_t)width, right);
        }
    }
    if (down) {
        for (int32_t x = 0; x < width; x++) {
            _rotateLine((uint32_t)x, (uint32_t)width, (uint32_t)height, down);
        }
    }
}

void HUB75PanelFull::show() { _present(); }

void HUB75PanelFull::waitFrame() {
    if (!_buffer) return;
    _conn.waitFrame();
    _ok = _conn.ok();
}

void HUB75PanelFull::setBrightness(uint8_t level) {
    if (!_buffer) return;
    _conn.setBrightness(level);
    _ok = _conn.ok();
}

void HUB75PanelFull::close() { _conn.close(); }
