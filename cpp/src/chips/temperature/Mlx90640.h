#pragma once
#include <stdint.h>
#include <stddef.h>
#include "../../connection/RegisterConnection.h"

/** @brief Subpage selection of the MLX90640 (control register 1 bits 6:3 and 0). */
enum class Mlx90640SubpageMode : uint8_t {
    ALTERNATE = 0,  ///< Toggle between subpage 0 and 1 (default).
    SUBPAGE0 = 1,   ///< Repeat subpage 0 only.
    SUBPAGE1 = 2,   ///< Repeat subpage 1 only.
};

/** @brief MLX90640 32 × 24 far-infrared thermal array (Melexis) — minimal interface.
 *
 *  Factory-calibrated 768-pixel thermal camera. The chip measures two
 *  chess-pattern subpages alternately; the driver reads the raw RAM words
 *  and computes every pixel temperature from the EEPROM calibration data
 *  (datasheet section 11). Registers are 16-bit big-endian words at 16-bit
 *  addresses: the connection must be created with a register width of 2.
 *
 *  The calculation is a port of the Melexis reference library
 *  mlx90640-library (https://github.com/melexis/mlx90640-library, Apache
 *  License 2.0, functions/MLX90640_API.c at commit f6be7ca), checked against
 *  the worked example of datasheet section 11.2. Where the two differ the
 *  driver follows the datasheet formulas: emissivity before the gradient
 *  (TGC) compensation, the compensation pixel chosen by the pixel pattern,
 *  and the range-specific recalculation only outside 0 °C…CT3.
 *
 *  Memory: the driver keeps the 832 EEPROM words (1664 bytes) and derives the
 *  per-pixel parameters on the fly; the RAM is streamed in 16-byte bursts
 *  (fits AVR's 32-byte Wire buffer), so no frame-sized buffer is held. The
 *  caller provides the 768-float frame (3 KB). Each subpage transfers 1664
 *  bytes (about 40 ms at 400 kHz, 17 ms at 1 MHz), which limits the usable
 *  refresh rate to 16 Hz at 400 kHz and 32 Hz at 1 MHz.
 *
 *  Errors do not throw: readers return NAN or 0 and every public call sets
 *  lastError(); the other calls return false on failure.
 *
 *  The constructor makes no bus access. init() waits the start-up time (80 ms
 *  plus one refresh period) and reads the EEPROM; the chip stays at its
 *  EEPROM defaults (chess pattern, 2 Hz per subpage, 18-bit ADC); emissivity
 *  1.0, reflected temperature Ta − 8 °C.
 *
 *  @param connection RegisterConnection (I²C, 2-byte register address).
 */
class Mlx90640Minimal {
public:
    /** @brief Default 7-bit slave address (programmable in EEPROM 0x240F). */
    static constexpr uint8_t I2C_ADDRESS = 0x33;
    /** @brief Number of pixels in a frame (24 rows × 32 columns). */
    static constexpr uint16_t PIXELS = 768;
    /** @brief Number of RAM words (pixels plus auxiliary data). */
    static constexpr uint16_t RAM_WORDS = 832;

    /** @brief Result of the most recent public call (see lastError()). */
    enum class Error : uint8_t {
        OK = 0,           ///< Success.
        BUS,              ///< The connection reported a failed transfer.
        TIMEOUT,          ///< No subpage within three refresh periods.
        INVALID_ARGUMENT, ///< An argument was out of range.
        EEPROM_GUARD,     ///< setI2cAddress() without allowEepromWrite.
        PROTECTED,        ///< writeRegister() into the EEPROM region 0x2400–0x273F.
    };

    /** @brief Create the driver; makes no bus access.
     *  @param connection RegisterConnection with a 2-byte register address. */
    explicit Mlx90640Minimal(RegisterConnection& connection) : _connection(connection) {}
    virtual ~Mlx90640Minimal() {}

    /** @brief Wait the start-up time, read the EEPROM and restore the calibration parameters.
     *  @return true on success. */
    bool init();

