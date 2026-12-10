#pragma once
#include "SSD1681.h"

// The SSD1680 has the command set and register layout of the SSD1681; only the panel size limits differ,
// plus the source output range command of the full driver.

/**
 * @brief SSD1680 black/white/red e-paper controller — minimal interface.
 *
 * Drives an electrophoretic panel of up to 176 source x 296 gate outputs. The
 * driver keeps the picture in framebuffers and sends it on show(), which writes
 * both RAM planes and runs a full update (`0x22` + `0x20`) with the OTP
 * waveform. show() blocks for the whole refresh (several seconds, about 15 s
 * for three-colour panels).
 *
 * The connection is a display connection (`DisplayConnectionBase` family, see
 * `specs/transport_display.md`) in simplex wiring that owns CS#, D/C#, RES# and
 * BUSY; RES# and BUSY must be wired and BUSY is active high. Build it with a
 * reset pulse of at least 10 000 µs. The driver is generic over its class
 * (`CONN`): it needs `valid()`, `reset()`, `delay(ms)`,
 * `waitBusy(busyActiveHigh, timeoutMs)`, `sendCommand(cmd, data, len, holdCs)`,
 * `sendData(data, len)`, `beginHold()` and `endHold()`.
 *
 * The framebuffers are allocated on the heap: `width / 8 * height` bytes for
 * the black/white plane (6 512 bytes at 176 x 296) at construction, the same
 * again for the red plane on the first red pixel. No exceptions: a failed
 * allocation makes valid() false (black/white plane) or the drawing call return
 * false (red plane). On boards with 8 KB of RAM or less leave RED unused or use
 * a smaller panel.
 *
 * @tparam CONN Display connection class.
 */
template <typename CONN>
class SSD1680Minimal : public SSD1681Minimal<CONN> {
public:
    static constexpr uint8_t CMD_UPDATE_CTRL1 = 0x21;
    static constexpr uint16_t MAX_WIDTH  = 176;
    static constexpr uint16_t MAX_HEIGHT = 296;

    /**
     * @brief Allocate the framebuffer and run the initialisation sequence (see SSD1681Minimal).
     *
     * @param connection      Display connection (CS#, D/C#, RES#, BUSY).
     * @param width           Pixels per row, a multiple of 8, 8..176 (default 176).
     * @param height          Rows, 1..296 (default 296; 264 for the 2.7inch (B) V2).
     * @param busy_timeout_ms Limit for every BUSY wait in milliseconds (default 30 000).
     */
    explicit SSD1680Minimal(CONN& connection, uint16_t width = MAX_WIDTH,
                            uint16_t height = MAX_HEIGHT, uint32_t busy_timeout_ms = 30000)
        : SSD1681Minimal<CONN>(connection, width, height, busy_timeout_ms, MAX_WIDTH, MAX_HEIGHT) {}
};
template <typename CONN> constexpr uint8_t  SSD1680Minimal<CONN>::CMD_UPDATE_CTRL1;
template <typename CONN> constexpr uint16_t SSD1680Minimal<CONN>::MAX_WIDTH;
template <typename CONN> constexpr uint16_t SSD1680Minimal<CONN>::MAX_HEIGHT;

/**
 * @brief SSD1680 black/white/red e-paper controller — full interface.
 *
 * Extends SSD1680Minimal with drawing helpers, RAM-window updates, update mode,
 * mirroring and gate scan order, gate/source/VCOM voltages, border, soft start,
 * temperature sensor, a user waveform and a raw command.
 *
 * @tparam CONN Display connection class.
 */
template <typename CONN>
class SSD1680Full : public SSD1681Full<CONN> {
public:
    typedef SSD1681Full<CONN> Base;

    explicit SSD1680Full(CONN& connection, uint16_t width = 176, uint16_t height = 296,
                         uint32_t busy_timeout_ms = 30000)
        : Base(connection, width, height, busy_timeout_ms, 176, 296) {}

    /** @brief Source output range: false = S0..S175, true = S8..S167. */
    void set_source_output_mode(bool narrow) {
        uint8_t p[2] = {0x00, static_cast<uint8_t>(narrow ? 0x80 : 0x00)};
        this->_command(0x21, p, 2);
    }
};
