#pragma once
#include <stddef.h>
#include <stdint.h>
#include "../../connection/HUB75Connection.h"

/** @brief Corner of the panel grid, seen from the front, that holds chain position 0. */
enum class HUB75ChainStart : uint8_t {
    kTopRight,     ///< Top right corner (default)
    kTopLeft,      ///< Top left corner
    kBottomRight,  ///< Bottom right corner
    kBottomLeft,   ///< Bottom left corner
};

/** @brief Direction of the chain from one row of panels to the next. */
enum class HUB75ChainOrder : uint8_t {
    kProgressive,  ///< Every row runs in the same direction
    kSerpentine,   ///< The direction alternates from row to row
};

/** @brief Position on a panel (@p u, @p v) to electrical position (@p ex, @p ey).
 *
 * Needed when scan differs from height / 2. With m = height / (2 x scan),
 * @p ex is 0 ... width x m - 1 and @p ey is 0 ... 2 x scan - 1.
 */
typedef void (*HUB75PixelMap)(uint16_t u, uint16_t v, uint16_t& ex, uint16_t& ey);

/** @brief Arrangement of chained panels. */
struct HUB75Arrangement {
    uint16_t panelsX = 1;  ///< Panels per row of the grid
    uint16_t panelsY = 1;  ///< Rows of panels
    HUB75ChainStart chainStart = HUB75ChainStart::kTopRight;     ///< Corner of chain position 0
    HUB75ChainOrder chainOrder = HUB75ChainOrder::kProgressive;  ///< Chain direction per row
    uint16_t rotation = 0;               ///< Clockwise picture rotation: 0, 90, 180 or 270 degrees
    HUB75PixelMap pixelMap = nullptr;    ///< Required if scan differs from height / 2
};

/** @brief One RGB colour. */
struct HUB75Color {
    uint8_t r;  ///< Red
    uint8_t g;  ///< Green
    uint8_t b;  ///< Blue
};

/** @brief One HUB75 panel that can be filled with a colour.
 *
 * Starts the connection with one panel, scan = height / 2 and the transport
 * defaults for everything else; the panel shows black afterwards. Construct it
 * after the platform is initialised (inside setup() or main()).
 *
 * A failed construction makes valid() return false and later calls do nothing.
 */
class HUB75PanelMinimal {
public:
    /**
     * @brief Allocate the frame buffer and start the connection.
     * @param connection  HUB75 connection that has not been started.
     * @param width       Pixels per panel, horizontal.
     * @param height      Pixels per panel, vertical: 16, 32 or 64.
     */
    explicit HUB75PanelMinimal(HUB75Connection& connection, uint16_t width = 64,
                               uint16_t height = 32);

    /** @brief Free the frame buffer; the connection is left as it is. */
    ~HUB75PanelMinimal();

    HUB75PanelMinimal(const HUB75PanelMinimal&) = delete;
    HUB75PanelMinimal& operator=(const HUB75PanelMinimal&) = delete;

    /** @brief False if the settings were rejected or memory ran out. */
    bool valid() const { return _buffer != nullptr; }

    /** @brief False after a failed construction or a failed operation. */
    bool ok() const { return _ok; }

    /**
     * @brief Fill the whole canvas with one colour and show it.
     * @param r  Red, clamped to 0-255.
     * @param g  Green, clamped to 0-255.
     * @param b  Blue, clamped to 0-255.
     */
    void fill(int r, int g, int b);

    /** @brief Show black; same as fill(0, 0, 0). */
    void off();

protected:
    /** @brief Construct with an arrangement and panel settings (used by Full).
     *  The width, height and chain of @p settings are replaced.
     */
    HUB75PanelMinimal(HUB75Connection& connection, uint16_t width, uint16_t height,
                      const HUB75Arrangement& arrangement, const HUB75PanelConfig& settings);

    static uint8_t _clamp(int value) {
        return value < 0 ? 0 : value > 255 ? 255 : (uint8_t)value;
    }

    /** @brief Write the buffer to the connection and record the result. */
    void _present();

    /** @brief Buffer offset of canvas pixel (@p x, @p y), which must be on the canvas. */
    size_t _offset(uint32_t x, uint32_t y) const;

    uint32_t _canvasWidth() const;
    uint32_t _canvasHeight() const;

    HUB75Connection& _conn;
    HUB75Arrangement _arrangement;
    uint16_t _width;
    uint16_t _height;
    uint32_t _panelColumns = 0;
    uint32_t _columns = 0;
    size_t _size = 0;
    uint8_t* _buffer = nullptr;
    bool _ok = false;

private:
    void _setup(const HUB75PanelConfig& settings);
    bool _checkPixelMap(uint32_t rows);
};

/** @brief Chained panels, per-pixel drawing and all panel settings.
 *
 * Drawing operations change only the frame buffer; show() makes them visible.
 * Coordinates are canvas coordinates: (0, 0) is the top left corner.
 */
class HUB75PanelFull : public HUB75PanelMinimal {
public:
    /**
     * @brief Allocate the frame buffer and start the connection.
     * @param connection   HUB75 connection that has not been started.
     * @param width        Pixels per panel, horizontal.
     * @param height       Pixels per panel, vertical: 16, 32 or 64.
     * @param arrangement  Grid, chain direction, rotation and pixel map.
     * @param settings     Panel facts and user settings; width, height and
     *                     chain are set by the driver.
     */
    explicit HUB75PanelFull(HUB75Connection& connection, uint16_t width = 64,
                            uint16_t height = 32,
                            const HUB75Arrangement& arrangement = HUB75Arrangement(),
                            const HUB75PanelConfig& settings = HUB75PanelConfig())
        : HUB75PanelMinimal(connection, width, height, arrangement, settings) {}

    /** @brief Canvas width in pixels, after rotation. */
    uint16_t width() const { return (uint16_t)_canvasWidth(); }

    /** @brief Canvas height in pixels, after rotation. */
    uint16_t height() const { return (uint16_t)_canvasHeight(); }

    /** @brief Set one pixel in the buffer; coordinates outside the canvas are ignored. */
    void setPixel(int x, int y, int r, int g, int b);

    /** @brief Read one pixel from the buffer; black outside the canvas. */
    HUB75Color getPixel(int x, int y) const;

    /** @brief Fill a rectangle in the buffer, clipped to the canvas. */
    void fillRect(int x, int y, int w, int h, int r, int g, int b);

    /**
     * @brief Copy a row-major RGB888 image into the buffer, clipped to the canvas.
     * @param x     Left column.
     * @param y     Top row.
     * @param w     Image width in pixels.
     * @param h     Image height in pixels.
     * @param data  Image bytes.
     * @param len   Length of @p data; must be w x h x 3.
     * @return False if @p len is wrong; nothing is copied then.
     */
    bool blit(int x, int y, int w, int h, const uint8_t* data, size_t len);

    /** @brief Shift the picture in the buffer, wrapping around the edges. */
    void scroll(int dx, int dy);

    /** @brief Show the frame buffer on the panels. */
    void show();

    /** @brief Wait until the shown frame is on the panels. */
    void waitFrame();

    /** @brief Change the global brightness (0-255); takes effect without show(). */
    void setBrightness(uint8_t level);

    /** @brief Close the connection; the panels go dark. */
    void close();

private:
    bool _inside(int x, int y) const {
        return _buffer && x >= 0 && y >= 0 && (uint32_t)x < _canvasWidth() &&
               (uint32_t)y < _canvasHeight();
    }
    void _rotateLine(uint32_t first, uint32_t step, uint32_t count, uint32_t shift);
};
