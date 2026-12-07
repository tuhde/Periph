#pragma once
#include <sdkconfig.h>
#if !CONFIG_IDF_TARGET_ESP32 && !CONFIG_IDF_TARGET_ESP32S3
#error "HUB75ConnectionESPIDF supports ESP32 and ESP32-S3 only"
#endif

#include <string.h>
#include <driver/gpio.h>
#include <esp_heap_caps.h>
#include <esp_idf_version.h>
#include <esp_rom_gpio.h>
#include <esp_rom_sys.h>
#include <soc/gpio_sig_map.h>
#include <soc/soc.h>
#if CONFIG_IDF_TARGET_ESP32S3
#include <esp_private/gdma.h>
#include <soc/lcd_cam_struct.h>
#include <soc/system_reg.h>
#else
#include <soc/dport_reg.h>
#include <soc/i2s_struct.h>
#endif
#include "HUB75Connection.h"

/** @brief HUB75 connection for ESP32 (I2S parallel mode) and ESP32-S3 (LCD_CAM).
 *
 * The whole refresh, including LAT, OE and the row address, is one 16-bit pixel
 * stream that a circular DMA descriptor chain repeats without CPU work. Planes
 * with long on-times are repeated descriptors, not copies. A buffer swap
 * relinks the end of the running chain to the other buffer's chain.
 *
 * Buffers are in internal DMA-capable RAM. Only one instance can run at a time.
 * On ESP32 the shift clock is at most 20 MHz and the number of columns must be
 * even. Link `esp_driver_gpio esp_driver_dma esp_hw_support esp_rom`.
 *
 * @param pins         GPIO numbers of the connector.
 * @param clockHz      Shift clock the wiring supports, up to 25 MHz.
 * @param enPin        Optional enable of the level shifter or panel supply.
 * @param enActiveHigh True if the EN pin is active-high.
 */
class HUB75ConnectionESPIDF : public HUB75Connection {
public:
    HUB75ConnectionESPIDF(const HUB75Pins& pins, uint32_t clockHz = 10000000,
                          OutputPin* enPin = nullptr, bool enActiveHigh = true)
        : HUB75Connection(pins, clockHz, enPin, enActiveHigh) {
        if (_validPin(pins.oe)) _gpioWrite(pins.oe, true);
    }

    /** @brief Stops the engine and releases its resources. */
    ~HUB75ConnectionESPIDF() override { close(); }

protected:
    HUB75OeMode _oeMode() const override { return HUB75OeMode::kStream; }

    uint32_t _engineClock(uint32_t requested) override {
        // Integer dividers only, never faster than requested.
        uint32_t divider = (kSourceHz + requested - 1) / requested;
        if (divider < 2) divider = 2;
        if (divider > 255) divider = 255;
        _divider = divider;
        return kSourceHz / divider;
    }

    void _gpioWrite(int pin, bool high) override {
        if (!_validPin(pin)) return;
        const gpio_num_t gpio = (gpio_num_t)pin;
        esp_rom_gpio_pad_select_gpio(pin);
        gpio_set_level(gpio, high);
        gpio_set_direction(gpio, GPIO_MODE_OUTPUT);
        // Detach any peripheral signal, or the level would have no effect.
        esp_rom_gpio_connect_out_signal(pin, SIG_GPIO_OUT_IDX, false, false);
    }

    void _gpioDelay() override { esp_rom_delay_us(1); }

    bool _engineStart() override {
        if (!_pinsUsable() || _inUse()) return false;
#if CONFIG_IDF_TARGET_ESP32
        if (columns() % 2) return false;  // the FIFO swaps pairs of 16-bit words
#endif
        const size_t words = (size_t)scan() * bitDepth() * columns();
        _bufferBytes = words * sizeof(uint16_t);
        _descriptorCount = _countDescriptors();
        for (int i = 0; i < 2; i++) {
            _buffer[i] = (uint16_t*)heap_caps_calloc(words, sizeof(uint16_t),
                                                     MALLOC_CAP_DMA | MALLOC_CAP_INTERNAL);
            _chain[i] = (Descriptor*)heap_caps_calloc(_descriptorCount, sizeof(Descriptor),
                                                      MALLOC_CAP_DMA | MALLOC_CAP_INTERNAL);
        }
        if (!_buffer[0] || !_buffer[1] || !_chain[0] || !_chain[1]) {
            _freeMemory();
            return false;
        }
        for (int i = 0; i < 2; i++) {
            _writeControl(_buffer[i]);
            _buildChain(_chain[i], _buffer[i]);
        }
        _front = 0;
        _pending = false;
        if (!_peripheralStart()) {
            _freeMemory();
            return false;
        }
        _inUse() = true;
        return true;
    }

