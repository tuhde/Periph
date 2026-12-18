'use strict';

const { asTimeout } = require('../../errors');

/**
 * MLX90640 — 32 × 24 far-infrared thermal array (Melexis).
 *
 * Factory-calibrated 768-pixel thermal camera (−40…+300 °C, 55° or 110° FOV)
 * over I²C (up to 1 MHz). The chip measures two chess-pattern subpages
 * alternately; the driver reads the raw RAM words and computes every pixel
 * temperature from the EEPROM calibration data (datasheet section 11).
 *
 * Register addresses are 16 bits (MSB first) and every register is a 16-bit
 * big-endian word: create the connection with `regBytes = 2`.
 *
 * The calculation is a port of the Melexis reference library
 * mlx90640-library (https://github.com/melexis/mlx90640-library, Apache
 * License 2.0, functions/MLX90640_API.c at commit f6be7ca), checked against
 * the worked example of datasheet section 11.2. Where the two differ the
 * driver follows the datasheet formulas: emissivity before the gradient (TGC)
 * compensation, the compensation pixel chosen by the pixel pattern, and the
 * range-specific recalculation only outside 0 °C…CT3. The 832 EEPROM words
 * are cached and the per-pixel parameters derived from them on the fly.
 *
 * Each subpage transfers 1664 bytes (about 40 ms at 400 kHz, 17 ms at
 * 1 MHz), which limits the usable refresh rate to 16 Hz at 400 kHz and
 * 32 Hz at 1 MHz.
 *
 * @module mlx90640
 */

const RAM_BASE = 0x0400;
const RAM_WORDS = 832;
const EE_BASE = 0x2400;
const EE_WORDS = 832;
const EE_LAST = 0x273F;
const EE_I2C_ADDRESS = 0x240F;
const REG_STATUS = 0x8000;
const REG_CONTROL1 = 0x800D;

const STAT_START = 0x0020;
const STAT_NEW_DATA = 0x0008;
const STAT_SUBPAGE = 0x0007;
const CTRL_CHESS = 0x1000;
const CTRL_RES_MASK = 0x0C00;
const CTRL_RATE_MASK = 0x0380;
const CTRL_SELECT_MASK = 0x0070;
const CTRL_REPEAT = 0x0008;
const CTRL_SUBPAGES = 0x0001;

const PIXELS = 768;
const ROWS = 24;
const COLUMNS = 32;
const CHUNK_WORDS = 32;
const POLL_MS = 5;
const STARTUP_MS = 80;
const EEPROM_WRITE_MS = 5;
const TA_SHIFT = 8;
const SUBPAGE_MODES = ['alternate', 'subpage0', 'subpage1'];

/** Two's complement of the low `bits` bits of `value`. */
const sbits = (value, bits) => {
    const v = value & ((1 << bits) - 1);
    return v >= 1 << (bits - 1) ? v - (1 << bits) : v;
};
const s16 = (v) => sbits(v, 16);
const root4 = (x) => (x >= 0 ? Math.sqrt(Math.sqrt(x)) : NaN);

/** Error raised on a timeout waiting for a new subpage. */
class MLX90640Error extends Error {}

/**
 * MLX90640 minimal interface — a complete 24 × 32 thermal image with one call.
 *
 * Defaults baked into Minimal: chess pattern, 2 Hz per subpage, 18-bit ADC
 * (the EEPROM defaults; control register 1 is not rewritten), emissivity 1.0,
 * reflected temperature Ta − 8 °C, calibration read once in `init()`.
 */
class MLX90640Minimal {
    /**
     * @param {import('../../connection/register_connection').RegisterConnection} connection - I²C register connection (regBytes 2), default address 0x33.
     */
    constructor(connection) {
        this._conn = connection;
        this._emissivity = 1.0;
        this._tr = null;
        this._ta = null;
        this._frame = null;
        this._correct = false;
    }

    /**
     * Wait the start-up time (80 ms plus one refresh period), read the whole
     * EEPROM (832 words) and restore the calibration parameters.
     * @returns {Promise<void>}
     */
    async init() {
        await this._delay(STARTUP_MS + (await this._periodMs()));
        this._ee = await this._readWords(EE_BASE, EE_WORDS);
        this._extract();
    }

    async _delay(ms) {
        await new Promise((resolve) => setTimeout(resolve, ms));
    }

