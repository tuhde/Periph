'use strict';

const BLACK = 0;
const WHITE = 1;

const _CMD_DRIVER_OUTPUT = 0x01;
const _CMD_GATE_VOLTAGE = 0x03;
const _CMD_SOURCE_VOLTAGE = 0x04;
const _CMD_NON_OVERLAP = 0x0B;
const _CMD_SOFT_START = 0x0C;
const _CMD_GATE_START = 0x0F;
const _CMD_DEEP_SLEEP = 0x10;
const _CMD_DATA_ENTRY = 0x11;
const _CMD_WRITE_TEMP = 0x1A;
const _CMD_LOAD_TEMP = 0x1D;
const _CMD_ACTIVATE = 0x20;
const _CMD_UPDATE_CTRL1 = 0x21;
const _CMD_UPDATE_CTRL2 = 0x22;
const _CMD_RAM = 0x24;
const _CMD_VCOM = 0x2C;
const _CMD_LUT = 0x32;
const _CMD_DUMMY_LINE = 0x3A;
const _CMD_GATE_WIDTH = 0x3B;
const _CMD_BORDER = 0x3C;
const _CMD_RAM_X = 0x44;
const _CMD_RAM_Y = 0x45;
const _CMD_COUNTER_X = 0x4E;
const _CMD_COUNTER_Y = 0x4F;

const MAX_WIDTH = 240;
const MAX_HEIGHT = 320;

const _clamp = (v, lo, hi) => Math.max(lo, Math.min(hi, v));
// round half up for the non-negative voltage step counts
const _round = (v) => Math.floor(v + 0.5);

function _reverseBits(v) {
    v = ((v & 0xF0) >> 4) | ((v & 0x0F) << 4);
    v = ((v & 0xCC) >> 2) | ((v & 0x33) << 2);
    return ((v & 0xAA) >> 1) | ((v & 0x55) << 1);
}

/**
 * IL3820 black/white e-paper controller — minimal interface.
 *
 * Drives an electrophoretic panel of up to 240 source x 320 gate outputs. The
 * driver keeps the picture in a framebuffer and sends it on show(), which writes
 * the RAM, loads the OTP waveform for 25 °C (the chip has no temperature sensor
 * of its own) and runs a full display update. show() resolves when BUSY is low
 * again (several seconds). If the module's OTP holds no usable waveform, use
 * IL3820Full.writeLut() with the vendor waveform.
 *
 * The connection is a DisplayConnection (see specs/transport_display.md) in
 * SIMPLEX wiring that owns CS#, D/C#, RES# and BUSY; RES# and BUSY must be
 * wired. BUSY is active high, the SPI clock must not exceed 4 MHz. Build it with
 * resetPulseUs >= 10000. Every command is sent with holdCs set, so CS# stays low
 * over the command and its parameters where the connection drives CS# itself.
 *
 * The constructor starts the initialisation sequence; every method that talks to
 * the controller waits for it, and `ready()` resolves (or rejects) when done.
 *
 * @param {object} connection - A DisplayConnection.
 * @param {object} [options]
 * @param {number} [options.width=240] - Pixels per row, 1..240 (the row stride is ceil(width / 8)).
 * @param {number} [options.height=320] - Rows, 16..320.
 * @param {number|null} [options.busyTimeoutMs=30000] - Limit for every BUSY wait in
 *   milliseconds, or null for no limit.
 * @throws {RangeError} If width or height is out of range.
 */
class IL3820Minimal {
    constructor(connection, { width = MAX_WIDTH, height = MAX_HEIGHT, busyTimeoutMs = 30000 } = {}) {
        if (!Number.isInteger(width) || width < 1 || width > MAX_WIDTH) {
            throw new RangeError(`width must be in 1..${MAX_WIDTH}`);
        }
        if (!Number.isInteger(height) || height < 16 || height > MAX_HEIGHT) {
            throw new RangeError(`height must be in 16..${MAX_HEIGHT}`);
        }
        this._conn = connection;
        this._width = width;
        this._height = height;
        this._timeout = busyTimeoutMs;
        this._rowBytes = Math.ceil(width / 8);
        this._size = this._rowBytes * height;
        this._fb = Buffer.alloc(this._size, 0xFF);
        this._userLut = null;
        this._external = false;
        this._initialDisplay = true;
        this._updateCtrl1 = null;
        this._temperature = 25.0;
        this._gateStart = 0;
        this._flipH = false;
        this._flipV = false;
        this._gateScan = 0;
        this._asleep = false;
        this._ready = this._initSequence();
        this._ready.catch(() => {}); // surfaced through ready() and the first awaited call
    }

