'use strict';

const _REG_SECONDS = 0x00;
const _REG_HOURS   = 0x02;
const _REG_DAY     = 0x03;
const _REG_CONTROL = 0x07;
const _REG_RAM     = 0x08;

const _SECONDS_CH = 0x80;
const _HOURS_12   = 0x40;
const _HOURS_PM   = 0x20;

const _CONTROL_OUT  = 0x80;
const _CONTROL_SQWE = 0x10;
const _CONTROL_RS   = 0x03;

const _SQW_RATES = { 1: 0x00, 4096: 0x01, 8192: 0x02, 32768: 0x03 };

/** Fixed 7-bit I²C address. */
const I2C_ADDRESS = 0x68;

/** Size of the battery-backed SRAM in bytes (registers 0x08-0x3F). */
const RAM_SIZE = 56;

function _bcdToInt(b) {
    return ((b >> 4) & 0x0F) * 10 + (b & 0x0F);
}

function _intToBcd(v) {
    return (Math.floor(v / 10) << 4) | (v % 10);
}

function _decodeHour(raw) {
    if (raw & _HOURS_12) return (_bcdToInt(raw & 0x1F) % 12) + ((raw & _HOURS_PM) ? 12 : 0);
    return _bcdToInt(raw & 0x3F);
}

function _encodeHour(hour, hour12) {
    if (!hour12) return _intToBcd(hour);
    return _HOURS_12 | (hour >= 12 ? _HOURS_PM : 0) | _intToBcd(hour % 12 || 12);
}

function _check(name, value, low, high) {
    if (!Number.isInteger(value) || value < low || value > high) {
        throw new RangeError(`${name} must be ${low}-${high}`);
    }
}

function _checkTime(hour, minute, second) {
    _check('hour', hour, 0, 23);
    _check('minute', minute, 0, 59);
    _check('second', second, 0, 59);
}

function _checkDate(year, month, day, weekday) {
    _check('year', year, 2000, 2099);
    _check('month', month, 1, 12);
    _check('day', day, 1, 31);
    _check('weekday', weekday, 1, 7);
}

function _dateBytes(year, month, day, weekday) {
    return [weekday, _intToBcd(day), _intToBcd(month), _intToBcd(year - 2000)];
}

function _decodeTime(raw) {
    return {
        hour:   _decodeHour(raw[2]),
        minute: _bcdToInt(raw[1] & 0x7F),
        second: _bcdToInt(raw[0] & 0x7F),
    };
}

function _decodeDate(raw) {
    return {
        year:    2000 + _bcdToInt(raw[3]),
        month:   _bcdToInt(raw[2] & 0x1F),
        day:     _bcdToInt(raw[1] & 0x3F),
        weekday: raw[0] & 0x07,
    };
}

/**
 * DS1307 64 x 8 serial I²C real-time clock (Maxim Integrated) — minimal interface.
 *
 * BCD calendar clock (seconds..year, 12- or 24-hour mode, leap years up to 2100) for a
 * 32.768 kHz crystal, with 56 bytes of battery-backed SRAM and an open-drain SQW/OUT pin. No
 * alarms, no interrupts, no calibration. Fixed I²C address 0x68 (shared with the DS3231, PCF8523
 * and others — there is no identity register), standard mode (100 kHz) only. `init()` reads
 * SECONDS once and writes nothing.
 *
 * `weekday` is ISO 8601, 1=Monday..7=Sunday (stored as is in DAY).
 */
class DS1307Minimal {
    /**
     * @param {import('../../connection/register_connection').RegisterConnection} connection - I²C register connection at address 0x68.
     */
    constructor(connection) {
        this._conn = connection;
    }

    /**
     * Confirm the device answers by reading SECONDS (no writes — the DS1307 has no identity
     * register).
     * @returns {Promise<void>}
     */
    async init() {
        await this._conn.readReg(_REG_SECONDS, 1);
    }

    /**
     * Read the calendar clock (one 7-byte burst from 0x00). 12-hour data is converted to 0-23;
     * check `valid()` (Full) to know whether the clock runs.
     * @returns {Promise<{year: number, month: number, day: number, weekday: number, hour: number, minute: number, second: number}>}
     *   `year` is 2000-2099, `hour` is 0-23, `weekday` is 1=Monday..7=Sunday.
     */
    async getDatetime() {
        const raw = await this._conn.readReg(_REG_SECONDS, 7);
        return { ..._decodeDate(raw.subarray(3, 7)), ..._decodeTime(raw.subarray(0, 3)) };
    }

