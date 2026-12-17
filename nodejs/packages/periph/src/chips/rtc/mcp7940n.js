'use strict';

const { guard } = require('../../background');

const _REG_RTCSEC = 0x00;
const _REG_RTCWKDAY = 0x03;
const _REG_RTCMTH = 0x05;
const _REG_CONTROL = 0x07;
const _REG_OSCTRIM = 0x08;
const _REG_ALM0 = 0x0A;
const _REG_ALM1 = 0x11;
const _REG_PWRDN = 0x18;
const _REG_SRAM = 0x20;

const _ST = 0x80;
const _OSCRUN = 0x20;
const _PWRFAIL = 0x10;
const _VBATEN = 0x08;
const _LPYR = 0x20;

const _CTRL_OUT = 0x80;
const _CTRL_SQWEN = 0x40;
const _CTRL_ALM1EN = 0x20;
const _CTRL_ALM0EN = 0x10;
const _CTRL_EXTOSC = 0x08;
const _CTRL_CRSTRIM = 0x04;
const _CTRL_SQWFS = 0x03;

const _ALMPOL = 0x80;
const _ALMMSK = 0x70;
const _ALMIF = 0x08;
const _TRIM_SIGN = 0x80;

const _SRAM_SIZE = 64;
const _SOURCE_ALARM0 = 0x01;
const _SOURCE_ALARM1 = 0x02;

const _TRIM_FINE_PPM = 2 / (60 * 32768) * 1e6;
const _TRIM_COARSE_PPM = 2 * 128 / 32768 * 1e6;

const _SQW_RATES = { 1: 0x00, 4096: 0x01, 8192: 0x02, 32768: 0x03 };
const _MATCHES = ['seconds', 'minutes', 'hours', 'weekday', 'date', null, null, 'all'];
const _MATCH_FIELDS = {
    seconds: ['second'],
    minutes: ['minute'],
    hours: ['hour'],
    weekday: ['weekday'],
    date: ['date'],
    all: ['second', 'minute', 'hour', 'weekday', 'date', 'month'],
};
const _LIMITS = {
    second: [0, 59], minute: [0, 59], hour: [0, 23], weekday: [0, 6], date: [1, 31], month: [1, 12],
};

function _check(name, value, low, high) {
    if (!Number.isInteger(value) || value < low || value > high) {
        throw new RangeError(`${name} must be ${low}-${high}`);
    }
}

function _bcdToInt(b) {
    return (b >> 4) * 10 + (b & 0x0F);
}

function _intToBcd(v) {
    return (Math.floor(v / 10) << 4) | (v % 10);
}

function _hourFromReg(b) {
    if (b & 0x40) return (_bcdToInt(b & 0x1F) % 12) + (b & 0x20 ? 12 : 0); // 12-hour mode, bit 5 = PM
    return _bcdToInt(b & 0x3F);
}

function _isSet(v) {
    return v !== null && v !== undefined;
}

function _checkIndex(index) {
    if (index !== 0 && index !== 1) throw new RangeError('index must be 0 or 1');
}

function _enableBits(source) {
    if (!Number.isInteger(source) || source === 0 || (source & ~(_SOURCE_ALARM0 | _SOURCE_ALARM1))) {
        throw new RangeError('source must be a combination of SOURCE_ALARM0 / SOURCE_ALARM1');
    }
    return (source & _SOURCE_ALARM0 ? _CTRL_ALM0EN : 0) | (source & _SOURCE_ALARM1 ? _CTRL_ALM1EN : 0);
}

/**
 * MCP7940N battery-backed I²C real-time clock/calendar with SRAM (Microchip) — minimal interface.
 *
 * A BCD calendar clock (years 2000-2099) with two alarms, a multifunction pin (square wave, alarm
 * interrupt or general-purpose output), digital trimming, a VBAT backup switch-over with a
 * power-fail time-stamp and 64 bytes of SRAM. Fixed I²C address 0x6F.
 *
 * The oscillator is off after power-up; `setDatetime()` starts it. `weekday` is 0=Sunday..6=Saturday
 * (stored as weekday + 1 in the chip's 1-7 counter). Writing RTCWKDAY always clears PWRFAIL.
 */
