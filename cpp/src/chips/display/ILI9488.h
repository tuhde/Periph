#pragma once
#include "MipiDcsTft.h"

/**
 * @brief ILI9488 colour TFT controller (320 x 480, 4-wire SPI) — minimal interface.
 *
 * Built on the shared MIPI DCS base (`MipiDcsTft.h`): width(), height(), fill(),
 * fill_rect(), draw_pixel(), blit(), display_on(), display_off(), set_backlight()
 * and color565(). Drawing goes straight to display RAM; there is no framebuffer.
 * Over SPI the chip only takes 18-bit pixels: the API stays RGB565 and the
 * display connection converts to three bytes per pixel.
 *
 * See `specs/display/ili9488.md`. The connection is a display connection
 * (`specs/transport_display.md`) with no BUSY pin (pass `nullptr`).
 *
 * @tparam CONN Display connection class.
 */
template <typename CONN>
class ILI9488Minimal : public MipiTftMinimal<CONN> {
public:
    static constexpr uint16_t WIDTH  = 320;
    static constexpr uint16_t HEIGHT = 480;

    /**
     * @brief Construct the driver and run the initialization sequence.
     *
     * @param connection Display connection (CS#, D/C#, RES#; optional BL; no BUSY).
     * @param rotation   0..3, clockwise quarter turns.
     * @param mirror_x   Flip the column direction (default true, needed by the common modules).
     * @param invert     Display inversion (default false; IPS modules need true).
     * @param bgr        Panel colour filter is blue-green-red.
     */
    ILI9488Minimal(CONN& connection, uint8_t rotation = 0, bool mirror_x = true,
                   bool invert = false, bool bgr = true)
        : MipiTftMinimal<CONN>(connection, config(), WIDTH, HEIGHT, 0, 0, rotation, bgr, mirror_x) {
        this->begin(invert, [this] { this->init_extra(); });
    }

private:
    static MipiTftConfig config() {
        // SLPOUT may not follow SLPIN sooner than 120 ms.
        return MipiTftConfig{WIDTH, HEIGHT, PixelFormat::kRGB666, 0x66, 120, 120, 120, 120};
    }

    /** @brief Panel, power and gamma values, in the order of the spec. */
    void init_extra() {
        // Records of command, parameter count, parameters.
        static const uint8_t table[] = {
            0xE0, 15, 0x00, 0x03, 0x09, 0x08, 0x16, 0x0A, 0x3F, 0x78,
                      0x4C, 0x09, 0x0A, 0x08, 0x16, 0x1A, 0x0F,  // PGAMCTRL
            0xE1, 15, 0x00, 0x16, 0x19, 0x03, 0x0F, 0x05, 0x32, 0x45,
                      0x46, 0x04, 0x0E, 0x0D, 0x35, 0x37, 0x0F,  // NGAMCTRL
            0xC0, 2, 0x17, 0x15,                                // PWCTRL1
            0xC1, 1, 0x41,                                      // PWCTRL2
            0xC5, 3, 0x00, 0x12, 0x80,                          // VMCTRL
            0xB0, 1, 0x00,                                      // IFMODE
            0xB1, 1, 0xA0,                                      // FRMCTR1
            0xB4, 1, 0x02,                                      // INVTR
            0xB6, 3, 0x02, 0x02, 0x3B,                          // DISCTRL
            0xB7, 1, 0xC6,                                      // ETMOD
            0xF7, 4, 0xA9, 0x51, 0x2C, 0x82,                    // Adjust control 3
        };
        for (size_t i = 0; i < sizeof(table); i += 2u + table[i + 1]) {
            this->_connection.sendCommand(table[i], table + i + 2, table[i + 1]);
        }
    }
};

/**
 * @brief ILI9488 — full interface.
 *
 * Adds the generic MipiTftFullOps operations and the ILI9488 brightness, frame
 * rate, inversion, voltage and gamma settings. set_gamma_curve() is not
 * supported. Out-of-range arguments make the call do nothing.
 *
 * @tparam CONN Display connection class.
 */
