'use strict';

const BLACK = 0;
const WHITE = 1;
const RED = 2;

const MODE_KW = 0;
const MODE_KWR = 1;

const _CMD_PSR = 0x00;
const _CMD_PWR = 0x01;
const _CMD_POF = 0x02;
const _CMD_PFS = 0x03;
const _CMD_PON = 0x04;
const _CMD_BTST = 0x06;
const _CMD_DSLP = 0x07;
const _CMD_DTM1 = 0x10;
const _CMD_DRF = 0x12;
const _CMD_DTM2 = 0x13;
const _CMD_PDTM1 = 0x14;
const _CMD_PDTM2 = 0x15;
const _CMD_PDRF = 0x16;
const _CMD_LUTC = 0x20;
const _CMD_OSC = 0x30;
const _CMD_TSC = 0x40;
const _CMD_TSE = 0x41;
const _CMD_CDI = 0x50;
const _CMD_LPD = 0x51;
const _CMD_TRES = 0x61;
const _CMD_REV = 0x70;
const _CMD_FLG = 0x71;
const _CMD_VV = 0x81;
const _CMD_VDCS = 0x82;
const _CMD_ROTP = 0xA2;

const MAX_WIDTH = 320;
const MAX_HEIGHT = 300;

const _ZEROS = Buffer.alloc(512);

function _invert(buf) {
    const out = Buffer.allocUnsafe(buf.length);
    for (let i = 0; i < buf.length; i++) out[i] = buf[i] ^ 0xFF;
    return out;
}

function _code(value, base, step, maxCode) {
    const c = Math.floor((value - base) / step + 0.5);
    return Math.max(0, Math.min(maxCode, c));
}

/**
 * IL91874 black/white e-paper controller — minimal interface.
 *
 * Drives a 320 x 300 (up to 320 source x 300 gate) black/white
 * electrophoretic panel (Waveshare 2.7inch e-Paper V1 believed, unverified;
 * the IL0373 / IL0398 command family with partial-window commands). The
 * datasheet is the Good Display IL91874 specification v0.3. The driver keeps
 * the picture in a framebuffer and sends it on show(). Every update is the
 * datasheet sequence DTM1 + DTM2 -> PON -> DRF -> POF, waiting on BUSY_N after
 * each power/refresh step; show() resolves only when the whole refresh is done
 * (no stated duration; not yet measured).
 *
 * The connection is a DisplayConnection (see specs/transport_display.md) that
 * owns CS#, D/C#, RES# and BUSY_N. BUSY_N is active low. The chip allows CS#
 * high between a command and its parameters, so no hold_cs extension is needed.
 *
 * The constructor starts the initialisation sequence; every method waits for
 * it, and `ready()` resolves (or rejects, e.g. on a BUSY_N timeout) when it is
 * done.
 *
 * Pixel polarity: black/white mode (PSR.BWR = 1, CDI.DDX = 01): bit 1 = white,
 * bit 0 = black. The controller drives a pixel only when its NEW and OLD bits
 * differ, so the driver sends OLD = NOT NEW: every pixel is driven to its final
 * state and a refresh does not depend on the previous picture. PSR and CDI are
 * written explicitly at initialisation instead of relying on the OTP defaults.
 *
 * @param {object} connection - A DisplayConnection (SIMPLEX wiring is enough).
 * @param {object} [options]
 * @param {number} [options.width=320] - Pixels per row, even, 2..320.
 * @param {number} [options.height=300] - Rows, 1..300.
 * @param {number|null} [options.busyTimeoutMs=30000] - Limit for every BUSY_N wait in
 *   milliseconds, or null for no limit. The default of 30 s is a driver choice, not a datasheet value.
 * @throws {RangeError} If width or height is out of range.
 */