class MCP7940NMinimal {
    /**
     * @param {import('../../connection/register_connection').RegisterConnection} connection - I²C register connection at address 0x6F.
     */
    constructor(connection) {
        this._conn = connection;
    }

    async _readReg(reg) {
        return (await this._conn.readReg(reg, 1))[0];
    }

    async _writeReg(reg, value) {
        await this._conn.writeReg(reg, value & 0xFF);
    }

    async _updateReg(reg, clear, set) {
        await this._writeReg(reg, ((await this._readReg(reg)) & ~clear) | set);
    }

    /**
     * Read RTCSEC and RTCWKDAY once to confirm the chip answers; writes nothing.
     * @returns {Promise<void>}
     */
    async init() {
        await this._conn.readReg(_REG_RTCSEC, 1);
        await this._conn.readReg(_REG_RTCWKDAY, 1);
    }

    /**
     * Read the clock in one burst (0x00-0x06).
     * @returns {Promise<{year: number, month: number, day: number, weekday: number, hour: number, minute: number, second: number}>}
     *   year 2000-2099, weekday 0=Sunday..6=Saturday, hour 0-23 (a 12-hour setting is converted).
     */
    async getDatetime() {
        const b = await this._conn.readReg(_REG_RTCSEC, 7);
        return {
            year: 2000 + _bcdToInt(b[6]),
            month: _bcdToInt(b[5] & 0x1F),
            day: _bcdToInt(b[4] & 0x3F),
            weekday: ((b[3] & 0x07) + 6) % 7,
            hour: _hourFromReg(b[2]),
            minute: _bcdToInt(b[1] & 0x7F),
            second: _bcdToInt(b[0] & 0x7F),
        };
    }

    /**
     * Write 0x00-0x06 in one transaction in 24-hour mode and start the oscillator (ST = 1).
     * Keeps VBATEN; writing RTCWKDAY clears PWRFAIL and the power-fail time-stamps.
     * @param {number} year - 2000-2099.
     * @param {number} month - 1-12.
     * @param {number} day - 1-31.
     * @param {number} weekday - 0=Sunday..6=Saturday.
     * @param {number} hour - 0-23.
     * @param {number} minute - 0-59.
     * @param {number} second - 0-59.
     * @returns {Promise<void>}
     * @throws {RangeError} If any field is out of range.
     */
    async setDatetime(year, month, day, weekday, hour, minute, second) {
        _check('year', year, 2000, 2099);
        _check('month', month, 1, 12);
        _check('day', day, 1, 31);
        _check('weekday', weekday, 0, 6);
        _check('hour', hour, 0, 23);
        _check('minute', minute, 0, 59);
        _check('second', second, 0, 59);
        const vbaten = (await this._readReg(_REG_RTCWKDAY)) & _VBATEN;
        await this._conn.writeReg(_REG_RTCSEC, Buffer.from([
            _ST | _intToBcd(second), _intToBcd(minute), _intToBcd(hour), vbaten | (weekday + 1),
            _intToBcd(day), _intToBcd(month), _intToBcd(year - 2000)]));
    }
}

/**
 * MCP7940N full interface — extends Minimal with the oscillator and battery control, the power-fail
 * time-stamps, both alarms, the MFP modes (square wave, general-purpose output), trimming, the
 * external clock input, the SRAM and the interrupt API.
 */
class MCP7940NFull extends MCP7940NMinimal {
    /**
     * @param {import('../../connection/register_connection').RegisterConnection} connection - I²C register connection at address 0x6F.
     */
    constructor(connection) {
        super(connection);
        this._callback = null;
        this._edgeHandler = null;
        this._pollTimer = null;
    }

    /**
     * Report OSCRUN.
     * @returns {Promise<boolean>} True if the oscillator is enabled and running.
     */
    async oscillatorRunning() {
        return ((await this._readReg(_REG_RTCWKDAY)) & _OSCRUN) !== 0;
    }