    void _engineStop() override {
        _gpioWrite(pins().oe, true);
        _peripheralStop();
        const HUB75Pins& p = pins();
        const int low[] = {p.r1, p.g1, p.b1, p.r2, p.g2, p.b2, p.clk, p.lat, p.a, p.b, p.c, p.d, p.e};
        const int count = 8 + addressBits();
        for (int i = 0; i < count; i++) _gpioWrite(low[i], false);
        _freeMemory();
        _inUse() = false;
    }

    void _engineWaitSwap() override {
        while (_pending) {
            const uintptr_t eof = _lastEof();
            if (eof == (uintptr_t)&_chain[_front][0] ||
                eof == (uintptr_t)&_chain[_front][_descriptorCount - 1]) {
                _pending = false;
            }
        }
    }

    void _engineSubmit(const uint8_t* rgb) override {
        packPlanes(_buffer[_front ^ 1], rgb, kSwapMask);
        _swap();
    }

    void _engineBrightness() override {
        // The on-times are part of the stream: rewrite both buffers, one swap apart.
        _engineWaitSwap();
        const int back = _front ^ 1;
        memcpy(_buffer[back], _buffer[_front], _bufferBytes);
        _writeControl(_buffer[back]);
        _swap();
        _engineWaitSwap();
        _writeControl(_buffer[_front ^ 1]);
    }

    void _engineBlank(bool blank) override {
        if (blank) _gpioWrite(pins().oe, true);
        else _connect(pins().oe, kDataSignal + 7, false);
    }

private:
    // DMA linked-list item, same layout for the ESP32 I2S DMA and the ESP32-S3 GDMA.
    struct Descriptor {
        uint32_t control;  // size 0-11, length 12-23, EOF 30, owner 31
        const void* buffer;
        Descriptor* next;
    };

    static const uint32_t kEof = 1u << 30;
    static const uint32_t kOwnerDma = 1u << 31;
    static const size_t kMaxChunk = 4092;
#if CONFIG_IDF_TARGET_ESP32S3
    static const uint32_t kSourceHz = 160000000;  // PLL_F160M
    static const uint32_t kSwapMask = 0;
    static const int kDataSignal = LCD_DATA_OUT0_IDX;
#else
    static const uint32_t kSourceHz = 40000000;   // PLL_D2 / BCK divider 2 / 2
    static const uint32_t kSwapMask = 1;
    static const int kDataSignal = I2S1O_DATA_OUT8_IDX;  // 16-bit mode uses lines 8-23
#endif

    static bool& _inUse() {
        static bool used = false;
        return used;
    }

    static bool _validPin(int pin) { return pin >= 0 && GPIO_IS_VALID_OUTPUT_GPIO(pin); }

    bool _pinsUsable() const {
        const HUB75Pins& p = pins();
        const int used[] = {p.r1, p.g1, p.b1, p.r2, p.g2, p.b2, p.clk, p.lat, p.oe,
                            p.a, p.b, p.c, p.d, p.e};
        for (int i = 0; i < 9 + addressBits(); i++) {
            if (!_validPin(used[i])) return false;
        }
        return true;
    }

    void _writeControl(uint16_t* buffer) const {
        hub75StreamControl(buffer, columns(), scan(), bitDepth(), timing(), brightness(), kSwapMask);
    }

    uint32_t _repeats(uint8_t plane) const {
        return plane > timing().k ? 1u << (plane - timing().k) : 1u;
    }

    size_t _countDescriptors() const {
        const size_t chunks = (columns() * sizeof(uint16_t) + kMaxChunk - 1) / kMaxChunk;
        size_t transmissions = 0;
        for (uint8_t p = 0; p < bitDepth(); p++) transmissions += _repeats(p);
        return (size_t)scan() * transmissions * chunks;
    }

    // A circular chain over all rows and planes; EOF marks its first and last item.
    void _buildChain(Descriptor* chain, const uint16_t* buffer) const {
        size_t n = 0;
        for (uint32_t row = 0; row < scan(); row++) {
            for (uint8_t p = 0; p < bitDepth(); p++) {
                const uint8_t* start = (const uint8_t*)(buffer + ((size_t)row * bitDepth() + p) * columns());
                for (uint32_t rep = 0; rep < _repeats(p); rep++) {
                    size_t left = columns() * sizeof(uint16_t);
                    const uint8_t* data = start;
                    while (left) {
                        const size_t size = left > kMaxChunk ? kMaxChunk : left;
                        chain[n].control = kOwnerDma | (uint32_t)size | ((uint32_t)size << 12);
                        chain[n].buffer = data;
                        chain[n].next = &chain[n + 1];
                        data += size;
                        left -= size;
                        n++;
                    }
                }
            }
        }
        chain[0].control |= kEof;
        chain[n - 1].control |= kEof;
        chain[n - 1].next = &chain[0];
    }