    /** @returns {number} Panel width in pixels. */
    get width() { return this._width; }

    /** @returns {number} Panel height in pixels. */
    get height() { return this._height; }

    /**
     * Resolves when initialisation has finished; rejects if it failed.
     * @returns {Promise<void>}
     */
    ready() { return this._ready; }

    /**
     * Fill the framebuffer with one colour. The panel is unchanged until show().
     * @param {number} [color=WHITE] - WHITE or BLACK.
     */
    clear(color = WHITE) {
        this._fb.fill(color === WHITE ? 0xFF : 0x00);
    }

    /**
     * Set one pixel in the framebuffer. Out-of-range coordinates are ignored.
     * @param {number} x - Column, 0 <= x < width.
     * @param {number} y - Row, 0 <= y < height.
     * @param {number} [color=BLACK] - BLACK or WHITE.
     */
    setPixel(x, y, color = BLACK) {
        if (x < 0 || y < 0 || x >= this._width || y >= this._height) return;
        const index = y * this._rowBytes + (x >> 3);
        const mask = 0x80 >> (x & 7);
        if (color === WHITE) this._fb[index] |= mask;
        else this._fb[index] &= ~mask & 0xFF;
    }

    /**
     * Write the framebuffer to the controller RAM and run a full display update.
     * A sleeping controller is woken (hardware reset + initialisation) first.
     * @returns {Promise<void>}
     * @throws {Error} If a BUSY wait exceeds busyTimeoutMs.
     */
    async show() {
        await this._ready;
        if (this._asleep) await this._wake();
        await this._writeWindow(0, this._rowBytes - 1, 0, this._height - 1);
        await this._update();
    }

    /**
     * Enter deep sleep (the RAM is not retained). Only a hardware reset restores
     * communication; show() and Full.wake() do that. The panel keeps its image.
     * @returns {Promise<void>}
     */
    async sleep() {
        await this._ready;
        await this._deepSleep();
    }

    // -- internals --------------------------------------------------------

    async _command(command, data = []) {
        await this._conn.sendCommand(command, data, true);
    }

    async _waitReady(timeoutMs = this._timeout) {
        if (!(await this._conn.waitBusy(true, timeoutMs))) {
            throw new Error(`IL3820: BUSY did not go low within ${timeoutMs} ms`);
        }
    }

    async _initSequence() {
        if (typeof this._conn.ready === 'function') await this._conn.ready();
        await this._conn.delayMs(10);
        await this._conn.reset();
        await this._waitReady();
        await this._writeDriverOutput();
        await this._command(_CMD_GATE_VOLTAGE, [0xEA]);
        await this._command(_CMD_SOURCE_VOLTAGE, [0x0A]);
        await this._command(_CMD_DUMMY_LINE, [0x02]);
        await this._command(_CMD_GATE_WIDTH, [0x08]);
        await this._command(_CMD_BORDER, [0x33]);
        await this._writeDataEntry();
        await this._setWindow(0, this._rowBytes - 1, 0, this._height - 1);
        await this._setCounters(0, 0);
        if (this._updateCtrl1 !== null) await this._command(_CMD_UPDATE_CTRL1, [this._updateCtrl1]);
        if (this._userLut !== null) await this._command(_CMD_LUT, this._userLut);
    }

    async _wake() {
        this._asleep = false;
        await this._initSequence(); // re-sends a user waveform: the registers do not survive the reset
    }

    async _deepSleep() {
        // BUSY stays high until the next hardware reset, so there is no wait here
        await this._command(_CMD_DEEP_SLEEP, [0x01]);
        this._asleep = true;
    }

    async _writeDriverOutput() {
        const last = this._height - 1;
        await this._command(_CMD_DRIVER_OUTPUT, [last & 0xFF, last >> 8, this._gateScan]);
        if (this._gateStart !== 0) {
            await this._command(_CMD_GATE_START, [this._gateStart & 0xFF, this._gateStart >> 8]);
        }
    }