    async _readWords(address, count) {
        const words = [];
        while (count > 0) {
            const n = Math.min(count, CHUNK_WORDS);
            const data = await this._conn.readReg(address, 2 * n);
            for (let i = 0; i < n; i++) words.push((data[2 * i] << 8) | data[2 * i + 1]);
            address += n;
            count -= n;
        }
        return words;
    }

    async _readWord(address) {
        return (await this._readWords(address, 1))[0];
    }

    async _writeWord(address, value) {
        await this._conn.writeReg(address, Buffer.from([(value >> 8) & 0xFF, value & 0xFF]));
    }

    async _periodMs() {
        return 2000 / (1 << (((await this._readWord(REG_CONTROL1)) & CTRL_RATE_MASK) >> 7));
    }

    /** Restore the common calibration parameters (datasheet 11.1). */
    _extract() {
        const ee = this._ee;
        this._kVdd = sbits(ee[0x33] >> 8, 8) * 32;
        this._vdd25 = ((ee[0x33] & 0xFF) - 256) * 32 - 8192;
        this._kvPtat = sbits(ee[0x32] >> 10, 6) / 4096;
        this._ktPtat = sbits(ee[0x32], 10) / 8;
        this._vPtat25 = s16(ee[0x31]);
        this._alphaPtat = (ee[0x10] >> 12) / 4 + 8;
        this._gainEe = s16(ee[0x30]);
        this._tgc = sbits(ee[0x3C], 8) / 32;
        this._resEe = (ee[0x38] >> 12) & 0x3;
        this._ksTa = sbits(ee[0x3C] >> 8, 8) / 8192;
        const step = ((ee[0x3F] >> 12) & 0x3) * 10;
        const ct3 = ((ee[0x3F] >> 4) & 0xF) * step;
        const ct4 = ct3 + ((ee[0x3F] >> 8) & 0xF) * step;
        this._ct = [-40, 0, ct3, ct4];
        const scale = 2 ** ((ee[0x3F] & 0xF) + 8);
        this._ksTo = [sbits(ee[0x3D], 8) / scale, sbits(ee[0x3D] >> 8, 8) / scale,
            sbits(ee[0x3E], 8) / scale, sbits(ee[0x3E] >> 8, 8) / scale];
        const k = this._ksTo;
        this._alphaCorr = [1 / (1 + k[0] * 40), 1, 1 + k[1] * ct3, (1 + k[1] * ct3) * (1 + k[2] * (ct4 - ct3))];
        const a0 = sbits(ee[0x39], 10) / 2 ** ((ee[0x20] >> 12) + 27);
        this._alphaCp = [a0, a0 * (1 + sbits(ee[0x39] >> 10, 6) / 128)];
        const off0 = sbits(ee[0x3A], 10);
        this._offsetCp = [off0, off0 + sbits(ee[0x3A] >> 10, 6)];
        const kta1 = ((ee[0x38] >> 4) & 0xF) + 8;
        const kvs = (ee[0x38] >> 8) & 0xF;
        this._ktaCp = sbits(ee[0x3B], 8) / 2 ** kta1;
        this._kvCp = sbits(ee[0x3B] >> 8, 8) / 2 ** kvs;
        this._calChess = !(ee[0x0A] & 0x0800);
        this._ilChess = [sbits(ee[0x35], 6) / 16, sbits(ee[0x35] >> 6, 5) / 2, sbits(ee[0x35] >> 11, 5) / 8];
        const nib = (base, i) => sbits(ee[base + (i >> 2)] >> (4 * (i % 4)), 4);
        this._occRow = Array.from({ length: ROWS }, (_, i) => nib(0x12, i));
        this._occCol = Array.from({ length: COLUMNS }, (_, j) => nib(0x18, j));
        this._accRow = Array.from({ length: ROWS }, (_, i) => nib(0x22, i));
        this._accCol = Array.from({ length: COLUMNS }, (_, j) => nib(0x28, j));
        this._occScales = [(ee[0x10] >> 8) & 0xF, (ee[0x10] >> 4) & 0xF, ee[0x10] & 0xF];
        this._accScales = [(ee[0x20] >> 8) & 0xF, (ee[0x20] >> 4) & 0xF, ee[0x20] & 0xF];
        this._offsetRef = s16(ee[0x11]);
        this._alphaRef = ee[0x21];
        this._alphaDiv = 2 ** ((ee[0x20] >> 12) + 30);
        this._ktaRc = [sbits(ee[0x36] >> 8, 8), sbits(ee[0x37] >> 8, 8), sbits(ee[0x36], 8), sbits(ee[0x37], 8)];
        this._ktaScale1 = 2 ** kta1;
        this._ktaScale2 = ee[0x38] & 0xF;
        this._kvT = [sbits(ee[0x34] >> 12, 4), sbits(ee[0x34] >> 4, 4), sbits(ee[0x34] >> 8, 4), sbits(ee[0x34], 4)];
        this._kvScale = 2 ** kvs;
    }

