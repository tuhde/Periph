#pragma once
#include "MipiDcsTft.h"

/**
 * @brief ST7796S colour TFT controller (320 x 480, 4-wire SPI) — minimal interface.
 *
 * Built on the shared MIPI DCS base (`MipiDcsTft.h`): width(), height(), fill(),
 * fill_rect(), draw_pixel(), blit(), display_on(), display_off(), set_backlight()
 * and color565(). Drawing goes straight to display RAM; there is no framebuffer.
 *
 * See `specs/display/st7796s.md`. The connection is a display connection
 * (`specs/transport_display.md`) with no BUSY pin (pass `nullptr`).
 *
 * @tparam CONN Display connection class.
 */
template <typename CONN>
class ST7796SMinimal : public MipiTftMinimal<CONN> {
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
    ST7796SMinimal(CONN& connection, uint8_t rotation = 0, bool mirror_x = true,
                   bool invert = false, bool bgr = true)
        : MipiTftMinimal<CONN>(connection, config(), WIDTH, HEIGHT, 0, 0, rotation, bgr, mirror_x) {
        this->begin(invert, [this] { this->init_extra(); });
    }

private:
    static MipiTftConfig config() {
        // SLPOUT may not follow SLPIN sooner than 120 ms.
        return MipiTftConfig{WIDTH, HEIGHT, PixelFormat::kRGB565, 0x55, 120, 120, 120, 120};
    }

    /** @brief Panel, power and gamma values, in the order of the spec, with the command set unlocked. */
    void init_extra() {
        // Records of command, parameter count, parameters.
        static const uint8_t table[] = {
            0xF0, 1, 0xC3,                                      // CSCON unlock
            0xF0, 1, 0x96,
            0xB4, 1, 0x01,                                      // DIC
            0xB6, 3, 0x80, 0x02, 0x3B,                          // DFC
            0xE8, 8, 0x40, 0x8A, 0x00, 0x00, 0x29, 0x19, 0xA5, 0x33,  // DOCA
            0xC1, 1, 0x06,                                      // PWR2
            0xC2, 1, 0xA7,                                      // PWR3
            0xC5, 1, 0x18,                                      // VCMPCTL
            0xE0, 14, 0xF0, 0x09, 0x0B, 0x06, 0x04, 0x15, 0x2F,
                      0x54, 0x42, 0x3C, 0x17, 0x14, 0x18, 0x1B,  // PGC
            0xE1, 14, 0xE0, 0x09, 0x0B, 0x06, 0x04, 0x03, 0x2B,
                      0x43, 0x42, 0x3B, 0x16, 0x14, 0x17, 0x1B,  // NGC
            0xF0, 1, 0x3C,                                      // CSCON lock
            0xF0, 1, 0x69,
        };
        for (size_t i = 0; i < sizeof(table); i += 2u + table[i + 1]) {
            this->_connection.sendCommand(table[i], table + i + 2, table[i + 1]);
        }
    }
};

/**
 * @brief ST7796S — full interface.
 *
 * Adds the generic MipiTftFullOps operations and the ST7796S brightness, frame
 * rate, inversion, voltage and gamma settings. set_gamma_curve() is not
 * supported. Out-of-range arguments make the call do nothing. The calls that
 * write a locked register unlock the command set and lock it again.
 *
 * @tparam CONN Display connection class.
 */
template <typename CONN>
class ST7796SFull : public MipiTftFullOps<ST7796SMinimal<CONN>> {
    typedef MipiTftFullOps<ST7796SMinimal<CONN>> Ops;

public:
    static constexpr uint8_t CMD_WRDISBV   = 0x51;
    static constexpr uint8_t CMD_WRCTRLD   = 0x53;
    static constexpr uint8_t CMD_WRCABC    = 0x55;
    static constexpr uint8_t CMD_FRMCTR1   = 0xB1;
    static constexpr uint8_t CMD_DIC       = 0xB4;
    static constexpr uint8_t CMD_PWR1      = 0xC0;
    static constexpr uint8_t CMD_PWR2      = 0xC1;
    static constexpr uint8_t CMD_VCMPCTL   = 0xC5;
    static constexpr uint8_t CMD_VCMOFFSET = 0xC6;
    static constexpr uint8_t CMD_PGC       = 0xE0;
    static constexpr uint8_t CMD_NGC       = 0xE1;
    static constexpr uint8_t CMD_CSCON     = 0xF0;