    /**
     * Start the oscillator (ST = 1); the seconds are kept.
     * @returns {Promise<void>}
     */
    async startOscillator() {
        await this._updateReg(_REG_RTCSEC, 0, _ST);
    }

    /**
     * Stop the oscillator (ST = 0); the clock stops counting.
     * @returns {Promise<void>}
     */
    async stopOscillator() {
        await this._updateReg(_REG_RTCSEC, _ST, 0);
    }

    /**
     * Enable or disable the VBAT backup input (VBATEN). Keeps WKDAY; clears PWRFAIL and the time-stamps.
     * @param {boolean} on - True to switch to VBAT when VCC fails.
     * @returns {Promise<void>}
     */
    async enableBattery(on) {
        await this._updateReg(_REG_RTCWKDAY, _VBATEN | _PWRFAIL, on ? _VBATEN : 0);
    }

    /**
     * Report PWRFAIL.
     * @returns {Promise<boolean>} True if primary power was lost and the time-stamps were logged.
     */
    async powerFailed() {
        return ((await this._readReg(_REG_RTCWKDAY)) & _PWRFAIL) !== 0;
    }

    /**
     * Read the power-down and power-up time-stamps (0x18-0x1F).
     * @returns {Promise<{powerDown: {month: number, day: number, hour: number, minute: number},
     *   powerUp: {month: number, day: number, hour: number, minute: number}}>} All zero when PWRFAIL is clear.
     */
    async readPowerFailTimes() {
        const b = await this._conn.readReg(_REG_PWRDN, 8);
        const stamp = (o) => ({
            month: _bcdToInt(b[o + 3] & 0x1F),
            day: _bcdToInt(b[o + 2] & 0x3F),
            hour: _hourFromReg(b[o + 1]),
            minute: _bcdToInt(b[o] & 0x7F),
        });
        return { powerDown: stamp(0), powerUp: stamp(4) };
    }

    /**
     * Clear PWRFAIL, which also resets the time-stamps to 0.
     * @returns {Promise<void>}
     */
    async clearPowerFail() {
        await this._updateReg(_REG_RTCWKDAY, _PWRFAIL, 0);
    }

    /**
     * Report LPYR.
     * @returns {Promise<boolean>} True if the current year is a leap year.
     */
    async isLeapYear() {
        return ((await this._readReg(_REG_RTCMTH)) & _LPYR) !== 0;
    }

    /**
     * Program an alarm, clear its flag and enable it (ALMxEN = 1, SQWEN = 0).
     *
     * The fields compared by `match` must be given; others default to the lowest valid value. The
     * polarity ALMPOL is shared by both alarms (stored in alarm 0's weekday register).
     * @param {number} index - 0 or 1.
     * @param {object} [fields]
     * @param {number} [fields.second] - 0-59.
     * @param {number} [fields.minute] - 0-59.
     * @param {number} [fields.hour] - 0-23.
     * @param {number} [fields.weekday] - 0=Sunday..6=Saturday.
     * @param {number} [fields.date] - 1-31.
     * @param {number} [fields.month] - 1-12.
     * @param {string} [fields.match='all'] - 'seconds', 'minutes', 'hours', 'weekday', 'date' or 'all'.
     * @param {boolean} [fields.activeHigh=false] - MFP level when asserted (ALMPOL).
     * @returns {Promise<void>}
     * @throws {RangeError} On a bad index, match, missing matched field or out-of-range field.
     */
    async setAlarm(index, fields = {}) {
        _checkIndex(index);
        const match = fields.match === undefined ? 'all' : fields.match;
        if (!Object.prototype.hasOwnProperty.call(_MATCH_FIELDS, match)) {
            throw new RangeError('match must be seconds, minutes, hours, weekday, date or all');
        }
        for (const name of _MATCH_FIELDS[match]) {
            if (!_isSet(fields[name])) throw new RangeError(`match '${match}' needs ${name}`);
        }
        const v = {};
        for (const [name, [low, high]] of Object.entries(_LIMITS)) {
            if (_isSet(fields[name])) {
                _check(name, fields[name], low, high);
                v[name] = fields[name];
            } else {
                v[name] = low;
            }
        }
        const pol = fields.activeHigh ? _ALMPOL : 0;
        let wkday = (_MATCHES.indexOf(match) << 4) | (v.weekday + 1);
        if (index === 0) wkday |= pol;
        else await this._updateReg(_REG_ALM0 + 3, _ALMPOL, pol);
        await this._conn.writeReg(index === 0 ? _REG_ALM0 : _REG_ALM1, Buffer.from([
            _intToBcd(v.second), _intToBcd(v.minute), _intToBcd(v.hour), wkday, _intToBcd(v.date),
            _intToBcd(v.month)]));
        await this._updateReg(_REG_CONTROL, _CTRL_SQWEN, index === 0 ? _CTRL_ALM0EN : _CTRL_ALM1EN);
    }

