#pragma once
#include "Connection.h"
#include <stdint.h>
#include <stddef.h>

/** @brief GPIO numbers of a HUB75 / HUB75E connector; -1 marks an unused line. */
struct HUB75Pins {
    int r1 = -1;   ///< Red, upper data half
    int g1 = -1;   ///< Green, upper data half
    int b1 = -1;   ///< Blue, upper data half
    int r2 = -1;   ///< Red, lower data half
    int g2 = -1;   ///< Green, lower data half
    int b2 = -1;   ///< Blue, lower data half
    int a = -1;    ///< Row address bit 0
    int b = -1;    ///< Row address bit 1
    int c = -1;    ///< Row address bit 2
    int d = -1;    ///< Row address bit 3
    int e = -1;    ///< Row address bit 4
    int clk = -1;  ///< Shift clock
    int lat = -1;  ///< Latch (STB)
    int oe = -1;   ///< Output enable, active low
};

/** @brief One value per colour; a single float sets all three. */
struct HUB75Rgb {
    float r;  ///< Red
    float g;  ///< Green
    float b;  ///< Blue
    /** @brief The same value for all colours. */
    HUB75Rgb(float all) : r(all), g(all), b(all) {}
    /** @brief One value per colour. */
    HUB75Rgb(float red, float green, float blue) : r(red), g(green), b(blue) {}
};

/** @brief Correction override of one panel; unset fields use the connection-wide values. */
struct HUB75Correction {
    bool hasGamma = false;       ///< True if @ref gamma replaces the connection-wide gamma
    HUB75Rgb gamma = 2.2f;       ///< Gamma per colour, > 0
    bool hasGain = false;        ///< True if @ref gain replaces the connection-wide gain
    HUB75Rgb gain = 1.0f;        ///< Linear scale per colour, 0-1
};

/** @brief One configuration word of a column driver IC, sent once at start. */
struct HUB75DriverInit {
    uint16_t registerWord;  ///< 16 bits, one per driver output
    uint16_t latchClocks;   ///< Number of final CLK cycles during which LAT is high
};

/** @brief Spatial dithering mode. */
enum class HUB75Dither : uint8_t {
    kNone,     ///< Round to the nearest level
    kOrdered,  ///< 4x4 Bayer ordered dithering
};

/** @brief Everything known about the panels, passed to HUB75Connection::start(). */
struct HUB75PanelConfig {
    uint16_t width = 64;                     ///< Pixels per panel, horizontal
    uint16_t height = 32;                    ///< Pixels per panel, vertical: 16, 32 or 64
    uint16_t chain = 1;                      ///< Panels in the electrical daisy chain
    uint8_t scan = 0;                        ///< Row addresses; 0 means height / 2
    const HUB75DriverInit* driverInit = nullptr;  ///< Driver-IC words, or nullptr
    size_t driverInitCount = 0;              ///< Entries in @ref driverInit
    bool invertClk = false;                  ///< Panel samples on the falling CLK edge
    uint32_t blankingNs = 400;               ///< Minimum OE high time between slots, ns
    uint32_t maxClockHz = 25000000;          ///< Fastest shift clock the panel accepts, Hz
    uint8_t bitDepth = 8;                    ///< BCM planes per channel, 1-10
    HUB75Rgb gamma = 2.2f;                   ///< Gamma per colour, > 0
    HUB75Rgb gain = 1.0f;                    ///< Linear scale per colour, 0-1
    const HUB75Correction* panelCorrection = nullptr;  ///< @ref chain entries, or nullptr
    size_t panelCorrectionCount = 0;         ///< Entries in @ref panelCorrection
    HUB75Dither dither = HUB75Dither::kNone; ///< Dithering mode
    uint8_t brightness = 255;                ///< Initial global brightness, 0-255
    uint16_t minRefreshHz = 100;             ///< Required refresh rate, >= 1 Hz
};

/** @brief How a refresh engine generates the OE signal. */
enum class HUB75OeMode : uint8_t {
    kSeparate,  ///< OE timing independent of the shift (RP2040 / RP2350 PIO)
    kStream,    ///< OE is part of the pixel stream (ESP32 / ESP32-S3)
};

/** @brief Binary code modulation timing; times in shift clock periods. */
struct HUB75Timing {
    bool valid = false;        ///< False if minRefreshHz cannot be met
    uint32_t base = 0;         ///< On-time of the least significant plane
    uint8_t k = 0;             ///< Stream mode: highest plane sent only once
    uint32_t blanking = 0;     ///< Blanking in clock periods
    uint64_t framePeriod = 0;  ///< Duration of one refresh
};