    async _writeDataEntry() {
        // AM = 0 (X first); ID1/ID0 = Y/X increment, cleared when mirrored
        let mode = 0x03;
        if (this._flipH) mode &= ~0x01;
        if (this._flipV) mode &= ~0x02;
        await this._command(_CMD_DATA_ENTRY, [mode]);
    }

    _ramX(columnByte) { return this._flipH ? this._rowBytes - 1 - columnByte : columnByte; }

    _ramY(row) { return this._flipV ? this._height - 1 - row : row; }

    async _setWindow(bx0, bx1, y0, y1) {
        const ys = this._ramY(y0);
        const ye = this._ramY(y1);
        await this._command(_CMD_RAM_X, [this._ramX(bx0), this._ramX(bx1)]);
        await this._command(_CMD_RAM_Y, [ys & 0xFF, ys >> 8, ye & 0xFF, ye >> 8]);
    }

    async _setCounters(columnByte, row) {
        const y = this._ramY(row);
        await this._command(_CMD_COUNTER_X, [this._ramX(columnByte)]);
        await this._command(_CMD_COUNTER_Y, [y & 0xFF, y >> 8]);
    }

    // The window's bytes of the framebuffer, always as a copy.
    _windowBytes(bx0, bx1, y0, y1) {
        const count = bx1 - bx0 + 1;
        const out = Buffer.alloc(count * (y1 - y0 + 1));
        for (let row = y0; row <= y1; row++) {
            const start = row * this._rowBytes + bx0;
            this._fb.copy(out, (row - y0) * count, start, start + count);
        }
        if (this._flipH) {
            // X decrement mirrors the byte order only; the 8 pixels of a byte are mirrored here
            for (let i = 0; i < out.length; i++) out[i] = _reverseBits(out[i]);
        }
        return out;
    }

    async _writeWindow(bx0, bx1, y0, y1) {
        await this._setCounters(bx0, y0);
        await this._command(_CMD_RAM, this._windowBytes(bx0, bx1, y0, y1));
    }

    async _run(stages) {
        await this._command(_CMD_UPDATE_CTRL2, [stages]);
        await this._command(_CMD_ACTIVATE);
        await this._waitReady();
    }

    async _update() {
        if (this._userLut === null) {
            // 0xFF: clock, charge pump, load temperature, load LUT, initial display, pattern
            // display, charge pump off, clock off; 0xF7 skips the initial display
            if (this._external) {
                await this._command(_CMD_LOAD_TEMP);
                await this._waitReady();
            } else {
                const v = (Math.floor(this._temperature * 16 + 2048.5) - 2048) & 0xFFF;
                await this._command(_CMD_WRITE_TEMP, [(v >> 4) & 0xFF, (v & 0x0F) << 4]);
            }
            await this._run(this._initialDisplay ? 0xFF : 0xF7);
        } else {
            await this._run(0xC0);
            await this._run(this._initialDisplay ? 0x0C : 0x04);
            await this._run(0x03);
        }
        // history buffer sync (assumed, see the spec): write the frame a second time
        await this._writeWindow(0, this._rowBytes - 1, 0, this._height - 1);
    }
}

/**
 * IL3820 black/white e-paper controller — full interface.
 *
 * Extends IL3820Minimal with drawing helpers, RAM-window updates, temperature
 * (host value or external I2C sensor), the initial display stage, mirroring and
 * gate scan order, gate/source/VCOM voltages, frame timing, non-overlap, border,
 * soft start, a user waveform and a raw command.
 */
class IL3820Full extends IL3820Minimal {
    // -- framebuffer ------------------------------------------------------

    /**
     * Colour of one framebuffer pixel.
     * @param {number} x - Column.
     * @param {number} y - Row.
     * @returns {number} BLACK or WHITE (BLACK when out of range).
     */
    getPixel(x, y) {
        if (x < 0 || y < 0 || x >= this._width || y >= this._height) return BLACK;
        const index = y * this._rowBytes + (x >> 3);
        return (this._fb[index] & (0x80 >> (x & 7))) ? WHITE : BLACK;
    }

