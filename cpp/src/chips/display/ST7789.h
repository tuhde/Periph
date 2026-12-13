#pragma once
#include "MipiDcsTft.h"

/**
 * @brief ST7789 colour TFT controller (up to 240 x 320, 4-wire SPI) — minimal interface.
 *
 * Built on the shared MIPI DCS base (`MipiDcsTft.h`): width(), height(), fill(),
 * fill_rect(), draw_pixel(), blit(), display_on(), display_off(), set_backlight()
 * and color565(). Drawing goes straight to display RAM; there is no framebuffer.
 *
 * See `specs/display/st7789.md`. The connection is a display connection
 * (`specs/transport_display.md`) with no BUSY pin (pass `nullptr`).
 *
 * @tparam CONN Display connection class.
 */
template <typename CONN>
class ST7789Minimal : public MipiTftMinimal<CONN> {
public:
    static constexpr uint16_t WIDTH      = 240;
    static constexpr uint16_t HEIGHT     = 320;
    static constexpr uint16_t RAM_WIDTH  = 240;
    static constexpr uint16_t RAM_HEIGHT = 320;

    /**
     * @brief Construct the driver and run the initialization sequence.
     *
     * @param connection Display connection (CS#, D/C#, RES#; optional BL; no BUSY).
     * @param width      Panel columns in rotation 0 (default 240).
     * @param height     Panel rows in rotation 0 (default 320).
     * @param x_offset   RAM column of the first visible pixel; -1 centres the panel.
     * @param y_offset   RAM row of the first visible pixel; -1 centres the panel
     *                   (0 for the 240 x 240 panel).
     * @param rotation   0..3, clockwise quarter turns.
     * @param invert     Display inversion (default true, needed by the common IPS modules).
     * @param bgr        Panel colour filter is blue-green-red.
     */
    ST7789Minimal(CONN& connection, uint16_t width = WIDTH, uint16_t height = HEIGHT,
                  int16_t x_offset = -1, int16_t y_offset = -1, uint8_t rotation = 0,
                  bool invert = true, bool bgr = false)
        : MipiTftMinimal<CONN>(connection, config(), width, height, x_offset,
                               y_offset < 0 && width == 240 && height == 240 ? 0 : y_offset,
                               rotation, bgr) {
        this->begin(invert, [] {});
    }

private:
    static MipiTftConfig config() {
        return MipiTftConfig{RAM_WIDTH, RAM_HEIGHT, PixelFormat::kRGB565, 0x55, 120, 120, 120, 5};
    }
};

/**
 * @brief ST7789 — full interface.
 *
 * Adds the generic MipiTftFullOps operations and the ST7789 brightness, frame
 * rate, voltage and gamma settings. Out-of-range arguments make the call do nothing.
 *
 * @tparam CONN Display connection class.
 */
template <typename CONN>
class ST7789Full : public MipiTftFullOps<ST7789Minimal<CONN>> {
    typedef MipiTftFullOps<ST7789Minimal<CONN>> Ops;

public:
    static constexpr uint8_t CMD_WRDISBV   = 0x51;
    static constexpr uint8_t CMD_WRCTRLD   = 0x53;
    static constexpr uint8_t CMD_WRCACE    = 0x55;
    static constexpr uint8_t CMD_PORCTRL   = 0xB2;
    static constexpr uint8_t CMD_GCTRL     = 0xB7;
    static constexpr uint8_t CMD_VCOMS     = 0xBB;
    static constexpr uint8_t CMD_VDVVRHEN  = 0xC2;
    static constexpr uint8_t CMD_VRHS      = 0xC3;
    static constexpr uint8_t CMD_VDVS      = 0xC4;
    static constexpr uint8_t CMD_FRCTRL2   = 0xC6;
    static constexpr uint8_t CMD_PWCTRL1   = 0xD0;
    static constexpr uint8_t CMD_PVGAMCTRL = 0xE0;
    static constexpr uint8_t CMD_NVGAMCTRL = 0xE1;

    /** @brief Same arguments as ST7789Minimal. */
    ST7789Full(CONN& connection, uint16_t width = 240, uint16_t height = 320,
               int16_t x_offset = -1, int16_t y_offset = -1, uint8_t rotation = 0,
               bool invert = true, bool bgr = false)
        : Ops(connection, width, height, x_offset, y_offset, rotation, invert, bgr) {}

