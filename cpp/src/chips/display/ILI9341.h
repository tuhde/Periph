#pragma once
#include "MipiDcsTft.h"

/**
 * @brief ILI9341 colour TFT controller (240 x 320, 4-wire SPI) — minimal interface.
 *
 * Built on the shared MIPI DCS base (`MipiDcsTft.h`): width(), height(), fill(),
 * fill_rect(), draw_pixel(), blit(), display_on(), display_off(), set_backlight()
 * and color565(). Drawing goes straight to display RAM; there is no framebuffer.
 *
 * See `specs/display/ili9341.md`. The connection is a display connection
 * (`specs/transport_display.md`) with no BUSY pin (pass `nullptr`).
 *
 * @tparam CONN Display connection class.
 */
template <typename CONN>
class ILI9341Minimal : public MipiTftMinimal<CONN> {
public:
    static constexpr uint16_t WIDTH  = 240;
    static constexpr uint16_t HEIGHT = 320;

    /**
     * @brief Construct the driver and run the initialization sequence.
     *
     * @param connection Display connection (CS#, D/C#, RES#; optional BL; no BUSY).
     * @param rotation   0..3, clockwise quarter turns.
     * @param mirror_x   Flip the column direction (default true, needed by the common modules).
     * @param invert     Display inversion (default false; IPS modules need true).
     * @param bgr        Panel colour filter is blue-green-red.
     */
    ILI9341Minimal(CONN& connection, uint8_t rotation = 0, bool mirror_x = true,
                   bool invert = false, bool bgr = true)
        : MipiTftMinimal<CONN>(connection, config(), WIDTH, HEIGHT, 0, 0, rotation, bgr, mirror_x) {
        this->begin(invert, [this] { this->init_extra(); });
    }

private:
    static MipiTftConfig config() {
        // SLPOUT may not follow SLPIN sooner than 120 ms.
        return MipiTftConfig{WIDTH, HEIGHT, PixelFormat::kRGB565, 0x55, 120, 120, 120, 120};
    }

    /** @brief Power, timing, pump and gamma values, in the order of the spec. */
    void init_extra() {
        // Records of command, parameter count, parameters.
        static const uint8_t table[] = {
            0xCF, 3, 0x00, 0xC1, 0x30,                          // power control B
            0xED, 4, 0x64, 0x03, 0x12, 0x81,                    // power-on sequence
            0xE8, 3, 0x85, 0x00, 0x78,                          // driver timing A
            0xCB, 5, 0x39, 0x2C, 0x00, 0x34, 0x02,              // power control A
            0xF7, 1, 0x20,                                      // pump ratio
            0xEA, 2, 0x00, 0x00,                                // driver timing B
            0xC0, 1, 0x23,                                      // PWCTR1
            0xC1, 1, 0x10,                                      // PWCTR2
            0xC5, 2, 0x3E, 0x28,                                // VMCTR1
            0xC7, 1, 0x86,                                      // VMCTR2
            0xB1, 2, 0x00, 0x18,                                // FRMCTR1
            0xB6, 3, 0x08, 0x82, 0x27,                          // DFUNCTR
            0xF2, 1, 0x00,                                      // 3GAMMA off
            0x26, 1, 0x01,                                      // GAMSET
            0xE0, 15, 0x0F, 0x31, 0x2B, 0x0C, 0x0E, 0x08, 0x4E, 0xF1,
                      0x37, 0x07, 0x10, 0x03, 0x0E, 0x09, 0x00,  // PGAMCTRL
            0xE1, 15, 0x00, 0x0E, 0x14, 0x03, 0x11, 0x07, 0x31, 0xC1,
                      0x48, 0x08, 0x0F, 0x0C, 0x31, 0x36, 0x0F,  // NGAMCTRL
        };
        for (size_t i = 0; i < sizeof(table); i += 2u + table[i + 1]) {
            this->_connection.sendCommand(table[i], table + i + 2, table[i + 1]);
        }
    }
};

/**
 * @brief ILI9341 — full interface.
 *
 * Adds the generic MipiTftFullOps operations and the ILI9341 brightness, frame
 * rate, inversion control, voltage and gamma settings. Out-of-range arguments
 * make the call do nothing.
 *
 * @tparam CONN Display connection class.
 */
