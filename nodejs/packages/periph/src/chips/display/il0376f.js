'use strict';

const BLACK = 0;
const GRAY1 = 1;
const GRAY2 = 2;
const WHITE = 3;
const RED = 4;

const MODE_KW = 0;
const MODE_KWR = 1;

const _CMD_PSR = 0x00;
const _CMD_PWR = 0x01;
const _CMD_POF = 0x02;
const _CMD_PON = 0x04;
const _CMD_BTST = 0x06;
const _CMD_DTM1 = 0x10;
const _CMD_DRF = 0x12;
const _CMD_DTM2 = 0x13;
const _CMD_LUT = 0x20;
const _CMD_PLL = 0x30;
const _CMD_TSC = 0x40;
const _CMD_TSE = 0x41;
const _CMD_CDI = 0x50;
const _CMD_LPD = 0x51;
const _CMD_TRES = 0x61;
const _CMD_REV = 0x70;
const _CMD_FLG = 0x71;
const _CMD_VV = 0x81;
const _CMD_VDCS = 0x82;

const MAX_WIDTH = 200;
const MAX_HEIGHT = 300;

const _ZEROS = Buffer.alloc(512);

// PLL frame rate in Hz, [M - 1][N - 1] (power-on M = 5, N = 2 = 50 Hz)
const _PLL_RATES = [
    [20, 10, 7, 5, 4, 3, 3],
    [39, 20, 13, 10, 8, 7, 6],
    [59, 29, 20, 15, 12, 10, 8],
    [78, 39, 26, 20, 16, 13, 11],
    [98, 50, 33, 24, 20, 16, 14],
    [117, 59, 39, 29, 23, 20, 17],
    [137, 68, 46, 34, 27, 23, 20],
];

function _invert(buf) {
    const out = Buffer.allocUnsafe(buf.length);
    for (let i = 0; i < buf.length; i++) out[i] = buf[i] ^ 0xFF;
    return out;
}

function _code(value, base, step, maxCode) {
    const c = Math.floor((value - base) / step + 0.5);
    return Math.max(0, Math.min(maxCode, c));
}

/** Normalise a waveform (120 bytes or eight 15-byte LUTs) to an array of eight Buffers. */
function _splitWaveform(waveform) {
    if (waveform === null || waveform === undefined) throw new RangeError('waveform is required');
    if (Buffer.isBuffer(waveform) || waveform instanceof Uint8Array ||
        (Array.isArray(waveform) && waveform.length > 0 && typeof waveform[0] === 'number')) {
        if (waveform.length !== 120) throw new RangeError('waveform must be 120 bytes (eight 15-byte LUTs)');
        const buf = Buffer.from(waveform);
        return Array.from({ length: 8 }, (_, i) => buf.subarray(i * 15, (i + 1) * 15));
    }
    const luts = Array.from(waveform, (lut) => Buffer.from(lut));
    if (luts.length !== 8 || luts.some((lut) => lut.length !== 15)) {
        throw new RangeError('waveform must be eight 15-byte LUTs');
    }
    return luts;
}

/**
 * IL0376F black/white/red e-paper controller — minimal interface.
 *
 * Drives a 200 x 300 (up to 200 source x 300 gate) electrophoretic panel
 * (Waveshare 1.54inch e-Paper (B/C) V1 believed, unverified). The datasheet is
 * the Good Display IL0376F specification (2016-04-07). The chip has no OTP
 * waveform: the eight LUTs (VCOM1, White, Black, Gray1, Gray2, VCOM2, Red0,
 * Red1) are a required argument and are written after every reset. The driver
 * keeps the picture in a framebuffer and sends it on show(). Every update is
 * DTM1 + DTM2 -> PON -> DRF -> POF, waiting on BUSY_N after each power/refresh
 * step; show() resolves only when the whole refresh is done (no stated
 * duration; not yet measured).
 *
 * The connection is a DisplayConnection (see specs/transport_display.md) that
 * owns CS#, D/C#, RES# and BUSY_N. BUSY_N is active low. The chip allows CSB
 * high between a command and its parameters, so no hold_cs extension is needed.
 *
 * The constructor starts the initialisation sequence; every method waits for
 * it, and `ready()` resolves (or rejects, e.g. on a BUSY_N timeout) when it is
 * done.
 *
 * Pixel format: the black/white plane (DTM1) has 2 bits per pixel, 4 pixels per
 * byte, pixel 1 in D7:D6 (CDI.DDX = 1: 00 black, 01 Gray1, 10 Gray2, 11 white);
 * the red plane (DTM2) has 1 bit per pixel (1 = red, assumed). A red pixel is
 * stored as white in the black/white plane plus a set red bit. The drive is per
 * pixel value, not NEW/OLD. Nothing here is verified on a panel; the waveform is
 * the open problem (see specs/display/il0376f.md).
 *
 * @param {object} connection - A DisplayConnection (SIMPLEX wiring is enough).
 * @param {Buffer|Uint8Array|number[]|Array<Buffer|number[]>} waveform - The eight
 *   15-byte LUTs for commands 0x20..0x27, as 120 bytes or eight 15-byte values.
 *   There is no default.
 * @param {object} [options]
 * @param {number} [options.width=200] - Pixels per row, even, 2..200.
 * @param {number} [options.height=300] - Rows, 1..300.
 * @param {number|null} [options.busyTimeoutMs=30000] - Limit for every BUSY_N wait in
 *   milliseconds, or null for no limit. The default of 30 s is a driver choice, not a datasheet value.
 * @throws {RangeError} If width, height or waveform is invalid.
 */