    /** Offset, alpha, Kta and Kv of pixel index `p` (datasheet 11.1.3–11.1.6). */
    _pixelParams(p) {
        const w = this._ee[0x40 + p];
        const i = Math.floor(p / COLUMNS);
        const j = p % COLUMNS;
        let [rs, cs, rem] = this._occScales;
        const offset = this._offsetRef + this._occRow[i] * 2 ** rs + this._occCol[j] * 2 ** cs + sbits(w >> 10, 6) * 2 ** rem;
        [rs, cs, rem] = this._accScales;
        const alpha = (this._alphaRef + this._accRow[i] * 2 ** rs + this._accCol[j] * 2 ** cs
            + sbits(w >> 4, 6) * 2 ** rem) / this._alphaDiv;
        const split = 2 * (i % 2) + (j % 2);
        const kta = (this._ktaRc[split] + sbits(w >> 1, 3) * 2 ** this._ktaScale2) / this._ktaScale1;
        const kv = this._kvT[split] / this._kvScale;
        return [offset, alpha, kta, kv];
    }

    async _waitNewData() {
        const timeout = 3 * (await this._periodMs()) + 100;
        for (let waited = 0; ; waited += POLL_MS) {
            const status = await this._readWord(REG_STATUS);
            if (status & STAT_NEW_DATA) return status;
            if (waited >= timeout) throw asTimeout(new MLX90640Error('MLX90640 new-data timeout'));
            await this._delay(POLL_MS);
        }
    }

    async _clearNewData() {
        const status = await this._readWord(REG_STATUS);
        await this._writeWord(REG_STATUS, status & ~(STAT_NEW_DATA | STAT_START) & 0xFFFF);
    }

    async _readRam() {
        return (await this._readWords(RAM_BASE, RAM_WORDS)).map(s16);
    }

    /** Wait for a subpage, read RAM and control register 1, clear new_data. */
    async _acquire() {
        const status = await this._waitNewData();
        const ram = await this._readRam();
        await this._clearNewData();
        const control = await this._readWord(REG_CONTROL1);
        return [status & STAT_SUBPAGE, ram, control];
    }

    _vddTa(ram, control) {
        const resCorr = 2 ** this._resEe / 2 ** ((control & CTRL_RES_MASK) >> 10);
        const vdd = (resCorr * ram[810] - this._vdd25) / this._kVdd + 3.3;
        const ptat = ram[800];
        const ptatArt = (ptat / (ptat * this._alphaPtat + ram[768])) * 262144;
        const ta = (ptatArt / (1 + this._kvPtat * (vdd - 3.3)) - this._vPtat25) / this._ktPtat + 25;
        return [vdd, ta];
    }

