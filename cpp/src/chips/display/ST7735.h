#pragma once
#include "MipiDcsTft.h"

/** @brief Panel preset of an ST7735 module: size, controller RAM, offsets, colour order, inversion. */
enum class ST7735Panel : uint8_t {
    kGreen128x160 = 0, ///< 1.8" green tab (default).
    kRed128x160,       ///< 1.8" red tab.
    kBlack128x160,     ///< 1.8" black tab.
    kGreen128x128,     ///< 1.44" green tab.
    kMini80x160,       ///< Older 0.96" module.
    kMini80x160Ips,    ///< 0.96" IPS module.
};

/**
 * @brief ST7735 colour TFT controller (up to 132 x 162, 4-wire SPI) — minimal interface.
 *
 * Built on the shared MIPI DCS base (`MipiDcsTft.h`): width(), height(), fill(),
 * fill_rect(), draw_pixel(), blit(), display_on(), display_off(), set_backlight()
 * and color565(). Drawing goes straight to display RAM; there is no framebuffer.
 *
 * See `specs/display/st7735.md`. The connection is a display connection
 * (`specs/transport_display.md`) with no BUSY pin (pass `nullptr`).
 *
 * @tparam CONN Display connection class.
 */
template <typename CONN>
class ST7735Minimal : public MipiTftMinimal<CONN> {
public:
    /**
     * @brief Construct the driver and run the initialization sequence.
     *
     * @param connection Display connection (CS#, D/C#, RES#; optional BL; no BUSY).
     * @param panel      Panel preset (default: 1.8" green tab).
     * @param rotation   0..3, clockwise quarter turns.
     * @param width      Panel columns in rotation 0; 0 takes the preset's.
     * @param height     Panel rows in rotation 0; 0 takes the preset's.
     * @param x_offset   RAM column of the first visible pixel; -1 takes the preset's,
     *                   or centres a panel of a custom size.
     * @param y_offset   RAM row of the first visible pixel; -1 as for @p x_offset.
     * @param invert     1 inversion on, 0 off, -1 the preset's.
     * @param bgr        1 blue-green-red colour filter, 0 red-green-blue, -1 the preset's.
     */
    ST7735Minimal(CONN& connection, ST7735Panel panel = ST7735Panel::kGreen128x160, uint8_t rotation = 0,
                  uint16_t width = 0, uint16_t height = 0, int16_t x_offset = -1, int16_t y_offset = -1,
                  int8_t invert = -1, int8_t bgr = -1)
        : MipiTftMinimal<CONN>(connection, config(preset(panel)),
                               width != 0 ? width : preset(panel).width,
                               height != 0 ? height : preset(panel).height,
                               offset(x_offset, preset(panel).x_offset, preset(panel), width, height),
                               offset(y_offset, preset(panel).y_offset, preset(panel), width, height),
                               rotation, bgr < 0 ? preset(panel).bgr : bgr != 0) {
        this->begin(invert < 0 ? preset(panel).invert : invert != 0, [this] { init_vendor(); });
    }

private:
    struct Preset {
        uint16_t width, height, ram_width, ram_height;
        int16_t  x_offset, y_offset;
        bool     bgr, invert;
    };

    static Preset preset(ST7735Panel panel) {
        switch (panel) {
            case ST7735Panel::kRed128x160:    return Preset{128, 160, 128, 160, 0, 0, true, false};
            case ST7735Panel::kBlack128x160:  return Preset{128, 160, 128, 160, 0, 0, false, false};
            case ST7735Panel::kGreen128x128:  return Preset{128, 128, 132, 132, 2, 1, true, false};
            case ST7735Panel::kMini80x160:    return Preset{80, 160, 128, 160, 24, 0, false, false};
            case ST7735Panel::kMini80x160Ips: return Preset{80, 160, 132, 162, 26, 1, true, true};
            default:                          return Preset{128, 160, 132, 162, 2, 1, true, false};
        }
    }

    static int16_t offset(int16_t given, int16_t from_preset, const Preset& p, uint16_t width, uint16_t height) {
        if (given >= 0) return given;
        bool preset_size = (width == 0 || width == p.width) && (height == 0 || height == p.height);
        return preset_size ? from_preset : -1;
    }

    static MipiTftConfig config(const Preset& p) {
        return MipiTftConfig{p.ram_width, p.ram_height, PixelFormat::kRGB565, 0x55, 120, 120, 120, 120};
    }