/** @brief Compute the timing with the largest base that still meets the refresh rate.
 *  @param mode         OE generation of the engine.
 *  @param columns      Columns shifted per row address (L).
 *  @param scan         Row addresses (S).
 *  @param bitDepth     Bit planes (D).
 *  @param clockHz      Effective shift clock, Hz.
 *  @param minRefreshHz Required refresh rate, Hz.
 *  @param blankingNs   Minimum OE high time between slots, ns.
 */
HUB75Timing hub75Timing(HUB75OeMode mode, uint32_t columns, uint32_t scan, uint8_t bitDepth,
                        uint32_t clockHz, uint32_t minRefreshHz, uint32_t blankingNs);

/** @brief On-time of a window of @p window clock periods at the given brightness. */
uint32_t hub75OnTime(uint32_t window, uint8_t brightness);

/** @brief Correction table entry in 1/32 level steps for input value @p value. */
uint16_t hub75TableValue(uint8_t bitDepth, float gain, float gamma, uint8_t value);

/** @brief Level 0 ... 2^D-1 for a table entry at frame coordinates (@p x, @p y). */
uint16_t hub75Quantise(uint16_t tableValue, HUB75Dither dither, uint32_t x, uint32_t y);

/** @brief Write the LAT, OE and row address bits of a 16-bit stream buffer.
 *
 * Word layout: bits 0-5 R1 G1 B1 R2 G2 B2 (preserved), 6 LAT, 7 OE, 8-12 A-E.
 * The buffer holds one transmission of @p columns words per (row, plane), in
 * that order. A transmission displays the data latched at the end of the
 * previous one.
 *
 * @param buffer     scan x bitDepth x columns words.
 * @param columns    Columns per transmission (L).
 * @param scan       Row addresses (S).
 * @param bitDepth   Bit planes (D).
 * @param timing     Result of hub75Timing() for HUB75OeMode::kStream.
 * @param brightness Global brightness 0-255.
 * @param swapMask   1 if the peripheral swaps each pair of words (ESP32 I2S), else 0.
 */
void hub75StreamControl(uint16_t* buffer, uint32_t columns, uint32_t scan, uint8_t bitDepth,
                        const HUB75Timing& timing, uint8_t brightness, uint32_t swapMask);

/** @brief Connection to a chain of HUB75 / HUB75E RGB LED matrix panels.
 *
 * Holds the wiring and runs a refresh engine that keeps re-sending the current
 * frame. The user constructs a platform subclass with the pins and clock; the
 * panel driver then calls start() with the panel facts. Write-only.
 *
 * A failed start() makes valid() return false and later calls do nothing.
 * Run-time failures (wrong frame size, calls before start() or after close(),
 * reads) make ok() return false.
 */
class HUB75Connection : public Connection {
public:
    /** @brief Store the wiring; no peripheral is started.
     *  @param pins         GPIO numbers of the connector.
     *  @param clockHz      Shift clock the wiring supports, up to 25 MHz.
     *  @param enPin        Optional enable of the level shifter or panel supply.
     *  @param enActiveHigh True if the EN pin is active-high.
     */
    HUB75Connection(const HUB75Pins& pins, uint32_t clockHz = 10000000,
                    OutputPin* enPin = nullptr, bool enActiveHigh = true);

    /** @brief Release the shared tables. Subclasses call close() in their destructor. */
    ~HUB75Connection() override;

    HUB75Connection(const HUB75Connection&) = delete;
    HUB75Connection& operator=(const HUB75Connection&) = delete;

    /** @brief Validate the configuration and start the refresh engine (black).
     *
     *  Allowed once. A failed start releases what it claimed.
     *  @return True on success.
     */
    bool start(const HUB75PanelConfig& config);

    /** @brief False after a failed start(). */
    bool valid() const { return _valid; }

    /** @brief True between a successful start() and close(). */
    bool isStarted() const { return _state == State::kRunning; }

    /** @brief Show a new frame without tearing.
     *
     *  @param data RGB bytes, row-major in electrical coordinates:
     *              columns() x rows() x 3 bytes. Not retained after the call.
     *  @param len  Length of @p data; a wrong length leaves the display unchanged.
     */
    void writeFrame(const uint8_t* data, size_t len);

    /** @brief Show an all-black frame. */
    void clear();

    /** @brief Change the global brightness without resending the frame. */
    void setBrightness(uint8_t level);

    /** @brief Block until the most recently submitted frame is on the panel. */
    void waitFrame();

    /** @brief Resume lighting the panel with the last accepted frame. */
    void enable() override;