    /**
     * Bresenham line into the framebuffer.
     * @param {number} x0 - Start column.
     * @param {number} y0 - Start row.
     * @param {number} x1 - End column.
     * @param {number} y1 - End row.
     * @param {number} [color=BLACK] - BLACK or WHITE.
     */
    drawLine(x0, y0, x1, y1, color = BLACK) {
        const dx = Math.abs(x1 - x0);
        const dy = -Math.abs(y1 - y0);
        const sx = x0 < x1 ? 1 : -1;
        const sy = y0 < y1 ? 1 : -1;
        let err = dx + dy;
        for (;;) {
            this.setPixel(x0, y0, color);
            if (x0 === x1 && y0 === y1) break;
            const e2 = 2 * err;
            if (e2 >= dy) { err += dy; x0 += sx; }
            if (e2 <= dx) { err += dx; y0 += sy; }
        }
    }

    /**
     * Rectangle outline or filled rectangle into the framebuffer.
     * @param {number} x - Left column.
     * @param {number} y - Top row.
     * @param {number} w - Width in pixels.
     * @param {number} h - Height in pixels.
     * @param {number} [color=BLACK] - BLACK or WHITE.
     * @param {boolean} [fill=false] - true fills the rectangle.
     */
    drawRect(x, y, w, h, color = BLACK, fill = false) {
        if (w <= 0 || h <= 0) return;
        if (fill) {
            for (let j = 0; j < h; j++) {
                for (let i = 0; i < w; i++) this.setPixel(x + i, y + j, color);
            }
            return;
        }
        this.drawLine(x, y, x + w - 1, y, color);
        this.drawLine(x, y + h - 1, x + w - 1, y + h - 1, color);
        this.drawLine(x, y, x, y + h - 1, color);
        this.drawLine(x + w - 1, y, x + w - 1, y + h - 1, color);
    }

    /**
     * Copy a 1-bit-per-pixel bitmap into the framebuffer. Row-major, MSB-first,
     * rows padded to whole bytes. Set bits are drawn in color, clear bits leave
     * the framebuffer unchanged.
     * @param {number} x - Left column.
     * @param {number} y - Top row.
     * @param {Buffer|Uint8Array|number[]} data - Bitmap bytes.
     * @param {number} w - Bitmap width in pixels.
     * @param {number} h - Bitmap height in pixels.
     * @param {number} [color=BLACK] - BLACK or WHITE.
     */
    blit(x, y, data, w, h, color = BLACK) {
        if (w <= 0 || h <= 0) return;
        const rowBytes = Math.ceil(w / 8);
        for (let j = 0; j < h; j++) {
            for (let i = 0; i < w; i++) {
                if (data[j * rowBytes + (i >> 3)] & (0x80 >> (i & 7))) this.setPixel(x + i, y + j, color);
            }
        }
    }

    // -- updates ----------------------------------------------------------

    /**
     * Write only the RAM window covering a region, then run a full update. x and w
     * are widened to whole 8-pixel columns and the region is clipped to the panel.
     * Saves SPI time, not refresh time; call show() once first.
     * @param {number} x - Left column.
     * @param {number} y - Top row.
     * @param {number} w - Width in pixels.
     * @param {number} h - Height in pixels.
     * @returns {Promise<void>}
     * @throws {RangeError} If the region is empty or outside the panel.
     */
    async showRegion(x, y, w, h) {
        if (w <= 0 || h <= 0) throw new RangeError('empty window');
        if (x < 0) { w += x; x = 0; }
        if (y < 0) { h += y; y = 0; }
        if (x >= this._width || y >= this._height || w <= 0 || h <= 0) {
            throw new RangeError('window outside the panel');
        }
        const bx0 = x >> 3;
        const bx1 = Math.min(x + w - 1, this._width - 1) >> 3;
        const y1 = Math.min(y + h - 1, this._height - 1);
        await this._ready;
        if (this._asleep) await this._wake();
        await this._setWindow(bx0, bx1, y, y1);
        await this._writeWindow(bx0, bx1, y, y1);
        await this._setWindow(0, this._rowBytes - 1, 0, this._height - 1);
        await this._update();
    }

    /**
     * Run the display update again from the current RAM. The RAM is not rewritten
     * for the update itself (the history buffer is synchronised afterwards, as in
     * show()). After sleep() the RAM content is undefined: use show().
     * @returns {Promise<void>}
     */
    async refresh() {
        await this._ready;
        if (this._asleep) await this._wake();
        await this._update();
    }

