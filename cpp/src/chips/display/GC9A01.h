#pragma once
#include "MipiDcsTft.h"

/**
 * @brief GC9A01 round colour TFT controller (240 x 240, 4-wire SPI) — minimal interface.
 *
 * Built on the shared MIPI DCS base (`MipiDcsTft.h`): width(), height(), fill(),
 * fill_rect(), draw_pixel(), blit(), display_on(), display_off(), set_backlight()
 * and color565(). Drawing goes straight to display RAM; there is no framebuffer.
 *
 * See `specs/display/gc9a01.md`. The connection is a display connection
 * (`specs/transport_display.md`) with no BUSY pin (pass `nullptr`).
 *
 * @tparam CONN Display connection class.
 */
template <typename CONN>
class GC9A01Minimal : public MipiTftMinimal<CONN> {
public:
    static constexpr uint16_t WIDTH  = 240;
    static constexpr uint16_t HEIGHT = 240;

    /**
     * @brief Construct the driver and run the initialization sequence.
     *
     * @param connection Display connection (CS#, D/C#, RES#; optional BL; no BUSY).
     * @param rotation   0..3, clockwise quarter turns.
     * @param mirror_x   Flip the column direction (default true, needed by the common modules).
     * @param invert     Display inversion (default true, IPS panel).
     * @param bgr        Panel colour filter is blue-green-red.
     */
    GC9A01Minimal(CONN& connection, uint8_t rotation = 0, bool mirror_x = true,
                   bool invert = true, bool bgr = true)
        : MipiTftMinimal<CONN>(connection, config(), WIDTH, HEIGHT, 0, 0, rotation, bgr, mirror_x) {
        this->begin(invert, [this] { this->init_extra(); });
    }

private:
    static MipiTftConfig config() {
        // SLPOUT may not follow SLPIN sooner than 120 ms.
        return MipiTftConfig{WIDTH, HEIGHT, PixelFormat::kRGB565, 0x55, 120, 150, 120, 120};
    }

    /** @brief Inter-register enable, power, timing and gamma values, in the order of the spec. */
    void init_extra() {
        // Records of command, parameter count, parameters. Most registers are undocumented.
        static const uint8_t table[] = {
            0xEF, 0,
            0xEB, 1, 0x14,
            0xFE, 0,
            0xEF, 0,
            0xEB, 1, 0x14,
            0x84, 1, 0x40,
            0x85, 1, 0xFF,
            0x86, 1, 0xFF,
            0x87, 1, 0xFF,
            0x88, 1, 0x0A,
            0x89, 1, 0x21,
            0x8A, 1, 0x00,
            0x8B, 1, 0x80,
            0x8C, 1, 0x01,
            0x8D, 1, 0x01,
            0x8E, 1, 0xFF,
            0x8F, 1, 0xFF,
            0xB6, 2, 0x00, 0x00,
            0x90, 4, 0x08, 0x08, 0x08, 0x08,
            0xBD, 1, 0x06,
            0xBC, 1, 0x00,
            0xFF, 3, 0x60, 0x01, 0x04,
            0xC3, 1, 0x13,
            0xC4, 1, 0x13,
            0xC9, 1, 0x22,
            0xBE, 1, 0x11,
            0xE1, 2, 0x10, 0x0E,
            0xDF, 3, 0x21, 0x0C, 0x02,
            0xF0, 6, 0x45, 0x09, 0x08, 0x08, 0x26, 0x2A,
            0xF1, 6, 0x43, 0x70, 0x72, 0x36, 0x37, 0x6F,
            0xF2, 6, 0x45, 0x09, 0x08, 0x08, 0x26, 0x2A,
            0xF3, 6, 0x43, 0x70, 0x72, 0x36, 0x37, 0x6F,
            0xED, 2, 0x1B, 0x0B,
            0xAE, 1, 0x77,
            0xCD, 1, 0x63,
            0xE8, 1, 0x34,
            0x62, 12, 0x18, 0x0D, 0x71, 0xED, 0x70, 0x70, 0x18, 0x0F, 0x71, 0xEF, 0x70, 0x70,
            0x63, 12, 0x18, 0x11, 0x71, 0xF1, 0x70, 0x70, 0x18, 0x13, 0x71, 0xF3, 0x70, 0x70,
            0x64, 7, 0x28, 0x29, 0xF1, 0x01, 0xF1, 0x00, 0x07,
            0x66, 10, 0x3C, 0x00, 0xCD, 0x67, 0x45, 0x45, 0x10, 0x00, 0x00, 0x00,
            0x67, 10, 0x00, 0x3C, 0x00, 0x00, 0x00, 0x01, 0x54, 0x10, 0x32, 0x98,
            0x74, 7, 0x10, 0x85, 0x80, 0x00, 0x00, 0x4E, 0x00,
            0x98, 2, 0x3E, 0x07,
        };
        for (size_t i = 0; i < sizeof(table); i += 2u + table[i + 1]) {
            this->_connection.sendCommand(table[i], table + i + 2, table[i + 1]);
        }
    }
};