class IL0376FMinimal {
    constructor(connection, waveform, { width = MAX_WIDTH, height = MAX_HEIGHT, busyTimeoutMs = 30000 } = {}) {
        if (!Number.isInteger(width) || width < 2 || width > MAX_WIDTH || width % 2 !== 0) {
            throw new RangeError(`width must be even in 2..${MAX_WIDTH}`);
        }
        if (!Number.isInteger(height) || height < 1 || height > MAX_HEIGHT) {
            throw new RangeError(`height must be in 1..${MAX_HEIGHT}`);
        }
        this._luts = _splitWaveform(waveform);
        this._conn = connection;
        this._width = width;
        this._height = height;
        this._timeout = busyTimeoutMs;
        this._bwRow = Math.ceil(width / 4);
        this._redRow = Math.ceil(width / 8);
        this._bwSize = this._bwRow * height;
        this._redSize = this._redRow * height;
        this._bw = Buffer.alloc(this._bwSize, 0xFF);
        this._red = null;
        this._mode = MODE_KW;
        this._psr = 0xDF;
        this._pwr = [0x0F, 0x00, 0x08, 0x08];
        this._cdi = 0x17;
        this._ddx = 1;
        this._tse = 0x80;
        this._powered = false;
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
     * @param {number} [color=WHITE] - WHITE, GRAY1, GRAY2 or BLACK; RED in MODE_KWR (BLACK in MODE_KW).
     */
    clear(color = WHITE) {
        const red = color === RED && this._mode === MODE_KWR;
        const level = color === RED ? (red ? 3 : 0) : color & 3;
        this._bw.fill(level * 0x55);
        if (red) {
            this._red = Buffer.alloc(this._redSize, 0xFF);
        } else if (this._red !== null) {
            this._red.fill(0);
        }
    }

    /**
     * Set one pixel in the framebuffer. Out-of-range coordinates are ignored.
     * In MODE_KWR the red plane is allocated on the first RED pixel and the
     * black/white plane holds white under it; in MODE_KW RED is drawn as BLACK.
     * @param {number} x - Column, 0 <= x < width.
     * @param {number} y - Row, 0 <= y < height.
     * @param {number} [color=BLACK] - BLACK, GRAY1, GRAY2, WHITE or RED.
     */
    setPixel(x, y, color = BLACK) {
        if (x < 0 || y < 0 || x >= this._width || y >= this._height) return;
        const red = color === RED && this._mode === MODE_KWR;
        const level = color === RED ? (red ? 3 : 0) : color & 3;
        let index = y * this._bwRow + (x >> 2);
        const shift = 6 - 2 * (x & 3);
        this._bw[index] = (this._bw[index] & ~(3 << shift) & 0xFF) | (level << shift);
        index = y * this._redRow + (x >> 3);
        const mask = 0x80 >> (x & 7);
        if (red) {
            if (this._red === null) this._red = Buffer.alloc(this._redSize);
            this._red[index] |= mask;
        } else if (this._red !== null) {
            this._red[index] &= ~mask & 0xFF;
        }
    }

    /**
     * Write both planes to the controller and run a full display update.
     *
     * DTM1, DTM2, PON, wait BUSY_N, DRF, wait BUSY_N, POF, wait BUSY_N. A
     * powered-down controller (sleep()) is re-initialised (hardware reset +
     * LUTs) first.
     * @returns {Promise<void>}
     * @throws {Error} If a BUSY_N wait exceeds busyTimeoutMs.
     */
    async show() {
        await this._ready;
        if (this._asleep) await this._wake();
        await this._writePlanes();
        await this._powerCycleRefresh();
    }

    /**
     * Power the controller off (POF if powered). The chip has no deep sleep.
     * The panel keeps its image. wake() or the next show() re-initialises (the
     * LUT registers are lost on a hardware reset).
     * @returns {Promise<void>}
     */
    async sleep() {
        await this._ready;
        if (this._powered) await this._powerOff();
        this._asleep = true;
    }

    async _waitReady(timeoutMs = this._timeout) {
        if (!(await this._conn.waitBusy(false, timeoutMs))) {
            throw new Error(`IL0376F: BUSY_N did not go high within ${timeoutMs} ms`);
        }
    }

    async _initSequence() {
        this._powered = false;
        if (typeof this._conn.ready === 'function') await this._conn.ready();
        await this._conn.reset();
        await this._waitReady();
        await this._conn.sendCommand(_CMD_PSR, [this._psr]);
        await this._conn.sendCommand(_CMD_PWR, this._pwr);
        await this._conn.sendCommand(_CMD_TRES, [this._width & 0xFE, (this._height >> 8) & 1, this._height & 0xFF]);
        await this._conn.sendCommand(_CMD_CDI, [this._cdi]);
        await this._conn.sendCommand(_CMD_TSE, [this._tse]);
        await this._writeLuts();
    }

    async _writeLuts() {
        for (let i = 0; i < 8; i++) await this._conn.sendCommand(_CMD_LUT + i, this._luts[i]);
    }

    async _wake() {
        this._asleep = false;
        await this._initSequence();
    }

    async _sendZeros(total) {
        while (total > 0) {
            const n = Math.min(total, _ZEROS.length);
            await this._conn.sendData(_ZEROS.subarray(0, n));
            total -= n;
        }
    }

    async _writePlanes() {
        await this._conn.sendCommand(_CMD_DTM1);
        await this._conn.sendData(this._ddx ? this._bw : _invert(this._bw));
        await this._conn.sendCommand(_CMD_DTM2);
        if (this._red === null) await this._sendZeros(this._redSize);
        else await this._conn.sendData(this._red);
    }

    async _powerCycleRefresh() {
        await this._powerOn();
        await this._conn.sendCommand(_CMD_DRF);
        await this._waitReady();
        await this._powerOff();
    }

    async _powerOn() {
        await this._conn.sendCommand(_CMD_PON);
        this._powered = true;
        await this._waitReady();
    }

    async _powerOff() {
        await this._conn.sendCommand(_CMD_POF);
        this._powered = false;
        await this._waitReady();
    }
}

/**
 * IL0376F black/white/red e-paper controller — full interface.
 *
 * Extends IL0376FMinimal with drawing helpers, pixel mode / scan direction,
 * power, VCOM, frame rate, soft start, CDI, temperature-sensor source, waveform
 * replacement and the read commands (status, temperature, revision, VCOM, low
 * power). The chip has no partial window, deep sleep, auto sequence or OTP.
 *
 * Register layouts follow the IL0376F datasheet; see specs/display/il0376f.md. The read*
 * methods need a half-duplex wire mode (the controller drives the shared
 * DIN/DOUT line); with a SIMPLEX connection they reject.
 */
class IL0376FFull extends IL0376FMinimal {
    // -- framebuffer ------------------------------------------------------