    /**
     * Set the temperature that selects the OTP waveform. The chip has no
     * temperature sensor: the value is written to the temperature register
     * (0x1A) before every OTP-waveform update. Nothing is sent now.
     * @param {number} celsius - -128.0..127.9375 °C (clamped), default 25.0.
     */
    setTemperature(celsius) {
        this._temperature = _clamp(celsius, -128.0, 127.9375);
    }

    /**
     * Load the temperature from an I2C sensor on TSCL/TSDA.
     * @param {boolean} enabled - true sends 0x1D (load the temperature register from
     *   the sensor) instead of writing the temperature register; false (default)
     *   uses setTemperature().
     */
    useExternalSensor(enabled) {
        this._external = !!enabled;
    }

    /**
     * Include or skip the initial display stage of the update. The stage drives
     * every pixel to a fixed grey state first (a full-screen flash on most
     * panels). Skipping it gives a faster, differential update and needs a
     * correct history buffer (never after deep sleep or a power cycle).
     * @param {boolean} enabled - true (default) includes it; false skips it.
     */
    setInitialDisplay(enabled) {
        this._initialDisplay = !!enabled;
    }

    /**
     * Display update control 1 (0x21): initial update option and OLD-RAM bypass.
     * @param {number} option - Initial update option 0..3 (A[1:0]; 1 = GS0 -> GS1 is
     *   the power-on value).
     * @param {boolean} [bypass=false] - true replaces the history buffer with a constant (A[7]).
     * @param {number} [bypassValue=0] - The constant, 0 or 1 (A[4]).
     * @returns {Promise<void>}
     */
    async setInitialUpdate(option, bypass = false, bypassValue = 0) {
        await this._ready;
        this._updateCtrl1 = (bypass ? 0x80 : 0) | ((bypassValue & 1) ? 0x10 : 0) | (option & 0x03);
        await this._command(_CMD_UPDATE_CTRL1, [this._updateCtrl1]);
    }

    /**
     * Hardware reset and initialisation (exit from deep sleep). The framebuffer,
     * temperature, flip, gate scan, initial update control and a user waveform are
     * kept (the waveform is sent again); other settings return to the
     * initialisation values. The RAM is undefined afterwards: the next show()
     * rewrites it.
     * @returns {Promise<void>}
     */
    async wake() {
        await this._ready;
        await this._wake();
    }

    /**
     * Wait for BUSY to go low.
     * @param {number|null} [timeoutMs] - Limit in milliseconds, null for no limit;
     *   the constructor's busyTimeoutMs when omitted.
     * @returns {Promise<void>}
     * @throws {Error} If BUSY stays high longer than the limit.
     */
    async waitBusy(timeoutMs = this._timeout) {
        await this._ready;
        await this._waitReady(timeoutMs);
    }

    // -- settings ---------------------------------------------------------

    /**
     * Mirror the picture; takes effect with the next show(). The data-entry
     * direction and RAM window change, the framebuffer does not.
     * @param {boolean} horizontal - Mirror left/right.
     * @param {boolean} vertical - Mirror top/bottom.
     * @returns {Promise<void>}
     */
    async setFlip(horizontal, vertical) {
        await this._ready;
        this._flipH = !!horizontal;
        this._flipV = !!vertical;
        await this._writeDataEntry();
        await this._setWindow(0, this._rowBytes - 1, 0, this._height - 1);
        await this._setCounters(0, 0);
    }

    /**
     * Gate scan order and direction (driver output control B[2:0]).
     * @param {boolean} gd - First output gate line (G1 instead of G0).
     * @param {boolean} sm - Interlaced scan order.
     * @param {boolean} tb - Scan from the last gate line to the first.
     * @param {number} [start=0] - First scanned gate line (command 0x0F).
     * @returns {Promise<void>}
     */
    async setGateScan(gd, sm, tb, start = 0) {
        await this._ready;
        this._gateScan = (gd ? 0x04 : 0) | (sm ? 0x02 : 0) | (tb ? 0x01 : 0);
        this._gateStart = _clamp(start, 0, this._height - 1);
        await this._writeDriverOutput();
        if (this._gateStart === 0) await this._command(_CMD_GATE_START, [0, 0]);
    }

