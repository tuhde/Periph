#pragma once
#include <hardware/clocks.h>
#include <hardware/dma.h>
#include <hardware/gpio.h>
#include <hardware/pio.h>
#include <pico/stdlib.h>
#include <stdlib.h>
#include "HUB75Connection.h"

/** @brief HUB75 connection for RP2040 / RP2350 using two PIO state machines and DMA.
 *
 * The data state machine shifts the columns (out pins R1..B2, side-set CLK and
 * LAT); the row state machine drives the address lines and OE with the on-time
 * of each slot, followed by a dark remainder that keeps the slot length
 * independent of the brightness. They hand over through PIO IRQ flags 4-6. Each state machine is
 * fed by a DMA channel that a second channel restarts, so the refresh needs no
 * CPU; a buffer swap changes the address the second channel loads.
 *
 * Pin layout: R1 G1 B1 R2 G2 B2 consecutive, LAT = CLK + 1, address lines
 * consecutive from A, all below GPIO 32.
 *
 * Claims two state machines on one PIO block and four DMA channels. Link
 * `pico_stdlib hardware_pio hardware_dma hardware_clocks hardware_gpio`.
 *
 * @param pins         GPIO numbers of the connector.
 * @param clockHz      Shift clock the wiring supports, up to 25 MHz.
 * @param enPin        Optional enable of the level shifter or panel supply.
 * @param enActiveHigh True if the EN pin is active-high.
 */
class HUB75ConnectionPicoSDK : public HUB75Connection {
public:
    HUB75ConnectionPicoSDK(const HUB75Pins& pins, uint32_t clockHz = 10000000,
                           OutputPin* enPin = nullptr, bool enActiveHigh = true)
        : HUB75Connection(pins, clockHz, enPin, enActiveHigh) {
        if (pins.oe >= 0 && pins.oe < 32) {
            gpio_init(pins.oe);
            gpio_put(pins.oe, true);
            gpio_set_dir(pins.oe, GPIO_OUT);
        }
    }

    /** @brief Stops the engine and releases its resources. */
    ~HUB75ConnectionPicoSDK() override { close(); }

protected:
    HUB75OeMode _oeMode() const override { return HUB75OeMode::kSeparate; }

    uint32_t _engineClock(uint32_t requested) override {
        // Two PIO cycles per column, 16.8 fractional divider, never faster than requested.
        const uint64_t sys = clock_get_hz(clk_sys);
        uint64_t div = (sys * 256 + 2ull * requested - 1) / (2ull * requested);
        if (div < 256) div = 256;
        if (div > 0xFFFF00) div = 0xFFFF00;
        _divider = (uint32_t)div;
        return (uint32_t)(sys * 256 / (2 * div));
    }

    void _gpioWrite(int pin, bool high) override {
        if (pin < 0 || pin > 31) return;
        if (gpio_get_function(pin) != GPIO_FUNC_SIO) {
            gpio_init(pin);
            gpio_set_dir(pin, GPIO_OUT);
        }
        gpio_put(pin, high);
    }

    void _gpioDelay() override { sleep_us(1); }

    bool _engineStart() override {
        if (!_layoutOk()) return false;
        const size_t slots = (size_t)scan() * bitDepth();
        _dataBytes = slots * columns();
        for (int i = 0; i < 2; i++) {
            _data[i] = (uint8_t*)calloc(_dataBytes, 1);
            _rowWords[i] = (uint32_t*)calloc(2 * slots, sizeof(uint32_t));
        }
        if (!_data[0] || !_data[1] || !_rowWords[0] || !_rowWords[1] || !_claim()) {
            _release();
            return false;
        }
        _front = 0;
        _rowFront = 0;
        _fillRowWords(_rowWords[0]);
        _dataNext = (uint32_t)(uintptr_t)_data[0];
        _rowNext = (uint32_t)(uintptr_t)_rowWords[0];

        _setupPins();
        _setupDataMachine();
        _setupRowMachine();
        _setupDma(_dataChannel, _dataControl, _smData, &_dataNext, _dataBytes, DMA_SIZE_8);
        _setupDma(_rowChannel, _rowControl, _smRow, &_rowNext, 2 * slots, DMA_SIZE_32);
        dma_start_channel_mask((1u << _dataControl) | (1u << _rowControl));
        pio_enable_sm_mask_in_sync(_pio, (1u << _smData) | (1u << _smRow));
        _running = true;
        return true;
    }

