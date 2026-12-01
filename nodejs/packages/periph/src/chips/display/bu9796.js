'use strict';

/**
 * BU9796 (BU97960MUV) — low duty LCD segment driver (ROHM).
 *
 * 1/8 duty (SEG0–SEG14 × COM0–COM7, up to 120 segments, 1/4 bias) or 1/4
 * duty (up to 76 segments, 1/3 bias) with a 15-byte display RAM, a 32-step
 * electrical volume register (EVR) for the contrast and a selectable frame
 * frequency. Fixed I²C address 0x3E.
 *
 * Every command byte carries a C bit (bit 7): 1 = another command follows,
 * 0 = display data follows. The driver keeps a 15-byte shadow of the
 * display RAM (one byte per DDRAM address, bit n = COMn in 1/8 duty).
 * @module
 */

const SEGMENTS = 15;
const COMMONS = 8;

// Command bytes with C = 1 (another command follows).
const ICSET = 0xF0;             // | P2 frame inversion 0x04, P1 reset 0x02, P0 display on 0x01
const ICSET_RESET = 0xF2;
const ICSET_FRAME_INV = 0x04;
const ICSET_DISPLAY_ON = 0x01;
const DISCTL = 0xE2;            // | (P3 P2) << 2
const EVRSET = 0xC0;            // | EVR 0–31
const MODESET = 0xFC;           // | FRSEL << 1 | duty 1/4
const APCTL = 0xF8;             // | APON << 1 | APOFF
const ADSET_READ = 0x80;        // | 0x0F (REG1) or 0x10 (REG2)

// Frame frequency (Hz) -> [DISCTL P3 P2, FRSEL].
const FRAME_RATES = new Map([[80, [0, 0]], [71, [1, 0]], [64, [2, 0]], [50, [3, 0]],
    [233, [0, 1]], [197, [1, 1]], [160, [2, 1]], [122, [3, 1]]]);
const ALL_PIXELS = new Map([['normal', 0], ['on', 2], ['off', 1]]);

const sleep = (ms) => new Promise((resolve) => setTimeout(resolve, ms));

async function _wait(ms) {
    const scaled = ms * BU9796Minimal.waitFactor;
    if (scaled > 0) await sleep(scaled);
}

// Two nominal frames: covers one frame at the slowest oscillator spread.
function _frameWaitMs(hz) {
    return Math.ceil(2000 / hz);
}

function _checkSegCom(seg, com) {
    if (!Number.isInteger(seg) || seg < 0 || seg >= SEGMENTS) throw new RangeError('seg must be 0-14');
    if (!Number.isInteger(com) || com < 0 || com >= COMMONS) throw new RangeError('com must be 0-7');
}

/**
 * BU9796 segment LCD driver — minimal interface.
 *
 * Call {@link BU9796Minimal#init} once: it runs the datasheet start
 * sequence (software reset, 80 Hz, EVR 0, 1/8 duty and 1/4 bias, all 15 RAM
 * bytes cleared, display on with frame inversion).
 *
 * @param {import('../../connection/connection').Connection} connection - I²C connection pointing at the device (0x3E).
 */
class BU9796Minimal {
    constructor(connection) {
        this._conn = connection;
        this._shadow = Buffer.alloc(SEGMENTS);
        this._display = true;
        this._frameInversion = true;
        this._evr = 0;
        this._duty8 = true;
        this._hz = 80;
    }

    _icset() {
        return ICSET | (this._frameInversion ? ICSET_FRAME_INV : 0) | (this._display ? ICSET_DISPLAY_ON : 0);
    }

    async _writeData(address, data) {
        await this._conn.write(Buffer.concat([Buffer.from([address]), Buffer.from(data)]));
    }