    void _swap() {
        const int back = _front ^ 1;
        Descriptor* next = _chain[back];
        next[_descriptorCount - 1].next = next;  // loop on itself again
        _clearEof();
        __sync_synchronize();
        _chain[_front][_descriptorCount - 1].next = next;
        _front = back;
        _pending = true;
    }

    void _freeMemory() {
        for (int i = 0; i < 2; i++) {
            heap_caps_free(_buffer[i]);
            heap_caps_free(_chain[i]);
            _buffer[i] = nullptr;
            _chain[i] = nullptr;
        }
    }

    void _connect(int pin, int signal, bool invert) {
        esp_rom_gpio_pad_select_gpio(pin);
        gpio_set_direction((gpio_num_t)pin, GPIO_MODE_OUTPUT);
        esp_rom_gpio_connect_out_signal(pin, signal, invert, false);
    }

    // Word bits 0-5 RGB, 6 LAT, 7 OE, 8-12 row address.
    void _connectPins(int clockSignal) {
        const HUB75Pins& p = pins();
        const int data[] = {p.r1, p.g1, p.b1, p.r2, p.g2, p.b2, p.lat, p.oe, p.a, p.b, p.c, p.d, p.e};
        for (int i = 0; i < 8 + addressBits(); i++) _connect(data[i], kDataSignal + i, false);
        // The peripheral changes data on its rising edge, so invert it for panels
        // that sample on the rising edge.
        _connect(p.clk, clockSignal, !invertClk());
    }

#if CONFIG_IDF_TARGET_ESP32S3
    static bool _onEof(gdma_channel_handle_t, gdma_event_data_t* event, void* self) {
        static_cast<HUB75ConnectionESPIDF*>(self)->_eofAddress = event->tx_eof_desc_addr;
        return false;
    }

    uintptr_t _lastEof() const { return _eofAddress; }
    void _clearEof() { _eofAddress = 0; }

    bool _peripheralStart() {
        gdma_channel_alloc_config_t alloc = {};
#if ESP_IDF_VERSION >= ESP_IDF_VERSION_VAL(6, 0, 0)
        if (gdma_new_ahb_channel(&alloc, &_dma, nullptr) != ESP_OK) return false;
#elif ESP_IDF_VERSION >= ESP_IDF_VERSION_VAL(5, 4, 0)
        alloc.direction = GDMA_CHANNEL_DIRECTION_TX;
        if (gdma_new_ahb_channel(&alloc, &_dma) != ESP_OK) return false;
#else
        alloc.direction = GDMA_CHANNEL_DIRECTION_TX;
        if (gdma_new_channel(&alloc, &_dma) != ESP_OK) return false;
#endif
        gdma_tx_event_callbacks_t callbacks = {};
        callbacks.on_trans_eof = _onEof;
        if (gdma_connect(_dma, GDMA_MAKE_TRIGGER(GDMA_TRIG_PERIPH_LCD, 0)) != ESP_OK ||
            gdma_register_tx_event_callbacks(_dma, &callbacks, this) != ESP_OK) {
            gdma_del_channel(_dma);
            _dma = nullptr;
            return false;
        }

        REG_SET_BIT(SYSTEM_PERIP_CLK_EN1_REG, SYSTEM_LCD_CAM_CLK_EN);
        REG_SET_BIT(SYSTEM_PERIP_RST_EN1_REG, SYSTEM_LCD_CAM_RST);
        REG_CLR_BIT(SYSTEM_PERIP_RST_EN1_REG, SYSTEM_LCD_CAM_RST);

        LCD_CAM.lcd_clock.val = 0;
        LCD_CAM.lcd_clock.clk_en = 1;
        LCD_CAM.lcd_clock.lcd_clk_sel = 3;       // PLL_F160M
        LCD_CAM.lcd_clock.lcd_clkm_div_num = _divider;
        LCD_CAM.lcd_clock.lcd_clk_equ_sysclk = 1;
        LCD_CAM.lcd_ctrl.val = 0;                // i80 mode
        LCD_CAM.lcd_rgb_yuv.val = 0;
        LCD_CAM.lcd_user.val = 0;
        LCD_CAM.lcd_user.lcd_2byte_en = 1;       // 16 data lines
        LCD_CAM.lcd_user.lcd_dout = 1;
        LCD_CAM.lcd_user.lcd_always_out_en = 1;  // run until stopped
        LCD_CAM.lcd_misc.val = 0;
        LCD_CAM.lcd_user.lcd_reset = 1;
        LCD_CAM.lcd_misc.lcd_afifo_reset = 1;

        _connectPins(LCD_PCLK_IDX);
        gdma_reset(_dma);
        gdma_start(_dma, (intptr_t)_chain[0]);
        esp_rom_delay_us(10);                    // let the FIFO fill
        LCD_CAM.lcd_user.lcd_update = 1;
        LCD_CAM.lcd_user.lcd_start = 1;
        return true;
    }