    /** @brief Read a complete thermal image (two subpages, new_data cleared after each).
     *  @param frame Receives 768 temperatures in °C, row-major (24 rows × 32 columns);
     *               failed pixels (EEPROM word 0x0000) are NAN.
     *  @return true on success. */
    bool readFrame(float* frame);

    /** @brief Read the ambient (sensor) temperature from a new subpage.
     *  @return Ta in °C, or NAN on error. */
    float readAmbient();

    /** @brief Result of the most recent public call.
     *  @return Error::OK on success. */
    Error lastError() const { return _error; }

protected:
    RegisterConnection& _connection;
    Error _error = Error::OK;
    double _emissivity = 1.0;
    double _tr = 0;             // reflected temperature, valid when _trSet
    bool _trSet = false;
    bool _correct = false;
    const float* _lastFrame = nullptr;
    uint16_t _ee[832] = {0};

    double _kVdd = 1, _vdd25 = 0, _kvPtat = 0, _ktPtat = 1, _vPtat25 = 0, _alphaPtat = 8;
    double _gainEe = 1, _tgc = 0, _ksTa = 0;
    uint8_t _resEe = 2;
    double _ct[4] = {0}, _ksTo[4] = {0}, _alphaCorr[4] = {0};
    double _alphaCp[2] = {0}, _offsetCp[2] = {0}, _ktaCp = 0, _kvCp = 0;
    bool _calChess = true;
    double _ilChess[3] = {0};
    int8_t _occRow[24] = {0}, _accRow[24] = {0}, _occCol[32] = {0}, _accCol[32] = {0};
    uint8_t _occScales[3] = {0}, _accScales[3] = {0};
    int32_t _offsetRef = 0, _alphaRef = 0;
    double _alphaDiv = 1, _ktaScale1 = 1, _kvScale = 1;
    int8_t _ktaRc[4] = {0}, _kvT[4] = {0};
    uint8_t _ktaScale2 = 0;

    /** @brief Wait hook (overridden by unit tests). */
    virtual void _delay(uint32_t ms);
    bool _readWords(uint16_t address, uint16_t* words, size_t count);
    bool _readWord(uint16_t address, uint16_t& value) { return _readWords(address, &value, 1); }
    bool _writeWord(uint16_t address, uint16_t value);
    bool _periodMs(uint32_t& period);
    void _extract();
    void _pixelParams(uint16_t p, double& offset, double& alpha, double& kta, double& kv) const;
    bool _waitNewData(uint16_t& status);
    bool _clearNewData();
    bool _vddTa(const int16_t* aux, uint16_t control, double& vdd, double& ta) const;
    bool _isBad(uint16_t p) const { return _ee[0x40 + p] == 0 || (_ee[0x40 + p] & 1); }
    /** @brief Read one subpage and compute its pixels into frame[p] (only those of the subpage);
     *  when only < PIXELS, compute just that pixel into frame[0]. Returns the subpage number or -1. */
    int _subpage(float* frame, uint16_t only = 0xFFFF);
    void _correctFrame(float* frame) const;
};

/** @brief MLX90640 full interface — extends Minimal with subpages, single
 *  pixels, raw RAM, new_data handling, refresh rate, resolution, reading
 *  pattern, subpage mode, emissivity, reflected temperature, step mode,
 *  bad pixels, the I²C address (EEPROM) and raw registers. */
class Mlx90640Full : public Mlx90640Minimal {
public:
    /** @brief Create the driver; makes no bus access.
     *  @param connection RegisterConnection with a 2-byte register address. */
    explicit Mlx90640Full(RegisterConnection& connection) : Mlx90640Minimal(connection) {}

    /** @brief Read and compute one subpage.
     *  @param values Receives 768 temperatures in °C; only the pixels of the subpage are valid, the others NAN.
     *  @return Subpage number (0 or 1), or -1 on error. */
    int readSubpage(float* values);