    void _engineStop() override {
        gpio_set_outover(pins().oe, GPIO_OVERRIDE_HIGH);
        _release();
        const HUB75Pins& p = pins();
        const int low[] = {p.r1, p.g1, p.b1, p.r2, p.g2, p.b2, p.clk, p.lat, p.a, p.b, p.c, p.d, p.e};
        const int count = 8 + addressBits();
        gpio_set_outover(p.clk, GPIO_OVERRIDE_NORMAL);
        for (int i = 0; i < count; i++) _gpioWrite(low[i], false);
        gpio_init(p.oe);
        gpio_put(p.oe, true);
        gpio_set_dir(p.oe, GPIO_OUT);
        gpio_set_outover(p.oe, GPIO_OVERRIDE_NORMAL);
    }

    void _engineWaitSwap() override {
        _waitFor(_dataChannel, _data[_front], _dataBytes);
    }

    void _engineSubmit(const uint8_t* rgb) override {
        const int back = _front ^ 1;
        packPlanes(_data[back], rgb);
        __compiler_memory_barrier();
        _dataNext = (uint32_t)(uintptr_t)_data[back];
        _front = back;
    }

    void _engineBrightness() override {
        const size_t bytes = (size_t)scan() * bitDepth() * 2 * sizeof(uint32_t);
        _waitFor(_rowChannel, _rowWords[_rowFront], bytes);
        const int back = _rowFront ^ 1;
        _fillRowWords(_rowWords[back]);
        __compiler_memory_barrier();
        _rowNext = (uint32_t)(uintptr_t)_rowWords[back];
        _rowFront = back;
    }

    void _engineBlank(bool blank) override {
        gpio_set_outover(pins().oe, blank ? GPIO_OVERRIDE_HIGH : GPIO_OVERRIDE_NORMAL);
    }

private:
    static const uint kIrqShifted = 4;
    static const uint kIrqReady = 5;
    static const uint kIrqLatched = 6;
    static const uint kDataLength = 7;
    static const uint kRowLength = 14;
    // Row-machine cycles with OE high between two windows, without the delay loop.
    static const uint kRowOverhead = 13;

    bool _layoutOk() const {
        const HUB75Pins& p = pins();
        if (p.g1 != p.r1 + 1 || p.b1 != p.r1 + 2 || p.r2 != p.r1 + 3 ||
            p.g2 != p.r1 + 4 || p.b2 != p.r1 + 5) return false;
        if (p.lat != p.clk + 1) return false;
        const int address[] = {p.a, p.b, p.c, p.d, p.e};
        for (int i = 0; i < addressBits(); i++) {
            if (address[i] != p.a + i || address[i] > 31) return false;
        }
        return p.b2 < 32 && p.lat < 32 && p.oe < 32;
    }

    void _buildPrograms() {
        const uint32_t s0 = pio_encode_sideset(2, 0);
        const uint32_t clk = pio_encode_sideset(2, 1);
        const uint32_t lat = pio_encode_sideset(2, 2);
        const uint16_t data[kDataLength] = {
            (uint16_t)(pio_encode_mov(pio_x, pio_y) | s0),
            (uint16_t)(pio_encode_out(pio_pins, 6) | s0),
            (uint16_t)(pio_encode_jmp_x_dec(1) | clk),
            (uint16_t)(pio_encode_irq_set(false, kIrqShifted) | s0),
            (uint16_t)(pio_encode_wait_irq(true, false, kIrqReady) | s0),
            (uint16_t)(pio_encode_nop() | lat | pio_encode_delay(1)),
            (uint16_t)(pio_encode_irq_set(false, kIrqLatched) | s0),
        };
        const uint32_t on = pio_encode_sideset(1, 0);
        const uint32_t off = pio_encode_sideset(1, 1);
        const uint8_t bits = addressBits();
        const uint16_t row[kRowLength] = {
            (uint16_t)(pio_encode_pull(false, true) | off),
            (uint16_t)(pio_encode_wait_irq(true, false, kIrqShifted) | off),
            (uint16_t)(pio_encode_out(pio_pins, bits) | off),
            (uint16_t)((bits < 5 ? pio_encode_out(pio_null, 5 - bits) : pio_encode_nop()) | off),
            (uint16_t)(pio_encode_irq_set(false, kIrqReady) | off),
            (uint16_t)(pio_encode_wait_irq(true, false, kIrqLatched) | off),
            (uint16_t)(pio_encode_mov(pio_x, pio_y) | off),
            (uint16_t)(pio_encode_jmp_x_dec(7) | off),
            (uint16_t)(pio_encode_out(pio_x, 27) | off),
            (uint16_t)(pio_encode_jmp_not_x(11) | off),
            (uint16_t)(pio_encode_jmp_x_dec(10) | on),
            // Rest of the window with OE high, so brightness does not change the slot length.
            (uint16_t)(pio_encode_pull(false, true) | off),
            (uint16_t)(pio_encode_out(pio_x, 32) | off),
            (uint16_t)(pio_encode_jmp_x_dec(13) | off),
        };
        for (uint i = 0; i < kDataLength; i++) _dataCode[i] = data[i];
        for (uint i = 0; i < kRowLength; i++) _rowCode[i] = row[i];
        _dataProgram = pio_program_t();
        _dataProgram.instructions = _dataCode;
        _dataProgram.length = kDataLength;
        _dataProgram.origin = -1;
        _rowProgram = pio_program_t();
        _rowProgram.instructions = _rowCode;
        _rowProgram.length = kRowLength;
        _rowProgram.origin = -1;
    }