    /** Compute To of the pixels measured in `subpage` into `out` (datasheet 11.2.2); returns Ta. */
    _compute(subpage, ram, control, out) {
        const [vdd, ta] = this._vddTa(ram, control);
        this._ta = ta;
        const dta = ta - 25;
        const dvdd = vdd - 3.3;
        const gain = this._gainEe / ram[778];
        const chess = (control & CTRL_CHESS) !== 0;
        const sameMode = chess === this._calChess;
        const cpScale = (1 + this._ktaCp * dta) * (1 + this._kvCp * dvdd);
        const cp = [ram[776] * gain - this._offsetCp[0] * cpScale,
            ram[808] * gain - (this._offsetCp[1] + (sameMode ? 0 : this._ilChess[0])) * cpScale];
        const tr = this._tr === null ? ta - TA_SHIFT : this._tr;
        const ta4 = (ta + 273.15) ** 4;
        const tr4 = (tr + 273.15) ** 4;
        const eps = this._emissivity;
        const taTr = tr4 - (tr4 - ta4) / eps;
        const ksTa = 1 + this._ksTa * dta;
        const ks2 = this._ksTo[1];
        for (let p = 0; p < PIXELS; p++) {
            const il = Math.floor(p / COLUMNS) % 2;
            const pattern = chess ? il ^ (p % 2) : il;
            if (pattern !== subpage) continue;
            if (this._ee[0x40 + p] === 0) {
                out[p] = NaN;
                continue;
            }
            const [offset, alpha, kta, kv] = this._pixelParams(p);
            let ir = ram[p] * gain - offset * (1 + kta * dta) * (1 + kv * dvdd);
            if (!sameMode) {
                const conv = (Math.floor((p + 2) / 4) - Math.floor((p + 3) / 4) + Math.floor((p + 1) / 4)
                    - Math.floor(p / 4)) * (1 - 2 * il);
                ir += this._ilChess[2] * (2 * il - 1) - this._ilChess[1] * conv;
            }
            ir = ir / eps - this._tgc * cp[pattern];
            const a = (alpha - this._tgc * this._alphaCp[pattern]) * ksTa;
            const sx = ks2 * root4(a * a * a * ir + a * a * a * a * taTr);
            let to = root4(ir / (a * (1 - ks2 * 273.15) + sx) + taTr) - 273.15;
            if (to < 0 || to >= this._ct[2]) {
                const r = to < 0 ? 0 : (to < this._ct[3] ? 2 : 3);
                to = root4(ir / (a * this._alphaCorr[r] * (1 + this._ksTo[r] * (to - this._ct[r]))) + taTr) - 273.15;
            }
            out[p] = to;
        }
        return ta;
    }

    _isBad(p) {
        const w = this._ee[0x40 + p];
        return w === 0 || (w & 1) === 1;
    }

    _correctFrame(frame) {
        const fixed = frame.slice();
        for (let p = 0; p < PIXELS; p++) {
            if (!this._isBad(p)) continue;
            const i = Math.floor(p / COLUMNS);
            const j = p % COLUMNS;
            let sum = 0;
            let n = 0;
            for (const [di, dj] of [[-1, 0], [1, 0], [0, -1], [0, 1]]) {
                const r = i + di;
                const c = j + dj;
                if (r < 0 || r >= ROWS || c < 0 || c >= COLUMNS) continue;
                const q = r * COLUMNS + c;
                if (this._isBad(q) || Number.isNaN(frame[q])) continue;
                sum += frame[q];
                n++;
            }
            fixed[p] = n ? sum / n : NaN;
        }
        return fixed;
    }

    /**
     * Read a complete thermal image: waits for two subpages (clearing
     * `new_data` after each) and computes every pixel.
     * @returns {Promise<number[]>} 768 temperatures in °C, row-major (24 rows × 32 columns); failed pixels (EEPROM word 0x0000) are NaN.
     * @throws {MLX90640Error} If no subpage arrives within three refresh periods.
     */
    async readFrame() {
        let frame = new Array(PIXELS).fill(NaN);
        for (let k = 0; k < 2; k++) {
            const [subpage, ram, control] = await this._acquire();
            this._compute(subpage, ram, control, frame);
        }
        if (this._correct) frame = this._correctFrame(frame);
        this._frame = frame;
        return frame;
    }

    /**
     * Read the ambient (sensor) temperature from a new subpage.
     * @returns {Promise<number>} Ta in °C.
     * @throws {MLX90640Error} If no subpage arrives within three refresh periods.
     */
    async readAmbient() {
        const [, ram, control] = await this._acquire();
        this._ta = this._vddTa(ram, control)[1];
        return this._ta;
    }
}

/**
 * MLX90640 full interface — subpages, single pixels, raw RAM, refresh rate,
 * resolution, reading pattern, subpage mode, emissivity, reflected
 * temperature, step mode, bad pixels, the I²C address and raw registers.
 */
class MLX90640Full extends MLX90640Minimal {
    /**
     * Read and compute one subpage.
     * @returns {Promise<{subpage: number, values: number[]}>} The subpage number (0 or 1) and 768 temperatures in °C of which only that subpage's pixels are valid (others NaN).
     */
    async readSubpage() {
        const values = new Array(PIXELS).fill(NaN);
        const [subpage, ram, control] = await this._acquire();
        this._compute(subpage, ram, control, values);
        return { subpage, values };
    }