    /**
     * @brief Display brightness 0..255 on the LEDPWM pin, with brightness control enabled.
     *
     * Only visible if the module drives its backlight from LEDPWM.
     */
    void set_brightness(uint8_t value) {
        this->command1(CMD_WRDISBV, value);
        this->command1(CMD_WRCTRLD, 0x24);
    }

    /**
     * @brief Content-adaptive brightness and colour enhancement.
     * @param mode        0 off, 1 user interface, 2 still picture, 3 moving image.
     * @param enhancement Colour enhancement 0, 1 or 3; -1 leaves it disabled.
     */
    void set_content_adaptive(uint8_t mode, int8_t enhancement = -1) {
        if (mode > 3 || (enhancement != -1 && enhancement != 0 && enhancement != 1 && enhancement != 3)) return;
        uint8_t value = mode;
        if (enhancement >= 0) value = static_cast<uint8_t>(value | 0x80 | (enhancement << 4));
        this->command1(CMD_WRCACE, value);
    }

    /**
     * @brief Frame rate in normal mode: 10 MHz / ((320 + front + back) * (250 + 16 * rtn)).
     * @param rtn              0..31 (0 = 119 Hz, 15 = 60 Hz, 31 = 39 Hz at the default porches).
     * @param column_inversion Column instead of dot inversion.
     */
    void set_frame_rate(uint8_t rtn, bool column_inversion = false) {
        if (rtn > 31) return;
        this->command1(CMD_FRCTRL2, static_cast<uint8_t>((column_inversion ? 0xE0 : 0x00) | rtn));
    }

    /** @brief Back and front porch in lines, 1..127 each. */
    void set_porch(uint8_t back, uint8_t front) {
        if (back < 1 || back > 127 || front < 1 || front > 127) return;
        const uint8_t params[5] = {back, front, 0x00, 0x33, 0x33};
        this->send_command(CMD_PORCTRL, params, sizeof(params));
    }

    /** @brief Gate high / low voltage codes 0..7 (GCTRL). */
    void set_gate_voltage(uint8_t vgh, uint8_t vgl) {
        if (vgh > 7 || vgl > 7) return;
        this->command1(CMD_GCTRL, static_cast<uint8_t>((vgh << 4) | vgl));
    }

    /** @brief VCOM = 0.1 V + 0.025 V * code, code 0..63. */
    void set_vcom(uint8_t code) {
        if (code > 63) return;
        this->command1(CMD_VCOMS, code);
    }

    /** @brief Grayscale voltage level VRH from the register, code 0..39. */
    void set_vrh(uint8_t code) {
        if (code > 39) return;
        enable_vrh_registers();
        this->command1(CMD_VRHS, code);
    }

    /** @brief VDV = 0.025 V * (code - 32) from the register, code 0..63. */
    void set_vdv(uint8_t code) {
        if (code > 63) return;
        enable_vrh_registers();
        this->command1(CMD_VDVS, code);
    }

    /** @brief Analog supply levels (PWCTRL1): avdd 0..2, avcl 0..2, vds 0..3. */
    void set_power_control(uint8_t avdd, uint8_t avcl, uint8_t vds) {
        if (avdd > 2 || avcl > 2 || vds > 3) return;
        const uint8_t params[2] = {0xA4, static_cast<uint8_t>((avdd << 6) | (avcl << 4) | vds)};
        this->send_command(CMD_PWCTRL1, params, sizeof(params));
    }

    /** @brief Load the positive and negative gamma curves, 14 bytes each. */
    void set_gamma_table(const uint8_t positive[14], const uint8_t negative[14]) {
        if (positive == nullptr || negative == nullptr) return;
        this->send_command(CMD_PVGAMCTRL, positive, 14);
        this->send_command(CMD_NVGAMCTRL, negative, 14);
    }

private:
    void enable_vrh_registers() {
        const uint8_t params[2] = {0x01, 0xFF};
        this->send_command(CMD_VDVVRHEN, params, sizeof(params));
    }
};