    /**
     * Decode an alarm.
     * @param {number} index - 0 or 1.
     * @returns {Promise<{second: number, minute: number, hour: number, weekday: number, date: number,
     *   month: number, match: string|null, activeHigh: boolean, flag: boolean, enabled: boolean}>}
     *   `match` is null for a reserved mask.
     * @throws {RangeError} If index is not 0 or 1.
     */
    async getAlarm(index) {
        _checkIndex(index);
        const b = await this._conn.readReg(index === 0 ? _REG_ALM0 : _REG_ALM1, 6);
        const ctrl = await this._readReg(_REG_CONTROL);
        return {
            second: _bcdToInt(b[0] & 0x7F),
            minute: _bcdToInt(b[1] & 0x7F),
            hour: _hourFromReg(b[2]),
            weekday: ((b[3] & 0x07) + 6) % 7,
            date: _bcdToInt(b[4] & 0x3F),
            month: _bcdToInt(b[5] & 0x1F),
            match: _MATCHES[(b[3] & _ALMMSK) >> 4],
            activeHigh: (b[3] & _ALMPOL) !== 0,
            flag: (b[3] & _ALMIF) !== 0,
            enabled: (ctrl & (index === 0 ? _CTRL_ALM0EN : _CTRL_ALM1EN)) !== 0,
        };
    }

    /**
     * Disable an alarm (ALMxEN = 0).
     * @param {number} index - 0 or 1.
     * @returns {Promise<void>}
     * @throws {RangeError} If index is not 0 or 1.
     */
    async disableAlarm(index) {
        _checkIndex(index);
        await this._updateReg(_REG_CONTROL, index === 0 ? _CTRL_ALM0EN : _CTRL_ALM1EN, 0);
    }

    /**
     * Report an alarm flag ALMxIF (not cleared).
     * @param {number} index - 0 or 1.
     * @returns {Promise<boolean>} True if the alarm matched since the flag was cleared.
     * @throws {RangeError} If index is not 0 or 1.
     */
    async alarmFlag(index) {
        _checkIndex(index);
        return ((await this._readReg((index === 0 ? _REG_ALM0 : _REG_ALM1) + 3)) & _ALMIF) !== 0;
    }

    /**
     * Clear an alarm flag (ALMxIF = 0, other bits kept); it sets again while the match persists.
     * @param {number} index - 0 or 1.
     * @returns {Promise<void>}
     * @throws {RangeError} If index is not 0 or 1.
     */
    async clearAlarmFlag(index) {
        _checkIndex(index);
        await this._updateReg((index === 0 ? _REG_ALM0 : _REG_ALM1) + 3, _ALMIF, 0);
    }