template <typename CONN>
class ILI9488Full : public MipiTftFullOps<ILI9488Minimal<CONN>> {
    typedef MipiTftFullOps<ILI9488Minimal<CONN>> Ops;

public:
    static constexpr uint8_t CMD_WRDISBV  = 0x51;
    static constexpr uint8_t CMD_WRCTRLD  = 0x53;
    static constexpr uint8_t CMD_WRCABC   = 0x55;
    static constexpr uint8_t CMD_FRMCTR1  = 0xB1;
    static constexpr uint8_t CMD_INVTR    = 0xB4;
    static constexpr uint8_t CMD_PWCTRL1  = 0xC0;
    static constexpr uint8_t CMD_PWCTRL2  = 0xC1;
    static constexpr uint8_t CMD_VMCTRL   = 0xC5;
    static constexpr uint8_t CMD_PGAMCTRL = 0xE0;
    static constexpr uint8_t CMD_NGAMCTRL = 0xE1;

    /** @brief Same arguments as ILI9488Minimal. */
    ILI9488Full(CONN& connection, uint8_t rotation = 0, bool mirror_x = true,
                bool invert = false, bool bgr = true)
        : Ops(connection, rotation, mirror_x, invert, bgr) {}

    /** @brief Not supported: the ILI9488 has no predefined gamma curves; does nothing. */
    void set_gamma_curve(uint8_t curve) { (void)curve; }

    /**
     * @brief Display brightness 0..255 on the PWM output, with brightness control enabled.
     *
     * Only visible if the module drives its backlight from the chip's PWM output.
     */
    void set_brightness(uint8_t value) {
        this->command1(CMD_WRDISBV, value);
        this->command1(CMD_WRCTRLD, 0x24);
    }

    /** @brief Content-adaptive brightness: 0 off, 1 user interface, 2 still picture, 3 moving image. */
    void set_content_adaptive(uint8_t mode) {
        if (mode > 3) return;
        this->command1(CMD_WRCABC, mode);
    }

    /**
     * @brief Frame rate in normal mode; the defaults give the initialisation rate of 60.76 Hz.
     *
     * @param frs  Frame rate step, 0..15.
     * @param diva Clock divider exponent, 0..3.
     * @param rtna Clocks per line, 16..31.
     */
    void set_frame_rate(uint8_t frs = 10, uint8_t diva = 0, uint8_t rtna = 17) {
        if (frs > 15 || diva > 3 || rtna < 16 || rtna > 31) return;
        const uint8_t params[2] = {static_cast<uint8_t>((frs << 4) | diva), rtna};
        this->send_command(CMD_FRMCTR1, params, sizeof(params));
    }

    /**
     * @brief Panel drive inversion: 0 column, 1 or 2 dot inversion.
     *
     * This is the drive scheme, not the picture inversion of set_inversion().
     */
    void set_dot_inversion(uint8_t dots) {
        if (dots > 2) return;
        this->command1(CMD_INVTR, dots);
    }

    /**
     * @brief Gamma reference voltages and step-up factors.
     * @param vrh1 1..31, positive gamma reference voltage step.
     * @param vrh2 1..31, negative gamma reference voltage step.
     * @param bt   0, 1 or 3..7, step-up factor setting.
     */
    void set_power_control(uint8_t vrh1, uint8_t vrh2, uint8_t bt) {
        if (vrh1 < 1 || vrh1 > 31 || vrh2 < 1 || vrh2 > 31 || bt == 2 || bt > 7) return;
        const uint8_t params[2] = {vrh1, vrh2};
        this->send_command(CMD_PWCTRL1, params, sizeof(params));
        this->command1(CMD_PWCTRL2, static_cast<uint8_t>(0x40 | bt));
    }

    /**
     * @brief VCOM level: -2 V + 0.015625 V * vcm.
     * @param vcm 0..128.
     */
    void set_vcom(uint8_t vcm) {
        if (vcm > 128) return;
        const uint8_t params[3] = {0x00, vcm, 0x80};
        this->send_command(CMD_VMCTRL, params, sizeof(params));
    }

    /** @brief Load the positive and negative gamma curves, 15 bytes each. */
    void set_gamma_table(const uint8_t positive[15], const uint8_t negative[15]) {
        if (positive == nullptr || negative == nullptr) return;
        this->send_command(CMD_PGAMCTRL, positive, 15);
        this->send_command(CMD_NGAMCTRL, negative, 15);
    }
};