    /**
     * Return one pixel of the latest frame (reads a frame if none was read yet).
     * @param {number} row - Row 0–23.
     * @param {number} column - Column 0–31.
     * @returns {Promise<number>} Pixel temperature in °C (NaN for a failed pixel).
     * @throws {RangeError} If row or column is out of range.
     */
    async readPixel(row, column) {
        if (!(row >= 0 && row < ROWS && column >= 0 && column < COLUMNS)) throw new RangeError('row must be 0-23 and column 0-31');
        if (this._frame === null) await this.readFrame();
        return this._frame[row * COLUMNS + column];
    }

    /**
     * Read the RAM block 0x0400–0x073F without waiting for new data.
     * @returns {Promise<number[]>} 832 signed 16-bit words.
     */
    async readRaw() {
        return this._readRam();
    }

    /**
     * Report whether a new subpage is available (`new_data`).
     * @returns {Promise<boolean>}
     */
    async dataReady() {
        return ((await this._readWord(REG_STATUS)) & STAT_NEW_DATA) !== 0;
    }

    /**
     * Clear `new_data` in the status register.
     * @returns {Promise<void>}
     */
    async clearDataReady() {
        await this._clearNewData();
    }

    async _updateControl(mask, value) {
        const control = await this._readWord(REG_CONTROL1);
        await this._writeWord(REG_CONTROL1, (control & ~mask & 0xFFFF) | value);
    }

    /**
     * Set the subpage refresh rate (control register 1 bits 9:7).
     * @param {number} hertz - 0.5, 1, 2, 4, 8, 16, 32 or 64.
     * @returns {Promise<void>}
     * @throws {RangeError} If `hertz` is not a supported rate.
     */
    async setRefreshRate(hertz) {
        for (let c = 0; c < 8; c++) {
            if (Math.abs(0.5 * (1 << c) - hertz) < 1e-6) {
                await this._updateControl(CTRL_RATE_MASK, c << 7);
                return;
            }
        }
        throw new RangeError('refresh rate must be 0.5, 1, 2, 4, 8, 16, 32 or 64 Hz');
    }

    /**
     * Read the subpage refresh rate.
     * @returns {Promise<number>} Refresh rate in Hz (0.5–64).
     */
    async getRefreshRate() {
        return 0.5 * (1 << (((await this._readWord(REG_CONTROL1)) & CTRL_RATE_MASK) >> 7));
    }

    /**
     * Set the ADC resolution; the driver corrects for it in the calculation.
     * @param {number} bits - 16, 17, 18 or 19.
     * @returns {Promise<void>}
     * @throws {RangeError} If `bits` is outside 16–19.
     */
    async setResolution(bits) {
        if (![16, 17, 18, 19].includes(bits)) throw new RangeError('resolution must be 16-19 bits');
        await this._updateControl(CTRL_RES_MASK, (bits - 16) << 10);
    }

    /**
     * Read the ADC resolution.
     * @returns {Promise<number>} Resolution in bits (16–19).
     */
    async getResolution() {
        return 16 + (((await this._readWord(REG_CONTROL1)) & CTRL_RES_MASK) >> 10);
    }

    /**
     * Select the reading pattern.
     * @param {boolean} chess - true for the chess pattern (factory calibration), false for the interleaved mode (offset correction applied, lower accuracy).
     * @returns {Promise<void>}
     */
    async setChessMode(chess) {
        await this._updateControl(CTRL_CHESS, chess ? CTRL_CHESS : 0);
    }

    /**
     * Select which subpages are measured.
     * @param {'alternate'|'subpage0'|'subpage1'} mode - Toggle 0/1 (default) or repeat one subpage.
     * @returns {Promise<void>}
     * @throws {RangeError} If `mode` is unknown.
     */
    async setSubpageMode(mode) {
        if (!SUBPAGE_MODES.includes(mode)) throw new RangeError("mode must be 'alternate', 'subpage0' or 'subpage1'");
        let value = CTRL_SUBPAGES;
        if (mode !== 'alternate') value |= CTRL_REPEAT | ((mode === 'subpage1' ? 1 : 0) << 4);
        await this._updateControl(CTRL_SUBPAGES | CTRL_REPEAT | CTRL_SELECT_MASK, value);
    }