    /**
     * Gate driving voltages VGH and VGL (command 0x03).
     * @param {number} vgh - 15.0..22.0 V in 0.5 V steps (clamped).
     * @param {number} vgl - -15.0..-20.0 V in 0.5 V steps (clamped).
     * @returns {Promise<void>}
     */
    async setGateVoltage(vgh, vgl) {
        await this._ready;
        const code = (_round((_clamp(vgh, 15.0, 22.0) - 15.0) / 0.5) << 4)
            | _round((-_clamp(vgl, -20.0, -15.0) - 15.0) / 0.5);
        await this._command(_CMD_GATE_VOLTAGE, [code]);
    }

    /**
     * Source driving voltage VSH = -VSL (command 0x04).
     * @param {number} volts - 10.0..17.0 V in 0.5 V steps (clamped).
     * @returns {Promise<void>}
     */
    async setSourceVoltage(volts) {
        await this._ready;
        await this._command(_CMD_SOURCE_VOLTAGE, [_round((_clamp(volts, 10.0, 17.0) - 10.0) / 0.5)]);
    }

    /**
     * VCOM register (command 0x2C), raw value. The datasheet gives no code table;
     * the register is loaded from OTP at reset.
     * @param {number} code - Register byte.
     * @returns {Promise<void>}
     */
    async setVcom(code) {
        await this._ready;
        await this._command(_CMD_VCOM, [code & 0xFF]);
    }

    /**
     * Frame rate: dummy line period (0x3A) and gate line width (0x3B).
     * @param {number} dummyLines - 0..127 (default 2).
     * @param {number} gateWidth - 0..15 (default 8 = 62 us, see the TGate table in the spec).
     * @returns {Promise<void>}
     */
    async setFrameTiming(dummyLines, gateWidth) {
        await this._ready;
        await this._command(_CMD_DUMMY_LINE, [dummyLines & 0x7F]);
        await this._command(_CMD_GATE_WIDTH, [gateWidth & 0x0F]);
    }

    /**
     * Gate/source non-overlap period (command 0x0B).
     * @param {number} clocks - Oscillator clocks, even, 4..28 (clamped; default 10).
     * @returns {Promise<void>}
     */
    async setNonOverlap(clocks) {
        await this._ready;
        await this._command(_CMD_NON_OVERLAP, [_clamp(clocks, 4, 28) >> 1]);
    }

    /**
     * Border waveform control (command 0x3C).
     * @param {number} value - Raw register byte (0x33 after initialisation: GS1 -> GS1, white).
     * @returns {Promise<void>}
     */
    async setBorder(value) {
        await this._ready;
        await this._command(_CMD_BORDER, [value & 0xFF]);
    }

    /**
     * Booster soft start (command 0x0C).
     * @param {number} a - Phase 1 setting (bit 7 = 1).
     * @param {number} b - Phase 2 setting (bit 7 = 1).
     * @param {number} c - Phase 3 setting (bit 7 = 1).
     * @returns {Promise<void>}
     */
    async setSoftStart(a, b, c) {
        await this._ready;
        await this._command(_CMD_SOFT_START, [a, b, c]);
    }

    /**
     * Load a user waveform. Subsequent updates skip the temperature and LUT load
     * stages and run the clock / charge-pump / display sequence only;
     * useOtpWaveform() returns to the OTP waveform. The waveform is sent again
     * after wake().
     * @param {Buffer|Uint8Array|number[]} lut - 30 bytes (waveform setting bytes
     *   0..29, command 0x32): 20 voltage-select bytes followed by 10 phase-length bytes.
     * @returns {Promise<void>}
     * @throws {RangeError} If lut is not 30 bytes long.
     */
    async writeLut(lut) {
        if (lut.length !== 30) throw new RangeError('lut must be 30 bytes');
        const bytes = Buffer.from(lut);
        await this._ready;
        await this._command(_CMD_LUT, bytes);
        this._userLut = bytes;
    }

    /** Return to the OTP waveform selected by the temperature. */
    useOtpWaveform() {
        this._userLut = null;
    }

    /**
     * Send a raw command and parameters (escape hatch); no BUSY wait.
     * @param {number} command - Command byte.
     * @param {Buffer|Uint8Array|number[]} [data=[]] - Parameter bytes.
     * @returns {Promise<void>}
     */
    async sendCommand(command, data = []) {
        await this._ready;
        await this._command(command, data);
    }
}

module.exports = { IL3820Minimal, IL3820Full, BLACK, WHITE };