    /** @brief Blank the panel; later writes are ignored until enable(). */
    void disable() override;

    /** @brief Stop the engine and release pins, peripherals and memory. */
    void close();

    /** @brief Columns of the electrical frame (L). */
    uint32_t columns() const { return _columns; }
    /** @brief Rows of the electrical frame (2 x scan). */
    uint32_t rows() const { return 2u * _scan; }
    /** @brief Row addresses (S). */
    uint8_t scan() const { return _scan; }
    /** @brief Bit planes per channel (D). */
    uint8_t bitDepth() const { return _bitDepth; }
    /** @brief Expected length of writeFrame() data in bytes. */
    size_t frameBytes() const { return (size_t)_columns * rows() * 3u; }
    /** @brief Current global brightness. */
    uint8_t brightness() const { return _brightness; }
    /** @brief Timing chosen by start(). */
    const HUB75Timing& timing() const { return _timing; }
    /** @brief Effective shift clock after start(), Hz. */
    uint32_t clockHz() const { return _effectiveClock; }
    /** @brief Computed refresh rate in Hz, 0 before start(). */
    float refreshHz() const;

protected:
    /** @brief Pins given to the constructor. */
    const HUB75Pins& pins() const { return _pins; }
    /** @brief Number of address lines in use, log2(scan). */
    uint8_t addressBits() const;
    /** @brief True if the panel samples on the falling CLK edge. */
    bool invertClk() const { return _invertClk; }

    /** @brief Convert RGB data (nullptr: black) into bit planes.
     *
     *  Writes bits 0-5 of word `((row * D) + plane) * L + (column ^ swapMask)`
     *  and preserves the other bits.
     */
    void packPlanes(uint8_t* planes, const uint8_t* rgb, uint32_t swapMask = 0) const;
    /** @brief 16-bit variant of packPlanes(). */
    void packPlanes(uint16_t* planes, const uint8_t* rgb, uint32_t swapMask = 0) const;

    // ---- engine hooks ----------------------------------------------------------

    /** @brief OE generation of the engine. */
    virtual HUB75OeMode _oeMode() const = 0;
    /** @brief Closest shift clock not above @p requested that the engine can produce. */
    virtual uint32_t _engineClock(uint32_t requested) { return requested; }
    /** @brief Claim pins and peripherals, allocate buffers and start refreshing black.
     *  On failure release everything and return false.
     */
    virtual bool _engineStart() = 0;
    /** @brief Stop, drive OE high and the other lines low, release everything. */
    virtual void _engineStop() = 0;
    /** @brief Block until no buffer swap is pending. */
    virtual void _engineWaitSwap() = 0;
    /** @brief Convert into the back buffer and request a swap at the next frame boundary. */
    virtual void _engineSubmit(const uint8_t* rgb) = 0;
    /** @brief Apply brightness() from the next frame boundary on. */
    virtual void _engineBrightness() = 0;
    /** @brief Force OE high (true) or return it to the engine (false). */
    virtual void _engineBlank(bool blank) = 0;
    /** @brief Drive a pin directly; used for driver-IC initialisation before the engine starts. */
    virtual void _gpioWrite(int pin, bool high) = 0;
    /** @brief Pause of at least 20 ns between two bit-banged edges. */
    virtual void _gpioDelay() {}

    void _write(const uint8_t* data, size_t len) override;
    void _read(uint8_t* buf, size_t len) override;
    void _write_read(const uint8_t* data, size_t data_len, uint8_t* buf, size_t buf_len) override;

private:
    enum class State : uint8_t { kNew, kRunning, kClosed };

    bool _configure(const HUB75PanelConfig& config);
    bool _checkPins() const;
    bool _buildTables(const HUB75PanelConfig& config);
    void _sendDriverInit(const HUB75PanelConfig& config);
    bool _running();
    template <typename Word>
    void _pack(Word* planes, const uint8_t* rgb, uint32_t swapMask) const;

    HUB75Pins _pins;
    uint32_t _clockHz;
    uint32_t _effectiveClock = 0;
    State _state = State::kNew;
    bool _valid = true;
    bool _invertClk = false;
    uint32_t _columns = 0;
    uint32_t _panelColumns = 0;
    uint16_t _chain = 0;
    uint8_t _scan = 0;
    uint8_t _bitDepth = 0;
    uint8_t _brightness = 255;
    HUB75Dither _dither = HUB75Dither::kNone;
    HUB75Timing _timing;
    uint16_t* _tables = nullptr;   // [set][colour][256]
    uint8_t* _panelSet = nullptr;  // table set of each chain position
};