class IL91874Minimal {
    constructor(connection, { width = MAX_WIDTH, height = MAX_HEIGHT, busyTimeoutMs = 30000 } = {}) {
        if (!Number.isInteger(width) || width < 2 || width > MAX_WIDTH || width % 2 !== 0) {
            throw new RangeError(`width must be even in 2..${MAX_WIDTH}`);
        }
        if (!Number.isInteger(height) || height < 1 || height > MAX_HEIGHT) {
            throw new RangeError(`height must be in 1..${MAX_HEIGHT}`);
        }
        this._conn = connection;
        this._width = width;
        this._height = height;
        this._timeout = busyTimeoutMs;
        this._rowBytes = Math.ceil(width / 8);
        this._size = this._rowBytes * height;
        this._bw = Buffer.alloc(this._size, 0xFF);
        this._red = null;
        this._mode = MODE_KW;
        this._psr = 0x1F;
        this._cdi = 0x97;
        this._tse = null;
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
     * @param {number} [color=WHITE] - WHITE or BLACK; RED in MODE_KWR (BLACK in MODE_KW).
     */
    clear(color = WHITE) {
        this._bw.fill(color === WHITE ? 0xFF : 0x00);
        if (color === RED && this._mode === MODE_KWR) {
            this._red = Buffer.alloc(this._size, 0xFF);
        } else if (this._red !== null) {
            this._red.fill(0);
        }
    }

    /**
     * Set one pixel in the framebuffer. Out-of-range coordinates are ignored.
     * In MODE_KWR the red plane is allocated on the first RED pixel; in MODE_KW
     * RED is drawn as BLACK.
     * @param {number} x - Column, 0 <= x < width.
     * @param {number} y - Row, 0 <= y < height.
     * @param {number} [color=BLACK] - BLACK, WHITE or RED.
     */
    setPixel(x, y, color = BLACK) {
        if (x < 0 || y < 0 || x >= this._width || y >= this._height) return;
        const index = y * this._rowBytes + (x >> 3);
        const mask = 0x80 >> (x & 7);
        if (color === WHITE) this._bw[index] |= mask;
        else this._bw[index] &= ~mask & 0xFF;
        if (color === RED && this._mode === MODE_KWR) {
            if (this._red === null) this._red = Buffer.alloc(this._size);
            this._red[index] |= mask;
        } else if (this._red !== null) {
            this._red[index] &= ~mask & 0xFF;
        }
    }

    /**
     * Write both planes to the controller and run a full display update.
     *
     * DTM1, DTM2, PON, wait BUSY_N, DRF, wait BUSY_N, POF, wait BUSY_N. A
     * sleeping controller is woken (hardware reset + initialisation) first.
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
     * Put the controller into deep sleep (POF if powered, then DSLP with check code 0xA5).
     * Only a hardware reset restores communication; show() and Full.wake() do
     * that. The panel keeps its image.
     * @returns {Promise<void>}
     */
    async sleep() {
        await this._ready;
        if (this._powered) {
            await this._conn.sendCommand(_CMD_POF);
            this._powered = false;
            await this._waitReady();
        }
        await this._conn.sendCommand(_CMD_DSLP, [0xA5]);
        this._asleep = true;
    }

    async _waitReady(timeoutMs = this._timeout) {
        if (!(await this._conn.waitBusy(false, timeoutMs))) {
            throw new Error(`IL91874: BUSY_N did not go high within ${timeoutMs} ms`);
        }
    }

    async _initSequence() {
        this._powered = false;
        if (typeof this._conn.ready === 'function') await this._conn.ready();
        await this._conn.reset();
        await this._waitReady();
        await this._conn.sendCommand(_CMD_PSR, [this._psr]);
        await this._conn.sendCommand(_CMD_TRES, [
            (this._width >> 8) & 1, this._width & 0xFE,
            (this._height >> 8) & 1, this._height & 0xFF,
        ]);
        // KW: VBD = 10, DDX = 01 (0x97); KWR: VBD = 11, DDX = 01 (0xD7); interval 10 hsync
        await this._conn.sendCommand(_CMD_CDI, [this._cdi]);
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

    async _sendPlane(cmd, plane, invert = false) {
        await this._conn.sendCommand(cmd);
        if (plane === null) await this._sendZeros(this._size);
        else await this._conn.sendData(invert ? _invert(plane) : plane);
    }

    async _writePlanes() {
        if (this._mode === MODE_KW) {
            await this._sendPlane(_CMD_DTM1, this._bw, true);   // OLD = NOT NEW
            await this._sendPlane(_CMD_DTM2, this._bw);         // NEW
        } else {
            await this._sendPlane(_CMD_DTM1, this._bw);
            await this._sendPlane(_CMD_DTM2, this._red);
        }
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
        if (this._tse !== null) await this._conn.sendCommand(_CMD_TSE, [this._tse]); // TSE is only active after PON
    }

    async _powerOff() {
        await this._conn.sendCommand(_CMD_POF);
        this._powered = false;
        await this._waitReady();
    }
}

/**
 * IL91874 black/white e-paper controller — full interface.
 *
 * Extends IL91874Minimal with drawing helpers, the partial-window update
 * (PDTM1 / PDTM2 / PDRF), pixel mode / scan direction, power, VCOM and
 * power-off settings, oscillator, user LUTs and the read commands (status, temperature, revision, VCOM, low power, OTP).
 *
 * Register layouts follow the IL91874 datasheet; see specs/display/il91874.md. The read*
 * methods need a half-duplex wire mode (the controller drives the shared
 * DIN/DOUT line); with a SIMPLEX connection they reject.
 */
class IL91874Full extends IL91874Minimal {
    // -- framebuffer ------------------------------------------------------

    /**
     * Colour of one framebuffer pixel.
     * @param {number} x - Column.
     * @param {number} y - Row.
     * @returns {number} BLACK, WHITE or RED (BLACK when out of range).
     */
    getPixel(x, y) {
        if (x < 0 || y < 0 || x >= this._width || y >= this._height) return BLACK;
        const index = y * this._rowBytes + (x >> 3);
        const mask = 0x80 >> (x & 7);
        if (this._mode === MODE_KWR && this._red !== null && (this._red[index] & mask)) return RED;
        return (this._bw[index] & mask) ? WHITE : BLACK;
    }

    /**
     * Bresenham line into the framebuffer.
     * @param {number} x0 - Start column.
     * @param {number} y0 - Start row.
     * @param {number} x1 - End column.
     * @param {number} y1 - End row.
     * @param {number} [color=BLACK] - BLACK, WHITE or RED.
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
     * @param {number} [color=BLACK] - BLACK, WHITE or RED.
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
     * @param {number} [color=BLACK] - BLACK, WHITE or RED.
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
     * Update only a window: write just its bytes, then refresh it (PDRF).
     *
     * PON, PDTM1 / PDTM2 with the window's bytes (x and w widened to whole
     * 8-pixel columns), PDRF with the window, wait BUSY_N, POF. Saves SPI time;
     * the waveform is the OTP waveform (the datasheet defines no partial
     * waveform), so flicker-freeness is unconfirmed.
     * @param {number} x - Left column.
     * @param {number} y - Top row.
     * @param {number} w - Width in pixels.
     * @param {number} h - Height in pixels.
     * @param {boolean} [dataFollowVcom=false] - DFV_EN (B/W mode only): pixels whose NEW
     *   and OLD bits are equal in the window follow the VCOM LUT.
     * @returns {Promise<void>}
     * @throws {RangeError} If the window is empty or outside the panel.
     */
    async showRegion(x, y, w, h, dataFollowVcom = false) {
        if (w <= 0 || h <= 0) throw new RangeError('empty window');
        if (x < 0) { w += x; x = 0; }
        if (y < 0) { h += y; y = 0; }
        if (x >= this._width || y >= this._height || w <= 0 || h <= 0) {
            throw new RangeError('window outside the panel');
        }
        const x0 = x & ~7;
        const x1 = Math.min((x + w - 1) | 7, this._rowBytes * 8 - 1);
        const y0 = y;
        const y1 = Math.min(y + h - 1, this._height - 1);
        const ww = x1 - x0 + 1;
        const len = y1 - y0 + 1;
        const dfv = dataFollowVcom && this._mode === MODE_KW ? 0x80 : 0;
        const win = [(x0 >> 8) & 1, x0 & 0xF8, (y0 >> 8) & 1, y0 & 0xFF,
            (ww >> 8) & 1, ww & 0xF8, (len >> 8) & 1, len & 0xFF];
        await this._ready;
        if (this._asleep) await this._wake();
        await this._powerOn();
        const winBytes = ww / 8;
        const planes = this._mode === MODE_KW
            ? [[_CMD_PDTM1, this._bw, true], [_CMD_PDTM2, this._bw, false]]
            : [[_CMD_PDTM1, this._bw, false], [_CMD_PDTM2, this._red, false]];
        for (const [cmd, plane, invert] of planes) {
            await this._conn.sendCommand(cmd, win);
            for (let row = y0; row <= y1; row++) {
                if (plane === null) {
                    await this._sendZeros(winBytes);
                } else {
                    const start = row * this._rowBytes + (x0 >> 3);
                    const chunk = plane.subarray(start, start + winBytes);
                    await this._conn.sendData(invert ? _invert(chunk) : chunk);
                }
            }
        }
        await this._conn.sendCommand(_CMD_PDRF, [win[0] | dfv, ...win.slice(1)]);
        await this._waitReady();
        await this._powerOff();
    }

    /**
     * Hardware reset and initialisation (exit from deep sleep). Framebuffers are kept.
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
     * Select the pixel mode (PSR.BWR and the matching CDI value).
     * MODE_KW is black/white with NEW/OLD planes and the default; MODE_KWR is
     * black/white/red and needs KWR waveforms in OTP. In MODE_KW RED is drawn as
     * BLACK. The framebuffer is kept.
     * @param {number} mode - MODE_KW (default) or MODE_KWR.
     * @returns {Promise<void>}
     */
    async setMode(mode) {
        if (mode === MODE_KWR) {
            this._mode = MODE_KWR;
            this._psr &= ~0x10 & 0xFF;
            this._cdi = 0xD7;
        } else {
            this._mode = MODE_KW;
            this._psr |= 0x10;
            this._cdi = 0x97;
        }
        await this._writePsr();
        await this._conn.sendCommand(_CMD_CDI, [this._cdi]);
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
     * Source/gate power (PWR, internal DC-DC).
     *
     * Advanced: the values must match the panel vendor's; a wrong set can drive
     * the panel outside its rating. The driver does not write PWR by default.
     * @param {number} vsh - Positive source voltage, 2.4..11.0 V (0.2 V steps).
     * @param {number} vsl - Negative source voltage magnitude, 2.4..11.0 V.
     * @param {number} vshr - Red source voltage, signed, |value| 2.4..11.0 V.
     * @param {number} [vgh=16] - Gate voltage magnitude: 16, 15, 14 or 13 V (VGL = -VGH).
     * @returns {Promise<void>}
     */
    async setPower(vsh, vsl, vshr, vgh = 16.0) {
        await this._ready;
        const lv = Math.max(0, Math.min(3, Math.floor(16.0 - vgh + 0.5)));
        await this._conn.sendCommand(_CMD_PWR, [
            0x03,        // VDS_EN | VDG_EN
            lv,          // VCOM_HV = 0, VGHL_LV[1:0]
            _code(vsh, 2.4, 0.2, 0x2B),
            _code(Math.abs(vsl), 2.4, 0.2, 0x2B),
            _code(Math.abs(vshr), 2.4, 0.2, 0x2B) | (vshr < 0 ? 0x40 : 0),
        ]);
    }

    /**
     * VCOM_DC (VDCS): -0.10 .. -3.00 V in 0.05 V steps.
     * @param {number} volts - VCOM voltage, e.g. the value printed on the panel label.
     * @returns {Promise<void>}
     */
    async setVcomDc(volts) {
        await this._ready;
        await this._conn.sendCommand(_CMD_VDCS, [_code(-0.10 - volts, 0.0, 0.05, 0x3A)]);
    }

    /**
     * Oscillator / frame rate (OSC, 0x30): raw fields. The datasheet maps them
     * to 20..197 Hz (power-on 0x3C = 76.29 Hz); the driver does not convert a frequency.
     * @param {number} selDiv - SEL_DIV, 0..3.
     * @param {number} selF - SEL_F, 0..63.
     * @returns {Promise<void>}
     */
    async setOsc(selDiv, selF) {
        await this._ready;
        await this._conn.sendCommand(_CMD_OSC, [((selDiv & 3) << 6) | (selF & 0x3F)]);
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
     * Power-off sequence (PFS): VSH, VSL and VSHR off delays.
     * @param {number} vshMs - 5, 10, 20 or 40 (the nearest value is used).
     * @param {number} vslMs - 5, 10, 20 or 40.
     * @param {number} vshrMs - 5, 10, 20 or 40.
     * @returns {Promise<void>}
     */
    async setPowerOffDelays(vshMs, vslMs, vshrMs) {
        const code = (ms) => (ms < 8 ? 0 : ms < 15 ? 1 : ms < 30 ? 2 : 3);
        await this._ready;
        await this._conn.sendCommand(_CMD_PFS, [(code(vshMs) << 4) | (code(vslMs) << 2) | code(vshrMs)]);
    }

    /**
     * VCOM and data interval (CDI).
     * @param {number} cdi - Interval, 0..15 (0b0111 = 10 hsync).
     * @param {number} [border=2] - Border data selection VBD, 0..3 (2 in MODE_KW as at
     *   initialisation; the power-on value in MODE_KWR is 3).
     * @param {number} [polarity=1] - Data polarity DDX, 0..3. The framebuffer mapping
     *   assumes 1; changing it is the caller's responsibility.
     * @returns {Promise<void>}
     */
    async setInterval(cdi, border = 2, polarity = 1) {
        await this._ready;
        this._cdi = ((border & 3) << 6) | ((polarity & 3) << 4) | (cdi & 0x0F);
        await this._conn.sendCommand(_CMD_CDI, [this._cdi]);
    }

    /**
     * Temperature sensor source (TSE): internal (default) or external LM75.
     * TSE is only active after PON, so the value is stored and sent by the
     * driver right after PON inside show() / showRegion().
     * @param {boolean} external - true selects the external sensor.
     * @param {number} [offset=0] - Temperature offset, -7..+7 degrees Celsius (sign + magnitude).
     * @returns {Promise<void>}
     */
    async setTemperatureSensor(external, offset = 0) {
        await this._ready;
        const o = Math.max(-7, Math.min(7, offset));
        this._tse = (external ? 0x80 : 0x00) | (o < 0 ? 0x08 : 0x00) | Math.abs(o);
    }

    /**
     * Load one user waveform table and select register LUTs (PSR.REG = 1).
     *
     * LUTC is 44 bytes, the other tables 42 (each checked). Untested: the
     * datasheet gives no example waveform.
     * @param {number} table - 0 = VCOM, 1 = W-W, 2 = B-W (R), 3 = W-B (W), 4 = B-B (B)
     *   (commands 0x20..0x24).
     * @param {Buffer|number[]} data - Table bytes.
     * @returns {Promise<void>}
     * @throws {RangeError} If table is not 0..4 or data has the wrong length.
     */
    async writeLut(table, data) {
        if (!Number.isInteger(table) || table < 0 || table > 4) throw new RangeError('table must be 0..4');
        if (data.length !== (table === 0 ? 44 : 42)) throw new RangeError(`table ${table} needs ${table === 0 ? 44 : 42} bytes`);
        await this._ready;
        await this._conn.sendCommand(_CMD_LUTC + table, data);
        this._psr |= 0x20;
        await this._writePsr();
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
     * Read the internal temperature sensor (TSC). The booster must be on, so the
     * driver powers on around the read when it is off.
     * @returns {Promise<number>} Signed degrees Celsius.
     */
    async readTemperature() {
        await this._ready;
        const wasOn = this._powered;
        if (!wasOn) {
            await this._conn.sendCommand(_CMD_PON);
            this._powered = true;
            await this._waitReady();
        }
        const v = (await this._read(_CMD_TSC, 2))[0];
        if (!wasOn) await this._powerOff();
        return v > 127 ? v - 256 : v;
    }

    /**
     * Read REV (LUT_REV, one byte).
     * @returns {Promise<number>} The LUT revision.
     */
    async readRevision() {
        return (await this._read(_CMD_REV, 1))[0];
    }

    /**
     * Read the measured VCOM (VV).
     * @returns {Promise<number>} Volts, -0.10 V - 0.05 V x VV[5:0].
     */
    async readVcom() {
        return -0.10 - 0.05 * ((await this._read(_CMD_VV, 1))[0] & 0x3F);
    }

    /**
     * Read low-power detection (LPD).
     * @returns {Promise<boolean>} true when the supply is low.
     */
    async readLowPower() {
        return ((await this._read(_CMD_LPD, 1))[0] & 1) === 0;
    }

    /**
     * Read OTP bytes from address 0 (ROTP; the dummy byte is dropped).
     * @param {number} length - Number of bytes.
     * @returns {Promise<Buffer>} The OTP contents.
     */
    async readOtp(length) {
        await this._ready;
        await this._conn.sendCommand(_CMD_ROTP);
        await this._conn.readData(1);
        return this._conn.readData(length);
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
    IL91874Minimal, IL91874Full,
    BLACK, WHITE, RED, MODE_KWR, MODE_KW, MAX_WIDTH, MAX_HEIGHT,
};