    /**
     * Set the emissivity used in the temperature calculation (driver-side).
     * @param {number} epsilon - Emissivity, 0.1–1.0.
     * @throws {RangeError} If `epsilon` is outside 0.1–1.0.
     */
    setEmissivity(epsilon) {
        if (!(epsilon >= 0.1 && epsilon <= 1.0)) throw new RangeError('emissivity must be 0.1-1.0');
        this._emissivity = epsilon;
    }

    /**
     * Return the emissivity used in the temperature calculation.
     * @returns {number} Emissivity, 0.1–1.0.
     */
    getEmissivity() {
        return this._emissivity;
    }

    /**
     * Set the reflected temperature Tr.
     * @param {number|null} celsius - Tr in °C, or null for Ta − 8 °C (the default).
     */
    setReflectedTemperature(celsius) {
        this._tr = celsius === null || celsius === undefined ? null : Number(celsius);
    }

    /**
     * Start a measurement in step mode (sets `start_of_measurement`).
     * @returns {Promise<void>}
     */
    async stepMeasurement() {
        const status = await this._readWord(REG_STATUS);
        await this._writeWord(REG_STATUS, (status | STAT_START) & ~STAT_NEW_DATA & 0xFFFF);
    }

    /**
     * List the failed (EEPROM word 0x0000) and outlier pixels.
     * @returns {number[]} Frame indices (row * 32 + column, 0–767).
     */
    badPixels() {
        const bad = [];
        for (let p = 0; p < PIXELS; p++) if (this._isBad(p)) bad.push(p);
        return bad;
    }

    /**
     * Replace failed and outlier pixels in `readFrame()` by the mean of their
     * valid horizontal and vertical neighbours.
     * @param {boolean} on - true to enable (default off).
     */
    correctBadPixels(on) {
        this._correct = Boolean(on);
    }

    /**
     * Program a new I²C address into EEPROM 0x240F (effective after a power
     * cycle): erase (0x0000), wait 5 ms, write, wait 5 ms. The EEPROM allows
     * about 10 write cycles.
     * @param {number} address - New 7-bit address, 0x01–0x7F.
     * @param {boolean} [allowEepromWrite=false] - Must be true; guards against accidental EEPROM writes.
     * @returns {Promise<void>}
     * @throws {RangeError} If `address` is outside 0x01–0x7F.
     * @throws {Error} If `allowEepromWrite` is not true.
     */
    async setI2cAddress(address, allowEepromWrite = false) {
        if (!(Number.isInteger(address) && address >= 0x01 && address <= 0x7F)) throw new RangeError('address must be 0x01-0x7F');
        if (allowEepromWrite !== true) throw new Error('setI2cAddress writes the EEPROM; pass allowEepromWrite = true');
        const old = await this._readWord(EE_I2C_ADDRESS);
        await this._writeWord(EE_I2C_ADDRESS, 0x0000);
        await this._delay(EEPROM_WRITE_MS);
        await this._writeWord(EE_I2C_ADDRESS, (old & 0xFF00) | address);
        await this._delay(EEPROM_WRITE_MS);
    }

    /**
     * Read a raw 16-bit word (diagnostics).
     * @param {number} address - 16-bit register address.
     * @returns {Promise<number>} Register value (unsigned 16 bit).
     */
    async readRegister(address) {
        return this._readWord(address);
    }

    /**
     * Write a raw 16-bit word (diagnostics); the EEPROM region 0x2400–0x273F is refused.
     * @param {number} address - 16-bit register address.
     * @param {number} value - 16-bit value.
     * @returns {Promise<void>}
     * @throws {RangeError} If `address` is in the EEPROM region or `value` is not 16 bit.
     */
    async writeRegister(address, value) {
        if (address >= EE_BASE && address <= EE_LAST) throw new RangeError('writeRegister refuses the EEPROM region 0x2400-0x273F');
        if (!(Number.isInteger(value) && value >= 0 && value <= 0xFFFF)) throw new RangeError('value must be 0-0xFFFF');
        await this._writeWord(address, value);
    }
}

MLX90640Minimal.I2C_ADDRESS = 0x33;

module.exports = { MLX90640Minimal, MLX90640Full, MLX90640Error };