    /**
     * Output a square wave on MFP, or switch it off. Enabling clears both alarm enables; 64 Hz is
     * the coarse-trim output (CRSTRIM = 1), the other rates clear CRSTRIM.
     * @param {number|null} frequencyHz - 1, 4096, 8192, 32768 or 64; null sets SQWEN = 0.
     * @returns {Promise<void>}
     * @throws {RangeError} If frequencyHz is not a supported rate or null.
     */
    async setSquareWave(frequencyHz) {
        if (!_isSet(frequencyHz)) {
            await this._updateReg(_REG_CONTROL, _CTRL_SQWEN, 0);
            return;
        }
        let bits;
        if (frequencyHz === 64) bits = _CTRL_SQWEN | _CTRL_CRSTRIM;
        else if (Object.prototype.hasOwnProperty.call(_SQW_RATES, frequencyHz)) bits = _CTRL_SQWEN | _SQW_RATES[frequencyHz];
        else throw new RangeError('frequencyHz must be 1, 4096, 8192, 32768, 64 or null');
        await this._updateReg(_REG_CONTROL,
            _CTRL_SQWEN | _CTRL_ALM0EN | _CTRL_ALM1EN | _CTRL_CRSTRIM | _CTRL_SQWFS, bits);
    }

    /**
     * Set the MFP general-purpose output level (OUT); only effective with the square wave and both
     * alarms disabled.
     * @param {boolean} level - True = high, false = low.
     * @returns {Promise<void>}
     */
    async setOutput(level) {
        await this._updateReg(_REG_CONTROL, _CTRL_OUT, level ? _CTRL_OUT : 0);
    }

    /**
     * Set digital trimming to the nearest achievable correction. Positive ppm adds clocks (SIGN = 1);
     * 0 disables trimming.
     * @param {number} ppm - Up to 127 steps of TRIM_FINE_PPM (≈ 129 ppm) or TRIM_COARSE_PPM.
     * @param {boolean} [coarse=false] - Coarse mode (CRSTRIM = 1).
     * @returns {Promise<void>}
     * @throws {RangeError} If ppm needs more than 127 steps.
     */
    async setTrim(ppm, coarse = false) {
        const step = coarse ? _TRIM_COARSE_PPM : _TRIM_FINE_PPM;
        const n = Math.floor(Math.abs(ppm) / step + 0.5);
        if (!(n <= 127)) throw new RangeError(`ppm out of range (max ${(127 * step).toFixed(1)})`);
        await this._writeReg(_REG_OSCTRIM, (ppm > 0 ? _TRIM_SIGN : 0) | n);
        await this._updateReg(_REG_CONTROL, _CTRL_CRSTRIM, coarse ? _CTRL_CRSTRIM : 0);
    }

    /**
     * Read the trim correction.
     * @returns {Promise<number>} ppm (positive = clocks added), using the CRSTRIM mode.
     */
    async getTrim() {
        const t = await this._readReg(_REG_OSCTRIM);
        const step = (await this._readReg(_REG_CONTROL)) & _CTRL_CRSTRIM ? _TRIM_COARSE_PPM : _TRIM_FINE_PPM;
        return (t & _TRIM_SIGN ? 1 : -1) * (t & 0x7F) * step;
    }

    /**
     * Select an external 32.768 kHz clock on X1 (EXTOSC).
     * @param {boolean} on - True = external clock, false = crystal.
     * @returns {Promise<void>}
     */
    async useExternalClock(on) {
        await this._updateReg(_REG_CONTROL, _CTRL_EXTOSC, on ? _CTRL_EXTOSC : 0);
    }

    /**
     * Read SRAM bytes in one burst.
     * @param {number} address - 0-63.
     * @param {number} length - 1..64 - address.
     * @returns {Promise<Buffer>}
     * @throws {RangeError} If the range leaves the 64-byte SRAM.
     */
    async readSram(address, length) {
        _check('address', address, 0, _SRAM_SIZE - 1);
        _check('length', length, 1, _SRAM_SIZE - address);
        return Buffer.from(await this._conn.readReg(_REG_SRAM + address, length));
    }

    /**
     * Write SRAM bytes in one transaction.
     * @param {number} address - 0-63.
     * @param {Buffer|number[]} data - 1..64 - address bytes.
     * @returns {Promise<void>}
     * @throws {RangeError} If the range leaves the 64-byte SRAM.
     */
    async writeSram(address, data) {
        _check('address', address, 0, _SRAM_SIZE - 1);
        _check('length', data.length, 1, _SRAM_SIZE - address);
        await this._conn.writeReg(_REG_SRAM + address, Buffer.from(data));
    }