    /**
     * Write the calendar clock in one 7-byte transaction starting at 0x00, with CH = 0 (starts
     * the oscillator) and 24-hour mode.
     * @param {number} year    - 2000-2099.
     * @param {number} month   - 1-12.
     * @param {number} day     - 1-31.
     * @param {number} weekday - 1=Monday..7=Sunday.
     * @param {number} hour    - 0-23.
     * @param {number} minute  - 0-59.
     * @param {number} second  - 0-59.
     * @returns {Promise<void>}
     * @throws {RangeError} If any field is out of range (nothing is written).
     */
    async setDatetime(year, month, day, weekday, hour, minute, second) {
        _checkDate(year, month, day, weekday);
        _checkTime(hour, minute, second);
        await this._conn.writeReg(_REG_SECONDS, Buffer.from([
            _intToBcd(second), _intToBcd(minute), _intToBcd(hour),
            ..._dateBytes(year, month, day, weekday),
        ]));
    }
}

/**
 * DS1307 full interface — extends Minimal with clock halt/start, partial time and date access,
 * 12/24-hour mode, the square-wave / static output on SQW/OUT and the 56-byte battery-backed
 * RAM.
 */
class DS1307Full extends DS1307Minimal {
    async _readReg(reg) {
        return (await this._conn.readReg(reg, 1))[0];
    }

    async _writeReg(reg, value) {
        await this._conn.writeReg(reg, Buffer.from([value & 0xFF]));
    }

    /**
     * Report whether the oscillator runs.
     * @returns {Promise<boolean>} true when SECONDS.CH = 0.
     */
    async isRunning() {
        return ((await this._readReg(_REG_SECONDS)) & _SECONDS_CH) === 0;
    }

    /**
     * Stop the oscillator (CH = 1, keeping the seconds value); minimises the backup current.
     * @returns {Promise<void>}
     */
    async halt() {
        await this._writeReg(_REG_SECONDS, (await this._readReg(_REG_SECONDS)) | _SECONDS_CH);
    }

    /**
     * Start the oscillator (CH = 0, keeping the seconds value).
     * @returns {Promise<void>}
     */
    async start() {
        await this._writeReg(_REG_SECONDS, (await this._readReg(_REG_SECONDS)) & ~_SECONDS_CH);
    }

    /**
     * Report whether the clock holds a valid time. CH = 1 after the first power-up or a lost
     * backup supply; the chip gives no other sign of an earlier power loss.
     * @returns {Promise<boolean>} true when CH = 0.
     */
    async valid() {
        return this.isRunning();
    }

    /**
     * Read the time registers (0x00-0x02).
     * @returns {Promise<{hour: number, minute: number, second: number}>} `hour` is 0-23.
     */
    async getTime() {
        return _decodeTime(await this._conn.readReg(_REG_SECONDS, 3));
    }

    /**
     * Read the date registers (0x03-0x06).
     * @returns {Promise<{year: number, month: number, day: number, weekday: number}>}
     *   `weekday` is 1=Monday..7=Sunday.
     */
    async getDate() {
        return _decodeDate(await this._conn.readReg(_REG_DAY, 4));
    }

    /**
     * Write SECONDS, MINUTES and HOURS in one transaction, keeping CH (a halted clock stays
     * halted) and the current 12/24-hour mode.
     * @param {number} hour   - 0-23.
     * @param {number} minute - 0-59.
     * @param {number} second - 0-59.
     * @returns {Promise<void>}
     * @throws {RangeError} If any field is out of range (nothing is written).
     */
    async setTime(hour, minute, second) {
        _checkTime(hour, minute, second);
        const cur = await this._conn.readReg(_REG_SECONDS, 3);
        await this._conn.writeReg(_REG_SECONDS, Buffer.from([
            (cur[0] & _SECONDS_CH) | _intToBcd(second),
            _intToBcd(minute),
            _encodeHour(hour, (cur[2] & _HOURS_12) !== 0),
        ]));
    }