    /**
     * Run the start sequence: software reset, DISCTL 80 Hz, EVR 0, MODESET
     * 1/8 duty, ADSET 0 + 15 zero bytes in one transaction, then display on
     * and a two-frame wait (scaled by `BU9796Minimal.waitFactor`).
     * @returns {Promise<void>}
     */
    async init() {
        this._shadow = Buffer.alloc(SEGMENTS);
        this._display = true;
        this._frameInversion = true;
        this._evr = 0;
        this._duty8 = true;
        this._hz = 80;
        await this._conn.write(Buffer.concat([Buffer.from([ICSET_RESET, DISCTL, EVRSET, MODESET, 0x00]),
            Buffer.alloc(SEGMENTS)]));
        await this._conn.write(Buffer.from([this._icset()]));
        await _wait(_frameWaitMs(this._hz));
    }

    /**
     * Zero all 15 RAM bytes (all segments off) and the shadow RAM.
     * @returns {Promise<void>}
     */
    async clear() {
        this._shadow = Buffer.alloc(SEGMENTS);
        await this._writeData(0, this._shadow);
    }

    /**
     * Write display data starting at a DDRAM address (ADSET + data). In 1/8
     * duty each byte is one segment column (bit n = COMn). The bytes are
     * also copied into the shadow RAM.
     * @param {number} address - DDRAM address, 0–14.
     * @param {Buffer|number[]} data - Bytes to write.
     * @returns {Promise<void>}
     * @throws {RangeError} If address is outside 0–14 or address + data.length > 15.
     */
    async writeRaw(address, data) {
        const buf = Buffer.from(data);
        if (!Number.isInteger(address) || address < 0 || address >= SEGMENTS || address + buf.length > SEGMENTS) {
            throw new RangeError('address + data.length must be within 0-15');
        }
        buf.copy(this._shadow, address);
        await this._writeData(address, buf);
    }

    /**
     * Set or clear one segment in the shadow RAM and write its column.
     * @param {number} seg - Segment column, 0–14.
     * @param {number} com - Common line, 0–7.
     * @param {boolean} [on=true] - True lights the segment, false clears it.
     * @returns {Promise<void>}
     * @throws {RangeError} If seg or com is out of range.
     */
    async setSegment(seg, com, on = true) {
        _checkSegCom(seg, com);
        if (on) this._shadow[seg] |= 1 << com;
        else this._shadow[seg] &= ~(1 << com) & 0xFF;
        await this._writeData(seg, [this._shadow[seg]]);
    }

    /**
     * Write the whole 15-byte shadow RAM in one transaction.
     * @returns {Promise<void>}
     */
    async update() {
        await this._writeData(0, this._shadow);
    }
}

BU9796Minimal.I2C_ADDRESS = 0x3E;
BU9796Minimal.SEGMENTS = SEGMENTS;
BU9796Minimal.COMMONS = COMMONS;
/** Multiplier for every wait (tests set it to 0 to skip the sleeps). */
BU9796Minimal.waitFactor = 1;

/**
 * BU9796 full interface — extends Minimal with display on/off, contrast
 * (EVR), duty/bias, frame frequency, inversion mode, all-pixel control,
 * software reset, register read-back and shadow-RAM pixel read.
 */
class BU9796Full extends BU9796Minimal {
    async _command(...cmds) {
        await this._conn.write(Buffer.from(cmds));
    }

    _modeset() {
        return MODESET | (FRAME_RATES.get(this._hz)[1] << 1) | (this._duty8 ? 0 : 1);
    }

    /**
     * Switch the display on (ICSET P0, keeps the waveform bit) and wait two
     * frames so a following displayOff is never sent within one frame.
     * @returns {Promise<void>}
     */
    async displayOn() {
        this._display = true;
        await this._command(this._icset());
        await _wait(_frameWaitMs(this._hz));
    }

    /**
     * Switch the display off (ICSET P0 = 0, keeps the waveform bit).
     * @returns {Promise<void>}
     */
    async displayOff() {
        this._display = false;
        await this._command(this._icset());
    }