    /** @brief Temperature of one pixel from the latest frame passed to readFrame().
     *
     *  Without a previous frame the next subpage holding the pixel is read
     *  and only that pixel is computed.
     *  @param row    Row 0–23.
     *  @param column Column 0–31.
     *  @return Temperature in °C, or NAN on error. */
    float readPixel(uint8_t row, uint8_t column);

    /** @brief Read the RAM block 0x0400–0x073F without waiting for new data.
     *  @param out Receives 832 signed words.
     *  @return true on success. */
    bool readRaw(int16_t* out);

    /** @brief Report new_data in the status register.
     *  @return true when a new subpage is available (false on error). */
    bool dataReady();

    /** @brief Clear new_data in the status register.
     *  @return true on success. */
    bool clearDataReady();

    /** @brief Set the subpage refresh rate (control register 1 bits 9:7).
     *  @param hertz 0.5, 1, 2, 4, 8, 16, 32 or 64.
     *  @return true on success. */
    bool setRefreshRate(float hertz);

    /** @brief Read the subpage refresh rate.
     *  @return Refresh rate in Hz, or NAN on error. */
    float getRefreshRate();

    /** @brief Set the ADC resolution; the driver corrects for it in the calculation.
     *  @param bits 16, 17, 18 or 19.
     *  @return true on success. */
    bool setResolution(uint8_t bits);

    /** @brief Read the ADC resolution.
     *  @return Resolution in bits (16–19), 0 on error. */
    uint8_t getResolution();

    /** @brief Select the reading pattern.
     *  @param chess true for the chess pattern (factory calibration), false for the
     *               interleaved mode (offset correction applied, lower accuracy).
     *  @return true on success. */
    bool setChessMode(bool chess);

    /** @brief Select alternating subpages or a repeated single subpage.
     *  @param mode Subpage mode.
     *  @return true on success. */
    bool setSubpageMode(Mlx90640SubpageMode mode);

    /** @brief Set the driver-side emissivity.
     *  @param epsilon Emissivity, 0.1–1.0.
     *  @return false (INVALID_ARGUMENT) when out of range. */
    bool setEmissivity(float epsilon);

    /** @brief Emissivity used in the calculation.
     *  @return Emissivity, 0.1–1.0. */
    float getEmissivity() const { return (float)_emissivity; }

    /** @brief Set the reflected temperature Tr.
     *  @param celsius Tr in °C; NAN selects the default Ta − 8 °C. */
    void setReflectedTemperature(float celsius);

    /** @brief Start a measurement in step mode (sets start_of_measurement).
     *  @return true on success. */
    bool stepMeasurement();

    /** @brief List the failed (EEPROM word 0x0000) and outlier pixels.
     *  @param out      Receives frame indices (row * 32 + column).
     *  @param capacity Size of out.
     *  @return Number of bad pixels (may exceed capacity; only capacity entries are written). */
    uint16_t badPixels(uint16_t* out, uint16_t capacity) const;

    /** @brief Replace failed and outlier pixels in readFrame() by the mean of their
     *  valid horizontal and vertical neighbours.
     *  @param on true to enable (default off). */
    void correctBadPixels(bool on) { _correct = on; }

    /** @brief Program a new I²C address into EEPROM 0x240F (effective after a power cycle).
     *
     *  Erase (0x0000), wait 5 ms, write, wait 5 ms; the EEPROM allows about 10 write cycles.
     *  @param address          New 7-bit address, 0x01–0x7F.
     *  @param allowEepromWrite Must be true; guards against accidental EEPROM writes.
     *  @return true on success. */
    bool setI2cAddress(uint8_t address, bool allowEepromWrite = false);

    /** @brief Read a raw 16-bit word (diagnostics).
     *  @param address 16-bit register address.
     *  @return Register value, 0 on error. */
    uint16_t readRegister(uint16_t address);

    /** @brief Write a raw 16-bit word (diagnostics); the EEPROM region 0x2400–0x273F is refused.
     *  @param address 16-bit register address.
     *  @param value   16-bit value.
     *  @return true on success. */
    bool writeRegister(uint16_t address, uint16_t value);

private:
    bool _updateControl(uint16_t mask, uint16_t value);
};