    void _peripheralStop() {
        LCD_CAM.lcd_user.lcd_start = 0;
        LCD_CAM.lcd_user.lcd_update = 1;
        gdma_stop(_dma);
        gdma_disconnect(_dma);
        gdma_del_channel(_dma);
        _dma = nullptr;
        REG_CLR_BIT(SYSTEM_PERIP_CLK_EN1_REG, SYSTEM_LCD_CAM_CLK_EN);
    }

    gdma_channel_handle_t _dma = nullptr;
    volatile uintptr_t _eofAddress = 0;
#else
    uintptr_t _lastEof() const {
        return I2S1.int_raw.out_eof ? (uintptr_t)I2S1.out_eof_des_addr : 0;
    }

    void _clearEof() { I2S1.int_clr.out_eof = 1; }

    bool _peripheralStart() {
        DPORT_SET_PERI_REG_MASK(DPORT_PERIP_CLK_EN_REG, DPORT_I2S1_CLK_EN);
        DPORT_SET_PERI_REG_MASK(DPORT_PERIP_RST_EN_REG, DPORT_I2S1_RST);
        DPORT_CLEAR_PERI_REG_MASK(DPORT_PERIP_RST_EN_REG, DPORT_I2S1_RST);

        I2S1.conf.val = 0;
        I2S1.conf.tx_reset = 1;
        I2S1.conf.tx_reset = 0;
        I2S1.conf.tx_fifo_reset = 1;
        I2S1.conf.tx_fifo_reset = 0;
        I2S1.lc_conf.out_rst = 1;
        I2S1.lc_conf.out_rst = 0;

        I2S1.conf2.val = 0;
        I2S1.conf2.lcd_en = 1;
        I2S1.sample_rate_conf.val = 0;
        I2S1.sample_rate_conf.tx_bits_mod = 16;
        I2S1.sample_rate_conf.tx_bck_div_num = 2;
        I2S1.clkm_conf.val = 0;
        I2S1.clkm_conf.clk_en = 1;
        I2S1.clkm_conf.clkm_div_a = 1;
        I2S1.clkm_conf.clkm_div_b = 0;
        I2S1.clkm_conf.clkm_div_num = _divider;
        I2S1.fifo_conf.val = 0;
        I2S1.fifo_conf.tx_fifo_mod_force_en = 1;
        I2S1.fifo_conf.tx_fifo_mod = 1;          // 16-bit single channel
        I2S1.fifo_conf.tx_data_num = 32;
        I2S1.fifo_conf.dscr_en = 1;
        I2S1.conf1.val = 0;
        I2S1.conf1.tx_pcm_bypass = 1;
        I2S1.conf_chan.val = 0;
        I2S1.conf_chan.tx_chan_mod = 1;
        I2S1.conf.tx_right_first = 1;
        I2S1.timing.val = 0;

        _connectPins(I2S1O_WS_OUT_IDX);
        I2S1.lc_conf.outdscr_burst_en = 1;
        I2S1.lc_conf.out_data_burst_en = 1;
        I2S1.out_link.addr = (uint32_t)(uintptr_t)_chain[0];
        I2S1.out_link.start = 1;
        I2S1.conf.tx_start = 1;
        return true;
    }

    void _peripheralStop() {
        I2S1.conf.tx_start = 0;
        I2S1.out_link.stop = 1;
        I2S1.conf.tx_reset = 1;
        I2S1.conf.tx_reset = 0;
        DPORT_CLEAR_PERI_REG_MASK(DPORT_PERIP_CLK_EN_REG, DPORT_I2S1_CLK_EN);
    }
#endif

    uint32_t _divider = 8;
    size_t _bufferBytes = 0;
    size_t _descriptorCount = 0;
    uint16_t* _buffer[2] = {nullptr, nullptr};
    Descriptor* _chain[2] = {nullptr, nullptr};
    int _front = 0;
    bool _pending = false;
};