    /**
     * Subscribe to alarm interrupts: an edge on `connection.intPin` (MFP; rising when ALMPOL = 1,
     * falling otherwise) if present, otherwise a 1 s timer polling the flags.
     * @param {function(number): void} callback - Called with the SOURCE_* bitmask of the alarms that
     *   fired (their flags are cleared).
     * @returns {Promise<void>}
     */
    async onInterrupt(callback) {
        this._callback = callback;
        const dispatch = async () => {
            const flags = await this.pollInterrupt();
            if (flags && this._callback) this._callback(flags);
        };
        if (this._conn.intPin) {
            const rising = ((await this._readReg(_REG_ALM0 + 3)) & _ALMPOL) !== 0;
            this._edgeHandler = guard(this, dispatch);
            await this._conn.intPin.onEdge(this._edgeHandler, rising ? 'rising' : 'falling');
        } else {
            this._pollTimer = setInterval(guard(this, dispatch), 1000);
        }
    }

    /**
     * Unsubscribe and stop delivery.
     * @returns {Promise<void>}
     */
    async offInterrupt() {
        if (this._conn.intPin && this._edgeHandler) {
            await this._conn.intPin.offEdge(this._edgeHandler);
            this._edgeHandler = null;
        }
        if (this._pollTimer) {
            clearInterval(this._pollTimer);
            this._pollTimer = null;
        }
        this._callback = null;
    }

    /**
     * Read both alarm flags and clear the ones that are set.
     * @returns {Promise<number>} SOURCE_ALARM0 | SOURCE_ALARM1 bitmask of the set flags.
     */
    async pollInterrupt() {
        let flags = 0;
        for (const [source, reg] of [[_SOURCE_ALARM0, _REG_ALM0 + 3], [_SOURCE_ALARM1, _REG_ALM1 + 3]]) {
            const value = await this._readReg(reg);
            if (value & _ALMIF) {
                flags |= source;
                await this._writeReg(reg, value & ~_ALMIF);
            }
        }
        return flags;
    }

    /**
     * Enable alarm interrupts on MFP (ALMxEN = 1, SQWEN = 0).
     * @param {number} source - Bitwise OR of SOURCE_ALARM0 / SOURCE_ALARM1.
     * @returns {Promise<void>}
     * @throws {RangeError} If source is empty or has unknown bits.
     */
    async enableInterrupt(source) {
        await this._updateReg(_REG_CONTROL, _CTRL_SQWEN, _enableBits(source));
    }

    /**
     * Disable alarm interrupts (ALMxEN = 0, SQWEN = 0).
     * @param {number} source - Bitwise OR of SOURCE_ALARM0 / SOURCE_ALARM1.
     * @returns {Promise<void>}
     * @throws {RangeError} If source is empty or has unknown bits.
     */
    async disableInterrupt(source) {
        await this._updateReg(_REG_CONTROL, _CTRL_SQWEN | _enableBits(source), 0);
    }
}

/** Fixed I²C address. */
MCP7940NMinimal.I2C_ADDRESS = 0x6F;
/** Interrupt source: alarm 0 match (ALM0IF). */
MCP7940NFull.SOURCE_ALARM0 = _SOURCE_ALARM0;
/** Interrupt source: alarm 1 match (ALM1IF). */
MCP7940NFull.SOURCE_ALARM1 = _SOURCE_ALARM1;
/** Size of the SRAM in bytes. */
MCP7940NFull.SRAM_SIZE = _SRAM_SIZE;
/** Fine trim step in ppm (2 clocks per minute). */
MCP7940NFull.TRIM_FINE_PPM = _TRIM_FINE_PPM;
/** Coarse trim step in ppm (2 clocks 128 times per second). */
MCP7940NFull.TRIM_COARSE_PPM = _TRIM_COARSE_PPM;

module.exports = { MCP7940NMinimal, MCP7940NFull };