    /**
     * Colour of one framebuffer pixel.
     * @param {number} x - Column.
     * @param {number} y - Row.
     * @returns {number} BLACK, GRAY1, GRAY2, WHITE or RED (BLACK when out of range).
     */
    getPixel(x, y) {
        if (x < 0 || y < 0 || x >= this._width || y >= this._height) return BLACK;
        if (this._red !== null && (this._red[y * this._redRow + (x >> 3)] & (0x80 >> (x & 7)))) return RED;
        return (this._bw[y * this._bwRow + (x >> 2)] >> (6 - 2 * (x & 3))) & 3;
    }

    /**
     * Bresenham line into the framebuffer.
     * @param {number} x0 - Start column.
     * @param {number} y0 - Start row.
     * @param {number} x1 - End column.
     * @param {number} y1 - End row.
     * @param {number} [color=BLACK] - BLACK, GRAY1, GRAY2, WHITE or RED.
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
     * @param {number} [color=BLACK] - BLACK, GRAY1, GRAY2, WHITE or RED.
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
     * @param {number} [color=BLACK] - BLACK, GRAY1, GRAY2, WHITE or RED.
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
     * Hardware reset and initialisation (LUTs rewritten). Framebuffers are kept.
     * @returns {Promise<void>}
     */
    async wake() {
        await this._ready;
        await this._wake();
    }