    /**
     * Write DAY, DATE, MONTH and YEAR in one transaction.
     * @param {number} year    - 2000-2099.
     * @param {number} month   - 1-12.
     * @param {number} day     - 1-31.
     * @param {number} weekday - 1=Monday..7=Sunday.
     * @returns {Promise<void>}
     * @throws {RangeError} If any field is out of range (nothing is written).
     */
    async setDate(year, month, day, weekday) {
        _checkDate(year, month, day, weekday);
        await this._conn.writeReg(_REG_DAY, Buffer.from(_dateBytes(year, month, day, weekday)));
    }

    /**
     * Switch between 12- and 24-hour mode, re-entering the current hour. `getDatetime()` and
     * `getTime()` return 0-23 either way.
     * @param {boolean} hour12 - true selects 12-hour (AM/PM) mode, false 24-hour mode.
     * @returns {Promise<void>}
     */
    async setHourMode(hour12) {
        const hour = _decodeHour(await this._readReg(_REG_HOURS));
        await this._writeReg(_REG_HOURS, _encodeHour(hour, Boolean(hour12)));
    }

    /**
     * Enable the square wave on SQW/OUT, or turn it off.
     * @param {number|null} frequencyHz - 1, 4096, 8192 or 32768; null clears SQWE (the pin then
     *   follows OUT).
     * @returns {Promise<void>}
     * @throws {RangeError} If frequencyHz is not a supported rate or null.
     */
    async setSquareWave(frequencyHz) {
        if (frequencyHz !== null && frequencyHz !== undefined && !(frequencyHz in _SQW_RATES)) {
            throw new RangeError('frequencyHz must be 1, 4096, 8192, 32768 or null');
        }
        const control = await this._readReg(_REG_CONTROL);
        if (frequencyHz === null || frequencyHz === undefined) {
            await this._writeReg(_REG_CONTROL, control & ~_CONTROL_SQWE);
        } else {
            await this._writeReg(_REG_CONTROL,
                (control & ~_CONTROL_RS) | _CONTROL_SQWE | _SQW_RATES[frequencyHz]);
        }
    }

    /**
     * Drive SQW/OUT as a static level (SQWE = 0, OUT = level).
     * @param {boolean} level - true releases the open-drain pin (high via the pull-up), false
     *   pulls it low.
     * @returns {Promise<void>}
     */
    async setOutput(level) {
        const control = (await this._readReg(_REG_CONTROL)) & ~(_CONTROL_SQWE | _CONTROL_OUT);
        await this._writeReg(_REG_CONTROL, control | (level ? _CONTROL_OUT : 0));
    }

    /**
     * Read the CONTROL register.
     * @returns {Promise<number>} Raw CONTROL byte (OUT bit 7, SQWE bit 4, RS bits 1:0).
     */
    async getControl() {
        return this._readReg(_REG_CONTROL);
    }

    /**
     * Read battery-backed SRAM (register 0x08 + address).
     * @param {number} address - RAM offset 0-55.
     * @param {number} length  - 1..56-address bytes (no wrap past offset 55).
     * @returns {Promise<Buffer>} The RAM contents.
     * @throws {RangeError} If the range is outside the 56-byte RAM.
     */
    async readRam(address, length) {
        DS1307Full._checkRam(address, length);
        return Buffer.from(await this._conn.readReg(_REG_RAM + address, length));
    }

    /**
     * Write battery-backed SRAM in one transaction (register 0x08 + address).
     * @param {number} address - RAM offset 0-55.
     * @param {Buffer|Uint8Array|number[]} data - 1..56-address bytes (no wrap past offset 55).
     * @returns {Promise<void>}
     * @throws {RangeError} If the range is outside the 56-byte RAM.
     */
    async writeRam(address, data) {
        DS1307Full._checkRam(address, data.length);
        await this._conn.writeReg(_REG_RAM + address, Buffer.from(data));
    }

    static _checkRam(address, length) {
        _check('address', address, 0, RAM_SIZE - 1);
        if (!Number.isInteger(length) || length < 1 || length > RAM_SIZE - address) {
            throw new RangeError('length must be 1..56-address');
        }
    }
}

/** Fixed 7-bit I²C address. */
DS1307Minimal.I2C_ADDRESS = I2C_ADDRESS;

module.exports = { DS1307Minimal, DS1307Full, I2C_ADDRESS, RAM_SIZE };