template <typename CONN>
class ILI9341Full : public MipiTftFullOps<ILI9341Minimal<CONN>> {
    typedef MipiTftFullOps<ILI9341Minimal<CONN>> Ops;

public:
    static constexpr uint8_t CMD_WRDISBV  = 0x51;
    static constexpr uint8_t CMD_WRCTRLD  = 0x53;
    static constexpr uint8_t CMD_WRCABC   = 0x55;
    static constexpr uint8_t CMD_FRMCTR1  = 0xB1;
    static constexpr uint8_t CMD_INVTR    = 0xB4;
    static constexpr uint8_t CMD_PWCTR1   = 0xC0;
    static constexpr uint8_t CMD_PWCTR2   = 0xC1;
    static constexpr uint8_t CMD_VMCTR1   = 0xC5;
    static constexpr uint8_t CMD_VMCTR2   = 0xC7;
    static constexpr uint8_t CMD_PGAMCTRL = 0xE0;
    static constexpr uint8_t CMD_NGAMCTRL = 0xE1;

    /** @brief Same arguments as ILI9341Minimal. */
    ILI9341Full(CONN& connection, uint8_t rotation = 0, bool mirror_x = true,
                bool invert = false, bool bgr = true)
        : Ops(connection, rotation, mirror_x, invert, bgr) {}

    /**
     * @brief Display brightness 0..255 on the LEDPWM pin, with brightness control enabled.
     *
     * Only visible if the module drives its backlight from LEDPWM.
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
     * @brief Frame rate in normal mode: 615 kHz / (rtna * 2^diva * 324).
     * @param rtna Clocks per line, 16..31.
     * @param diva Clock divider exponent, 0..3.
     */
    void set_frame_rate(uint8_t rtna, uint8_t diva = 0) {
        if (rtna < 16 || rtna > 31 || diva > 3) return;
        const uint8_t params[2] = {diva, rtna};
        this->send_command(CMD_FRMCTR1, params, sizeof(params));
    }

    /**
     * @brief Line/column or frame inversion of the panel drive per mode (INVTR).
     *
     * This is the drive scheme, not the picture inversion of set_inversion().
     */
    void set_inversion_control(bool normal, bool idle, bool partial) {
        this->command1(CMD_INVTR, static_cast<uint8_t>((normal ? 0x04 : 0) | (idle ? 0x02 : 0)
                                                       | (partial ? 0x01 : 0)));
    }

    /**
     * @brief Grayscale voltage and step-up factors (PWCTR1, PWCTR2).
     * @param vrh 3..63, GVDD = 3.00 V + 0.05 V * (vrh - 3).
     * @param bt  0..3.
     */
    void set_power_control(uint8_t vrh, uint8_t bt) {
        if (vrh < 3 || vrh > 63 || bt > 3) return;
        this->command1(CMD_PWCTR1, vrh);
        this->command1(CMD_PWCTR2, static_cast<uint8_t>(0x10 | bt));
    }

    /**
     * @brief VCOM levels (VMCTR1).
     * @param vmh 0..127, VCOMH = 2.700 V + 0.025 V * vmh.
     * @param vml 0..100, VCOML = -2.500 V + 0.025 V * vml.
     */
    void set_vcom(uint8_t vmh, uint8_t vml) {
        if (vmh > 127 || vml > 100) return;
        const uint8_t params[2] = {vmh, vml};
        this->send_command(CMD_VMCTR1, params, sizeof(params));
    }

    /** @brief Shift VCOMH and VCOML by -63..63 steps of 25 mV (VMCTR2). */
    void set_vcom_offset(int8_t offset) {
        if (offset < -63 || offset > 63) return;
        this->command1(CMD_VMCTR2, static_cast<uint8_t>(0x80 | (offset + 64)));
    }

    /** @brief Load the positive and negative gamma curves, 15 bytes each. */
    void set_gamma_table(const uint8_t positive[15], const uint8_t negative[15]) {
        if (positive == nullptr || negative == nullptr) return;
        this->send_command(CMD_PGAMCTRL, positive, 15);
        this->send_command(CMD_NGAMCTRL, negative, 15);
    }
};