    /**
     * Wait for BUSY_N to go high.
     * @param {number|null} [timeoutMs] - Limit in milliseconds, null for no limit;
     *   the constructor's busyTimeoutMs when omitted.
     * @returns {Promise<boolean>} true when ready, false on timeout.
     */
    async waitBusy(timeoutMs = this._timeout) {
        await this._ready;
        return this._conn.waitBusy(false, timeoutMs);
    }

    // -- settings ---------------------------------------------------------

    /**
     * Select the pixel mode (PSR.KWR). MODE_KW (default, PSR.KWR = 1) runs LUT1
     * only; MODE_KWR (PSR.KWR = 0) runs LUT1 and LUT2 and makes RED available. In
     * MODE_KW RED is drawn as BLACK. The framebuffer is kept.
     * @param {number} mode - MODE_KW (default) or MODE_KWR.
     * @returns {Promise<void>}
     */
    async setMode(mode) {
        if (mode === MODE_KWR) {
            this._mode = MODE_KWR;
            this._psr &= ~0x10 & 0xFF;
        } else {
            this._mode = MODE_KW;
            this._psr |= 0x10;
        }
        await this._writePsr();
    }

    /**
     * Replace the eight LUTs (0x20..0x27) and write them now.
     * @param {Buffer|Uint8Array|number[]|Array<Buffer|number[]>} waveform - 120 bytes or eight 15-byte values.
     * @returns {Promise<void>}
     * @throws {RangeError} If the waveform has the wrong size.
     */
    async setWaveform(waveform) {
        this._luts = _splitWaveform(waveform);
        await this._ready;
        await this._writeLuts();
    }

    /**
     * Mirror the picture: horizontal clears SHL, vertical clears UD. The
     * framebuffer is unchanged.
     * @param {boolean} horizontal - Mirror left/right.
     * @param {boolean} vertical - Mirror top/bottom.
     * @returns {Promise<void>}
     */
    async setFlip(horizontal, vertical) {
        if (horizontal) this._psr &= ~0x04 & 0xFF;
        else this._psr |= 0x04;
        if (vertical) this._psr &= ~0x08 & 0xFF;
        else this._psr |= 0x08;
        await this._writePsr();
    }

    /**
     * Power setting (PWR, internal DC-DC); kept across wake().
     *
     * Advanced: the values must match the panel vendor's; a wrong set can drive
     * the panel outside its rating.
     * @param {number} rvshls - Source supply selection 0..3 (0 = +2.4..8 V / -2.4..-8 V,
     *   1 = +2.4..8 V / -15 V, 2 = +15 V / -2.4..-8 V, 3 = +15 V / -15 V).
     * @param {number} [vgh=20] - Gate high level 17..20 V (VGL = -(VGH - 0.7)).
     * @param {number} [vdps=4.0] - Red-LUT positive source, 2.4..8.0 V (0.2 V steps).
     * @param {number} [vdns=-4.0] - Red-LUT negative source, -2.4..-8.0 V.
     * @returns {Promise<void>}
     */
    async setPower(rvshls, vgh = 20, vdps = 4.0, vdns = -4.0) {
        await this._ready;
        const lv = Math.max(0, Math.min(3, Math.floor(20 - vgh + 0.5)));
        this._pwr = [((rvshls & 3) << 2) | 0x03, lv, _code(vdps, 2.4, 0.2, 0x1C), _code(-vdns, 2.4, 0.2, 0x1C)];
        await this._conn.sendCommand(_CMD_PWR, this._pwr);
    }

    /**
     * VCOM_DC (VDCS): 0 .. -6.3 V in 0.1 V steps.
     * @param {number} volts - VCOM voltage, e.g. the value printed on the panel label.
     * @returns {Promise<void>}
     */
    async setVcomDc(volts) {
        await this._ready;
        await this._conn.sendCommand(_CMD_VDCS, [_code(-volts, 0.0, 0.1, 0x3F)]);
    }

    /**
     * Frame rate (PLL): the nearest rate of the datasheet's M/N table.
     * @param {number} hz - Requested rate, 3..137 Hz.
     * @returns {Promise<void>}
     */
    async setFrameRate(hz) {
        await this._ready;
        let best = [5, 2];
        let diff = 1000;
        for (let m = 1; m <= 7; m++) {
            for (let n = 1; n <= 7; n++) {
                const d = Math.abs(_PLL_RATES[m - 1][n - 1] - hz);
                if (d < diff) { diff = d; best = [m, n]; }
            }
        }
        await this._conn.sendCommand(_CMD_PLL, [(best[0] << 3) | best[1]]);
    }