    /**
     * Set the electrical volume register (EVRSET).
     * @param {number} evr - 0–31; 0 drives V0 = VLCD, 31 about 0.49 × VLCD.
     * @returns {Promise<void>}
     * @throws {RangeError} If evr is outside 0–31.
     */
    async setContrast(evr) {
        if (!Number.isInteger(evr) || evr < 0 || evr > 31) throw new RangeError('evr must be 0-31');
        this._evr = evr;
        await this._command(EVRSET | evr);
    }

    /**
     * Select the duty and bias (MODESET P0).
     * @param {boolean} duty8 - True = 1/8 duty and 1/4 bias, false = 1/4 duty and 1/3 bias.
     * @returns {Promise<void>}
     */
    async setDuty(duty8) {
        this._duty8 = Boolean(duty8);
        await this._command(this._modeset());
    }

    /**
     * Set the frame frequency (DISCTL P3 P2 + MODESET FRSEL).
     * @param {number} hz - 80, 71, 64 or 50 (normal mode) or 233, 197, 160 or 122 (200 Hz mode).
     * @returns {Promise<void>}
     * @throws {RangeError} On any other value.
     */
    async setFrameRate(hz) {
        if (!FRAME_RATES.has(hz)) throw new RangeError('hz must be one of 80, 71, 64, 50, 233, 197, 160, 122');
        this._hz = hz;
        await this._command(DISCTL | (FRAME_RATES.get(hz)[0] << 2), this._modeset());
    }

    /**
     * Select the LCD drive waveform (ICSET P2, keeps the display bit).
     * @param {boolean} line - True = line inversion, false = frame inversion (reset).
     * @returns {Promise<void>}
     */
    async setInversion(line) {
        this._frameInversion = !line;
        await this._command(this._icset());
    }

    /**
     * Force all pixels on or off, or return to RAM display (APCTL).
     * @param {'normal'|'on'|'off'} mode - All-pixel mode.
     * @returns {Promise<void>}
     * @throws {RangeError} On any other mode.
     */
    async allPixels(mode) {
        if (!ALL_PIXELS.has(mode)) throw new RangeError("mode must be 'normal', 'on' or 'off'");
        await this._command(APCTL | ALL_PIXELS.get(mode));
    }

    /**
     * Software reset (ICSET P1, 0xF2): display off, address 0, EVR 0, 80 Hz,
     * frame inversion, 1/8 duty. The DDRAM and the shadow RAM keep their
     * contents; call update() and displayOn() afterwards.
     * @returns {Promise<void>}
     */
    async softwareReset() {
        await this._command(ICSET_RESET);
        this._display = false;
        this._frameInversion = true;
        this._evr = 0;
        this._duty8 = true;
        this._hz = 80;
    }

    /**
     * Read REG1 or REG2 in read mode (ADSET 0x8F / 0x90, then a separate read).
     * @param {number} which - 1 (FRSEL, duty, reset condition, EVR) or 2 (frame frequency, waveform, display, APON, APOFF).
     * @returns {Promise<number>} The register byte.
     * @throws {RangeError} If which is not 1 or 2.
     * @throws {Error} If the connection cannot read.
     */
    async readRegister(which) {
        if (which !== 1 && which !== 2) throw new RangeError('which must be 1 or 2');
        if (typeof this._conn.read !== 'function') throw new Error('BU9796: connection cannot read');
        await this._command(ADSET_READ | (which === 1 ? 0x0F : 0x10));
        return (await this._conn.read(1))[0];
    }

    /**
     * Return one segment from the shadow RAM (no bus access).
     * @param {number} seg - Segment column, 0–14.
     * @param {number} com - Common line, 0–7.
     * @returns {boolean} True if the segment is set.
     * @throws {RangeError} If seg or com is out of range.
     */
    getPixel(seg, com) {
        _checkSegCom(seg, com);
        return Boolean(this._shadow[seg] & (1 << com));
    }
}

module.exports = { BU9796Minimal, BU9796Full };