    bool _claimPio(PIO pio) {
        if (!pio_can_add_program(pio, &_dataProgram)) return false;
        const int data = pio_claim_unused_sm(pio, false);
        const int row = pio_claim_unused_sm(pio, false);
        if (data >= 0 && row >= 0) {
            _dataOffset = pio_add_program(pio, &_dataProgram);
            if (pio_can_add_program(pio, &_rowProgram)) {
                _rowOffset = pio_add_program(pio, &_rowProgram);
                _pio = pio;
                _smData = data;
                _smRow = row;
                return true;
            }
            pio_remove_program(pio, &_dataProgram, _dataOffset);
        }
        if (data >= 0) pio_sm_unclaim(pio, data);
        if (row >= 0) pio_sm_unclaim(pio, row);
        return false;
    }

    bool _claim() {
        _buildPrograms();
        if (!_claimPio(pio0) && !_claimPio(pio1)) return false;
        _dataChannel = dma_claim_unused_channel(false);
        _dataControl = dma_claim_unused_channel(false);
        _rowChannel = dma_claim_unused_channel(false);
        _rowControl = dma_claim_unused_channel(false);
        return _dataChannel >= 0 && _dataControl >= 0 && _rowChannel >= 0 && _rowControl >= 0;
    }

    void _release() {
        int* channels[] = {&_dataChannel, &_dataControl, &_rowChannel, &_rowControl};
        // Disable all first so that no channel restarts another while aborting.
        for (int* channel : channels) {
            if (*channel >= 0 && _running) hw_clear_bits(&dma_hw->ch[*channel].al1_ctrl, DMA_CH0_CTRL_TRIG_EN_BITS);
        }
        for (int* channel : channels) {
            if (*channel >= 0) {
                if (_running) dma_channel_abort(*channel);
                dma_channel_unclaim(*channel);
                *channel = -1;
            }
        }
        if (_pio) {
            pio_sm_set_enabled(_pio, _smData, false);
            pio_sm_set_enabled(_pio, _smRow, false);
            pio_remove_program(_pio, &_dataProgram, _dataOffset);
            pio_remove_program(_pio, &_rowProgram, _rowOffset);
            pio_sm_unclaim(_pio, _smData);
            pio_sm_unclaim(_pio, _smRow);
            pio_interrupt_clear(_pio, kIrqShifted);
            pio_interrupt_clear(_pio, kIrqReady);
            pio_interrupt_clear(_pio, kIrqLatched);
            _pio = nullptr;
        }
        for (int i = 0; i < 2; i++) {
            free(_data[i]);
            free(_rowWords[i]);
            _data[i] = nullptr;
            _rowWords[i] = nullptr;
        }
        _running = false;
    }

    void _setupPins() {
        const HUB75Pins& p = pins();
        // Set levels and directions in the PIO before handing the pins over: OE stays high.
        pio_sm_set_pins_with_mask(_pio, _smData, 0, (0x3Fu << p.r1) | (3u << p.clk));
        pio_sm_set_consecutive_pindirs(_pio, _smData, p.r1, 6, true);
        pio_sm_set_consecutive_pindirs(_pio, _smData, p.clk, 2, true);
        const uint32_t address = ((1u << addressBits()) - 1u) << p.a;
        pio_sm_set_pins_with_mask(_pio, _smRow, 1u << p.oe, address | (1u << p.oe));
        pio_sm_set_consecutive_pindirs(_pio, _smRow, p.a, addressBits(), true);
        pio_sm_set_consecutive_pindirs(_pio, _smRow, p.oe, 1, true);
        for (int i = 0; i < 6; i++) pio_gpio_init(_pio, p.r1 + i);
        pio_gpio_init(_pio, p.clk);
        pio_gpio_init(_pio, p.lat);
        for (int i = 0; i < addressBits(); i++) pio_gpio_init(_pio, p.a + i);
        pio_gpio_init(_pio, p.oe);
        if (invertClk()) gpio_set_outover(p.clk, GPIO_OVERRIDE_INVERT);
    }