    /**
     * Booster soft start (BTST).
     * @param {number} a - Phase A byte.
     * @param {number} b - Phase B byte.
     * @param {number} c - Phase C byte.
     * @returns {Promise<void>}
     */
    async setSoftStart(a, b, c) {
        await this._ready;
        await this._conn.sendCommand(_CMD_BTST, [a, b, c]);
    }

    /**
     * VCOM and data interval (CDI); kept across wake().
     * @param {number} cdi - Interval, 0..15 (7 = 10 hsync, the power-on value).
     * @param {boolean} [borderFloating=false] - true floats the border (SD_BDHZ).
     * @param {number} [ddx=1] - Data polarity 1 (default: 00 = black, 11 = white) or 0
     *   (reversed); with 0 the driver inverts its black/white stream.
     * @returns {Promise<void>}
     */
    async setInterval(cdi, borderFloating = false, ddx = 1) {
        await this._ready;
        this._ddx = ddx ? 1 : 0;
        this._cdi = (borderFloating ? 0x20 : 0) | (this._ddx << 4) | (cdi & 0x0F);
        await this._conn.sendCommand(_CMD_CDI, [this._cdi]);
    }

    /**
     * Temperature sensor source (TSE); kept across wake(). The chip has no OTP
     * waveform, so the sensor is not needed for updates. The initialisation sends
     * 0x80 as the datasheet's sequences do.
     * @param {boolean} external - true selects the external LM75 (internal off).
     * @returns {Promise<void>}
     */
    async setTemperatureSensor(external) {
        await this._ready;
        this._tse = external ? 0x80 : 0x00;
        await this._conn.sendCommand(_CMD_TSE, [this._tse]);
    }

    /**
     * Send a raw command and parameters (escape hatch).
     * @param {number} command - Command byte.
     * @param {Buffer|number[]} [data=[]] - Parameter bytes.
     * @returns {Promise<void>}
     */
    async sendCommand(command, data = []) {
        await this._ready;
        await this._conn.sendCommand(command, data);
    }

    // -- reads (half-duplex wiring only) ----------------------------------

    /**
     * Read FLG: 5 I2C_ERR, 4 I2C_BUSYN, 3 data_flag, 2 PON, 1 POF, 0 BUSY_N.
     * @returns {Promise<number>} The status byte.
     */
    async readStatus() {
        return (await this._read(_CMD_FLG, 1))[0];
    }

    /**
     * Read the temperature sensor (TSC). The DC-DC must be on, so the driver
     * powers on around the read when it is off. With the external sensor selected
     * (the initialisation default) the value is the LM75 reading D[10:0] / 8 in
     * whole degrees Celsius; with the internal sensor it is the raw TS[3:0] code
     * (the datasheet layout is unclear).
     * @returns {Promise<number>} Degrees Celsius (external) or the raw TS[3:0] code (internal).
     */
    async readTemperature() {
        await this._ready;
        const wasOn = this._powered;
        if (!wasOn) await this._powerOn();
        const raw = await this._read(_CMD_TSC, 2);
        if (!wasOn) await this._powerOff();
        if (this._tse & 0x80) {
            let v = ((raw[0] << 8) | raw[1]) >> 5;
            if (v > 1023) v -= 2048;
            return Math.floor(v / 8);
        }
        return raw[0] & 0x0F;
    }

    /**
     * Read REV (one byte).
     * @returns {Promise<number>} The revision byte.
     */
    async readRevision() {
        return (await this._read(_CMD_REV, 1))[0];
    }

    /**
     * Read the measured VCOM (VV).
     * @returns {Promise<number>} Volts, -0.1 V x VV[5:0].
     */
    async readVcom() {
        return -0.1 * ((await this._read(_CMD_VV, 1))[0] & 0x3F);
    }

    /**
     * Read low-power detection (LPD).
     * @returns {Promise<boolean>} true when the supply is low (VDD < 2.5 V).
     */
    async readLowPower() {
        return ((await this._read(_CMD_LPD, 1))[0] & 1) === 0;
    }

    // -- internals --------------------------------------------------------

    async _writePsr() {
        await this._ready;
        await this._conn.sendCommand(_CMD_PSR, [this._psr]);
    }

    async _read(cmd, length) {
        await this._ready;
        await this._conn.sendCommand(cmd);
        return this._conn.readData(length);
    }
}

module.exports = {
    IL0376FMinimal, IL0376FFull,
    BLACK, GRAY1, GRAY2, WHITE, RED, MODE_KWR, MODE_KW, MAX_WIDTH, MAX_HEIGHT,
};