    void init_vendor() {
        static const uint8_t frame[6] = {0x01, 0x2C, 0x2D, 0x01, 0x2C, 0x2D};
        static const uint8_t pwctr1[3] = {0xA2, 0x02, 0x84};
        static const uint8_t pwctr3[2] = {0x0A, 0x00};
        static const uint8_t pwctr4[2] = {0x8A, 0x2A};
        static const uint8_t pwctr5[2] = {0x8A, 0xEE};
        static const uint8_t positive[16] = {0x02, 0x1C, 0x07, 0x12, 0x37, 0x32, 0x29, 0x2D,
                                             0x29, 0x25, 0x2B, 0x39, 0x00, 0x01, 0x03, 0x10};
        static const uint8_t negative[16] = {0x03, 0x1D, 0x07, 0x06, 0x2E, 0x2C, 0x29, 0x2D,
                                             0x2E, 0x2E, 0x37, 0x3F, 0x00, 0x00, 0x02, 0x10};
        params(0xB1, frame, 3);
        params(0xB2, frame, 3);
        params(0xB3, frame, 6);
        this->command1(0xB4, 0x07);
        params(0xC0, pwctr1, 3);
        this->command1(0xC1, 0xC5);
        params(0xC2, pwctr3, 2);
        params(0xC3, pwctr4, 2);
        params(0xC4, pwctr5, 2);
        this->command1(0xC5, 0x0E);
        params(0xE0, positive, 16);
        params(0xE1, negative, 16);
    }

    void params(uint8_t cmd, const uint8_t* data, size_t len) {
        this->_connection.sendCommand(cmd, data, len);
    }
};

/**
 * @brief ST7735 — full interface.
 *
 * Adds the generic MipiTftFullOps operations and the ST7735 frame rate, inversion
 * type, voltage and gamma settings. Out-of-range arguments make the call do nothing.
 *
 * @tparam CONN Display connection class.
 */
template <typename CONN>
class ST7735Full : public MipiTftFullOps<ST7735Minimal<CONN>> {
    typedef MipiTftFullOps<ST7735Minimal<CONN>> Ops;

public:
    static constexpr uint8_t CMD_FRMCTR1 = 0xB1;
    static constexpr uint8_t CMD_INVCTR  = 0xB4;
    static constexpr uint8_t CMD_PWCTR1  = 0xC0;
    static constexpr uint8_t CMD_PWCTR2  = 0xC1;
    static constexpr uint8_t CMD_VMCTR1  = 0xC5;
    static constexpr uint8_t CMD_GMCTRP1 = 0xE0;
    static constexpr uint8_t CMD_GMCTRN1 = 0xE1;

    /** @brief Same arguments as ST7735Minimal. */
    ST7735Full(CONN& connection, ST7735Panel panel = ST7735Panel::kGreen128x160, uint8_t rotation = 0,
               uint16_t width = 0, uint16_t height = 0, int16_t x_offset = -1, int16_t y_offset = -1,
               int8_t invert = -1, int8_t bgr = -1)
        : Ops(connection, panel, rotation, width, height, x_offset, y_offset, invert, bgr) {}

    /**
     * @brief Frame rate in normal mode: 850 kHz / ((2 * rtna + 40) * (lines + front + back + 2)).
     * @param rtna  0..15.
     * @param front Front porch in lines, 1..63.
     * @param back  Back porch in lines, 1..63.
     */
    void set_frame_rate(uint8_t rtna, uint8_t front = 44, uint8_t back = 45) {
        if (rtna > 15 || front < 1 || front > 63 || back < 1 || back > 63) return;
        const uint8_t params[3] = {rtna, front, back};
        this->send_command(CMD_FRMCTR1, params, sizeof(params));
    }

    /** @brief Column (true) or dot (false) inversion in normal, idle and partial mode. */
    void set_inversion_control(bool normal, bool idle, bool partial) {
        this->command1(CMD_INVCTR, static_cast<uint8_t>((normal ? 4 : 0) | (idle ? 2 : 0) | (partial ? 1 : 0)));
    }

    /**
     * @brief Analog supply and grayscale reference levels (PWCTR1).
     * @param avdd 0..7, AVDD = 4.5 V + 0.1 V * avdd.
     * @param vrhp 0..31, GVDD = 4.7 V - 0.05 V * vrhp.
     * @param vrhn 0..31, GVCL = -4.7 V + 0.05 V * vrhn.
     */
    void set_power_control(uint8_t avdd, uint8_t vrhp, uint8_t vrhn) {
        if (avdd > 7 || vrhp > 31 || vrhn > 31) return;
        const uint8_t params[3] = {static_cast<uint8_t>((avdd << 5) | vrhp), vrhn, 0x84};
        this->send_command(CMD_PWCTR1, params, sizeof(params));
    }

    /** @brief Gate supply levels (PWCTR2): vgh25 0..3, vgl 0..3, vgh 0..2. */
    void set_gate_voltage(uint8_t vgh25, uint8_t vgl, uint8_t vgh) {
        if (vgh25 > 3 || vgl > 3 || vgh > 2) return;
        this->command1(CMD_PWCTR2, static_cast<uint8_t>((vgh25 << 6) | (vgl << 2) | vgh));
    }

    /** @brief VCOM = -(0.425 V + 0.025 V * code), code 0..63. */
    void set_vcom(uint8_t code) {
        if (code > 63) return;
        this->command1(CMD_VMCTR1, code);
    }

    /** @brief Load the positive and negative gamma curves, 16 bytes each. */
    void set_gamma_table(const uint8_t positive[16], const uint8_t negative[16]) {
        if (positive == nullptr || negative == nullptr) return;
        this->send_command(CMD_GMCTRP1, positive, 16);
        this->send_command(CMD_GMCTRN1, negative, 16);
    }
};
