#pragma once
#include <stdint.h>
#include <stddef.h>
#include "../../connection/Connection.h"

/** @brief BU9796 (BU97960MUV) low duty LCD segment driver (ROHM) — minimal interface.
 *
 * 1/8 duty (SEG0–SEG14 × COM0–COM7, up to 120 segments, 1/4 bias) or 1/4 duty
 * (up to 76 segments, 1/3 bias) with a 15-byte display RAM, a 32-step
 * electrical volume register (EVR) for the contrast and a selectable frame
 * frequency. Fixed I²C address 0x3E.
 *
 * Every command byte carries a C bit (bit 7): 1 = another command follows,
 * 0 = display data follows. The driver keeps a 15-byte shadow of the display
 * RAM (one byte per DDRAM address, bit n = COMn in 1/8 duty).
 *
 * init() runs the datasheet start sequence: software reset, 80 Hz, EVR 0,
 * 1/8 duty and 1/4 bias, all 15 RAM bytes cleared, then display on (frame
 * inversion) and a two-frame wait. Methods return false on a bus error or an
 * argument out of range.
 */
class BU9796Minimal {
public:
    static constexpr uint8_t I2C_ADDRESS = 0x3E;  ///< Fixed 7-bit I²C address.
    static constexpr uint8_t SEGMENTS = 15;       ///< Segment columns (DDRAM bytes).
    static constexpr uint8_t COMMONS = 8;         ///< Common lines in 1/8 duty.

    /** @brief Percentage applied to every wait (100 = real time); unit tests set 0. */
    static unsigned waitPercent;

    /** @brief Construct the driver; no bus access until init(). @param connection I²C connection at 0x3E. */
    explicit BU9796Minimal(Connection& connection) : _connection(connection) {}

    /**
     * @brief Run the start sequence (reset, 80 Hz, EVR 0, 1/8 duty, RAM cleared, display on).
     * @return true on success, false on a bus error.
     */
    bool init();

    /** @brief Zero all 15 RAM bytes (all segments off) and the shadow RAM. @return true on success. */
    bool clear();

    /**
     * @brief Write display data starting at a DDRAM address (ADSET + data); also copied into the shadow RAM.
     * @param address DDRAM address, 0–14.
     * @param data Bytes to write (1/8 duty: one byte per segment column, bit n = COMn).
     * @param len Number of bytes; address + len must not exceed 15.
     * @return true on success, false on a range or bus error.
     */
    bool writeRaw(uint8_t address, const uint8_t* data, size_t len);

    /**
     * @brief Set or clear one segment in the shadow RAM and write its column.
     * @param seg Segment column, 0–14.
     * @param com Common line, 0–7.
     * @param on true lights the segment, false clears it.
     * @return true on success, false on a range or bus error.
     */
    bool setSegment(uint8_t seg, uint8_t com, bool on = true);

    /** @brief Write the whole 15-byte shadow RAM in one transaction. @return true on success. */
    bool update();

protected:
    static constexpr uint8_t ICSET = 0xF0;
    static constexpr uint8_t ICSET_RESET = 0xF2;
    static constexpr uint8_t ICSET_FRAME_INV = 0x04;
    static constexpr uint8_t ICSET_DISPLAY_ON = 0x01;
    static constexpr uint8_t DISCTL = 0xE2;
    static constexpr uint8_t EVRSET = 0xC0;
    static constexpr uint8_t MODESET = 0xFC;
    static constexpr uint8_t APCTL = 0xF8;
    static constexpr uint8_t ADSET_READ = 0x80;

    Connection& _connection;
    uint8_t _shadow[SEGMENTS] = {};
    bool _display = true;
    bool _frameInversion = true;
    uint8_t _evr = 0;
    bool _duty8 = true;
    uint16_t _hz = 80;

    uint8_t _icset() const;
    bool _writeData(uint8_t address, const uint8_t* data, size_t len);
    void _resetState();
    static void _wait(unsigned ms);
    static unsigned _frameWaitMs(uint16_t hz) { return (2000u + hz - 1) / hz; }
};

/**
 * @brief BU9796 full interface — extends Minimal with display on/off, contrast
 * (EVR), duty/bias, frame frequency, inversion mode, all-pixel control,
 * software reset, register read-back and shadow-RAM pixel read.
 */
class BU9796Full : public BU9796Minimal {
public:
    /** @brief All-pixel mode for allPixels(). */
    enum AllPixels : uint8_t {
        PIXELS_NORMAL = 0,  ///< Show the display RAM.
        PIXELS_ON = 2,      ///< All pixels on (APON).
        PIXELS_OFF = 1,     ///< All pixels off (APOFF).
    };

    /** @brief Construct the driver; no bus access until init(). @param connection I²C connection at 0x3E. */
    explicit BU9796Full(Connection& connection) : BU9796Minimal(connection) {}

    /** @brief Display on (ICSET P0, keeps the waveform bit), then wait two frames. @return true on success. */
    bool displayOn();

    /** @brief Display off (ICSET P0 = 0, keeps the waveform bit). @return true on success. */
    bool displayOff();

    /**
     * @brief Set the electrical volume register (EVRSET).
     * @param evr 0–31; 0 drives V0 = VLCD, 31 about 0.49 × VLCD.
     * @return true on success, false on a range or bus error.
     */
    bool setContrast(uint8_t evr);

    /**
     * @brief Select duty and bias (MODESET P0).
     * @param duty8 true = 1/8 duty and 1/4 bias, false = 1/4 duty and 1/3 bias.
     * @return true on success.
     */
    bool setDuty(bool duty8);

    /**
     * @brief Set the frame frequency (DISCTL P3 P2 + MODESET FRSEL).
     * @param hz 80, 71, 64 or 50 (normal mode) or 233, 197, 160 or 122 (200 Hz mode).
     * @return true on success, false on any other value or a bus error.
     */
    bool setFrameRate(uint16_t hz);

    /**
     * @brief Select the LCD drive waveform (ICSET P2, keeps the display bit).
     * @param line true = line inversion, false = frame inversion (reset).
     * @return true on success.
     */
    bool setInversion(bool line);

    /**
     * @brief Force all pixels on or off, or return to RAM display (APCTL).
     * @param mode PIXELS_NORMAL, PIXELS_ON or PIXELS_OFF.
     * @return true on success, false on another value or a bus error.
     */
    bool allPixels(AllPixels mode);

    /**
     * @brief Software reset (ICSET P1, 0xF2): display off, EVR 0, 80 Hz, frame inversion, 1/8 duty.
     * The DDRAM and the shadow RAM keep their contents; call update() and displayOn() afterwards.
     * @return true on success.
     */
    bool softwareReset();

    /**
     * @brief Read REG1 or REG2 in read mode (ADSET 0x8F / 0x90, then a separate read).
     * @param which 1 (FRSEL, duty, reset condition, EVR) or 2 (frame frequency, waveform, display, APON, APOFF).
     * @return The register byte (0–255), or -1 on a range or bus error.
     */
    int readRegister(uint8_t which);

    /**
     * @brief Return one segment from the shadow RAM (no bus access).
     * @param seg Segment column, 0–14.
     * @param com Common line, 0–7.
     * @return true if the segment is set; false if it is clear or out of range.
     */
    bool getPixel(uint8_t seg, uint8_t com) const;

private:
    bool _command(uint8_t cmd);
    uint8_t _modeset() const;
};