    // Load a 32-bit value into scratch register Y before the machine runs.
    void _loadY(uint sm, uint32_t value) {
        pio_sm_put_blocking(_pio, sm, value);
        pio_sm_exec(_pio, sm, pio_encode_pull(false, true));
        pio_sm_exec(_pio, sm, pio_encode_mov(pio_y, pio_osr));
        // Mark the output shift register empty again.
        pio_sm_exec(_pio, sm, pio_encode_out(pio_null, 32));
    }

    void _setupDataMachine() {
        pio_sm_config c = pio_get_default_sm_config();
        sm_config_set_wrap(&c, _dataOffset, _dataOffset + kDataLength - 1);
        sm_config_set_out_pins(&c, pins().r1, 6);
        sm_config_set_sideset(&c, 2, false, false);
        sm_config_set_sideset_pins(&c, pins().clk);
        sm_config_set_out_shift(&c, true, true, 6);  // one byte per column
        sm_config_set_clkdiv_int_frac(&c, _divider >> 8, _divider & 0xFF);
        pio_sm_init(_pio, _smData, _dataOffset, &c);
        _loadY(_smData, columns() - 1);
    }

    void _setupRowMachine() {
        pio_sm_config c = pio_get_default_sm_config();
        sm_config_set_wrap(&c, _rowOffset, _rowOffset + kRowLength - 1);
        sm_config_set_out_pins(&c, pins().a, addressBits());
        sm_config_set_sideset(&c, 1, false, false);
        sm_config_set_sideset_pins(&c, pins().oe);
        sm_config_set_out_shift(&c, true, false, 32);
        sm_config_set_clkdiv_int_frac(&c, _divider >> 8, _divider & 0xFF);
        pio_sm_init(_pio, _smRow, _rowOffset, &c);
        const uint32_t blank = 2 * timing().blanking;
        _loadY(_smRow, blank > kRowOverhead ? blank - kRowOverhead : 0);
    }

    void _fillRowWords(uint32_t* words) const {
        for (uint32_t row = 0; row < scan(); row++) {
            for (uint8_t p = 0; p < bitDepth(); p++) {
                const uint32_t window = timing().base << p;
                const uint32_t on = hub75OnTime(window, brightness());
                // Address in bits 0-4, on-time in PIO cycles minus one above (0: stay dark).
                *words++ = row | ((on ? 2 * on - 1 : 0) << 5);
                // PIO cycles minus one that fill the window up with OE high.
                *words++ = 2 * (window - on);
            }
        }
    }

    void _setupDma(int channel, int control, uint sm, volatile uint32_t* next, size_t count,
                   dma_channel_transfer_size size) {
        dma_channel_config c = dma_channel_get_default_config(channel);
        channel_config_set_transfer_data_size(&c, size);
        channel_config_set_read_increment(&c, true);
        channel_config_set_write_increment(&c, false);
        channel_config_set_dreq(&c, pio_get_dreq(_pio, sm, true));
        channel_config_set_chain_to(&c, control);
        dma_channel_configure(channel, &c, &_pio->txf[sm], nullptr, count, false);

        dma_channel_config r = dma_channel_get_default_config(control);
        channel_config_set_transfer_data_size(&r, DMA_SIZE_32);
        channel_config_set_read_increment(&r, false);
        channel_config_set_write_increment(&r, false);
        dma_channel_configure(control, &r, &dma_hw->ch[channel].al3_read_addr_trig, next, 1, false);
    }

    // Wait until the channel reads from the buffer submitted last.
    void _waitFor(int channel, const void* buffer, size_t bytes) const {
        const uintptr_t first = (uintptr_t)buffer;
        while ((uintptr_t)dma_hw->ch[channel].read_addr - first >= bytes) tight_loop_contents();
    }

    PIO _pio = nullptr;
    uint _smData = 0;
    uint _smRow = 0;
    uint _dataOffset = 0;
    uint _rowOffset = 0;
    uint32_t _divider = 256;
    uint16_t _dataCode[kDataLength] = {};
    uint16_t _rowCode[kRowLength] = {};
    pio_program_t _dataProgram = {};
    pio_program_t _rowProgram = {};
    int _dataChannel = -1;
    int _dataControl = -1;
    int _rowChannel = -1;
    int _rowControl = -1;
    size_t _dataBytes = 0;
    uint8_t* _data[2] = {nullptr, nullptr};
    uint32_t* _rowWords[2] = {nullptr, nullptr};
    volatile uint32_t _dataNext = 0;
    volatile uint32_t _rowNext = 0;
    int _front = 0;
    int _rowFront = 0;
    bool _running = false;
};