/**
 * @brief GC9A01 — full interface.
 *
 * Adds the generic MipiTftFullOps operations and the GC9A01 brightness, dot
 * inversion, voltage and gamma settings. set_gamma_curve() is not supported.
 * Out-of-range arguments make the call do nothing.
 *
 * @tparam CONN Display connection class.
 */
template <typename CONN>
class GC9A01Full : public MipiTftFullOps<GC9A01Minimal<CONN>> {
    typedef MipiTftFullOps<GC9A01Minimal<CONN>> Ops;

public:
    static constexpr uint8_t CMD_WRDISBV = 0x51;
    static constexpr uint8_t CMD_WRCTRLD = 0x53;
    static constexpr uint8_t CMD_PWCTR2  = 0xC3;
    static constexpr uint8_t CMD_PWCTR3  = 0xC4;
    static constexpr uint8_t CMD_PWCTR4  = 0xC9;
    static constexpr uint8_t CMD_INVCTR  = 0xE8;
    static constexpr uint8_t CMD_GAMMA1  = 0xF0;
    static constexpr uint8_t CMD_GAMMA2  = 0xF1;
    static constexpr uint8_t CMD_GAMMA3  = 0xF2;
    static constexpr uint8_t CMD_GAMMA4  = 0xF3;

    /** @brief Same arguments as GC9A01Minimal. */
    GC9A01Full(CONN& connection, uint8_t rotation = 0, bool mirror_x = true,
               bool invert = true, bool bgr = true)
        : Ops(connection, rotation, mirror_x, invert, bgr) {}

    /** @brief Not supported: the GC9A01 has no predefined gamma curves; does nothing. */
    void set_gamma_curve(uint8_t curve) { (void)curve; }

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
     * @brief Panel drive inversion: 0 column, or 1, 2, 4 or 8 dot inversion.
     *
     * This is the drive scheme, not the picture inversion of set_inversion().
     */
    void set_dot_inversion(uint8_t dots) {
        uint8_t dinv;
        switch (dots) {
            case 0: dinv = 0; break;
            case 1: dinv = 1; break;
            case 2: dinv = 2; break;
            case 4: dinv = 3; break;
            case 8: dinv = 4; break;
            default: return;
        }
        this->command1(CMD_INVCTR, static_cast<uint8_t>((dinv << 4) | 0x04));
    }

    /**
     * @brief Grayscale reference voltages (0xC3, 0xC4, 0xC9).
     * @param vreg1a 0..127, VREG1A code.
     * @param vreg1b 0..127, VREG1B code.
     * @param vrh    0..63.
     */
    void set_power_control(uint8_t vreg1a, uint8_t vreg1b, uint8_t vrh) {
        if (vreg1a > 127 || vreg1b > 127 || vrh > 63) return;
        this->command1(CMD_PWCTR2, vreg1a);
        this->command1(CMD_PWCTR3, vreg1b);
        this->command1(CMD_PWCTR4, vrh);
    }

    /**
     * @brief Load the positive and negative gamma curves, 12 bytes each.
     * @param positive Sent as SET_GAMMA3 and SET_GAMMA4.
     * @param negative Sent as SET_GAMMA1 and SET_GAMMA2.
     */
    void set_gamma_table(const uint8_t positive[12], const uint8_t negative[12]) {
        if (positive == nullptr || negative == nullptr) return;
        this->send_command(CMD_GAMMA3, positive, 6);
        this->send_command(CMD_GAMMA4, positive + 6, 6);
        this->send_command(CMD_GAMMA1, negative, 6);
        this->send_command(CMD_GAMMA2, negative + 6, 6);
    }
};