    /** @brief Same arguments as ST7796SMinimal. */
    ST7796SFull(CONN& connection, uint8_t rotation = 0, bool mirror_x = true,
                bool invert = false, bool bgr = true)
        : Ops(connection, rotation, mirror_x, invert, bgr) {}

    /** @brief Not supported: the ST7796S has no predefined gamma curves; does nothing. */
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
     * @brief Frame rate in normal mode: 10 MHz / ((168 + rtna + 32 * (15 - frs)) * 484) / 2^diva.
     *
     * The defaults give 60 Hz.
     *
     * @param frs  Frame rate step, 0..15.
     * @param rtna Extra clocks per line, 0..31.
     * @param diva Clock divider exponent, 0..3.
     */
    void set_frame_rate(uint8_t frs = 10, uint8_t rtna = 16, uint8_t diva = 0) {
        if (frs > 15 || rtna > 31 || diva > 3) return;
        const uint8_t params[2] = {static_cast<uint8_t>((frs << 4) | diva), rtna};
        send_protected(CMD_FRMCTR1, params, sizeof(params));
    }

    /**
     * @brief Panel drive inversion: 0 column, 1 or 2 dot inversion.
     *
     * This is the drive scheme, not the picture inversion of set_inversion().
     */
    void set_dot_inversion(uint8_t dots) {
        if (dots > 2) return;
        send_protected(CMD_DIC, &dots, 1);
    }

    /**
     * @brief Grayscale reference voltage: VAP = 3.55 V + 0.05 V * vrh + VCOM.
     * @param vrh 0..39.
     */
    void set_power_control(uint8_t vrh) {
        if (vrh > 39) return;
        send_protected(CMD_PWR2, &vrh, 1);
    }

    /**
     * @brief Gate driver voltages.
     * @param vghs 0..7, VGH step.
     * @param vgls 0..7, VGL step.
     */
    void set_gate_voltages(uint8_t vghs, uint8_t vgls) {
        if (vghs > 7 || vgls > 7) return;
        const uint8_t params[2] = {0x80, static_cast<uint8_t>((vghs << 4) | vgls)};
        send_protected(CMD_PWR1, params, sizeof(params));
    }

    /**
     * @brief VCOM level: 0.300 V + 0.025 V * vcmp.
     * @param vcmp 0..63.
     */
    void set_vcom(uint8_t vcmp) {
        if (vcmp > 63) return;
        send_protected(CMD_VCMPCTL, &vcmp, 1);
    }

    /** @brief Shift VCOM by -32..31 steps of 25 mV, replacing the stored NV value. */
    void set_vcom_offset(int8_t offset) {
        if (offset < -32 || offset > 31) return;
        const uint8_t param = static_cast<uint8_t>(0x80 | (offset & 0x3F));
        send_protected(CMD_VCMOFFSET, &param, 1);
    }

    /** @brief Load the positive and negative gamma curves, 14 bytes each. */
    void set_gamma_table(const uint8_t positive[14], const uint8_t negative[14]) {
        if (positive == nullptr || negative == nullptr) return;
        unlock();
        this->send_command(CMD_PGC, positive, 14);
        this->send_command(CMD_NGC, negative, 14);
        lock();
    }

private:
    void unlock() {
        this->command1(CMD_CSCON, 0xC3);
        this->command1(CMD_CSCON, 0x96);
    }

    void lock() {
        this->command1(CMD_CSCON, 0x3C);
        this->command1(CMD_CSCON, 0x69);
    }

    void send_protected(uint8_t cmd, const uint8_t* params, size_t len) {
        unlock();
        this->send_command(cmd, params, len);
        lock();
    }
};
