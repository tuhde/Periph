'use strict';

const { guard } = require('../../background');

const _REG_TOD0    = 0x00;
const _REG_WDALM0  = 0x04;
const _REG_CONTROL = 0x07;
const _REG_STATUS  = 0x08;

const _CTRL_EOSC  = 0x80;
const _CTRL_WACE  = 0x40;
const _CTRL_WDALM = 0x20;
const _CTRL_INTCN = 0x08;
const _CTRL_RS    = 0x06;
const _CTRL_AIE   = 0x01;

const _STATUS_OSF = 0x80;
const _STATUS_AF  = 0x01;

const _SQW_RATES = { 1: 0x00, 4096: 0x02, 8192: 0x04, 32768: 0x06 };
const _SECONDS_MAX = 0xFFFFFFFF;
const _COUNTER_MAX = 0xFFFFFF;
const _DAYS_IN_MONTH = [31, 28, 31, 30, 31, 30, 31, 31, 30, 31, 30, 31];

function _check(name, value, low, high) {
    if (!Number.isInteger(value) || value < low || value > high) {
        throw new RangeError(`${name} must be ${low}-${high}`);
    }
}

function _isLeap(year) {
    return year % 4 === 0 && (year % 100 !== 0 || year % 400 === 0);
}

/**
 * Convert a Unix-time counter value to a UTC calendar date/time.
 * @param {number} seconds - 0..4294967295.
 * @returns {{year: number, month: number, day: number, weekday: number, hour: number, minute: number, second: number}}
 *   `weekday` is ISO 8601 (1=Monday..7=Sunday).
 */
function secondsToDatetime(seconds) {
    const days = Math.floor(seconds / 86400);
    const rem = seconds % 86400;
    // Civil-from-days (H. Hinnant); all values are non-negative here.
    const z = days + 719468;
    const era = Math.floor(z / 146097);
    const doe = z - era * 146097;
    const yoe = Math.floor((doe - Math.floor(doe / 1460) + Math.floor(doe / 36524) - Math.floor(doe / 146096)) / 365);
    const doy = doe - (365 * yoe + Math.floor(yoe / 4) - Math.floor(yoe / 100));
    const mp = Math.floor((5 * doy + 2) / 153);
    const day = doy - Math.floor((153 * mp + 2) / 5) + 1;
    const month = mp < 10 ? mp + 3 : mp - 9;
    const year = yoe + era * 400 + (month <= 2 ? 1 : 0);
    return {
        year, month, day,
        weekday: (days + 3) % 7 + 1,  // 1970-01-01 was a Thursday
        hour: Math.floor(rem / 3600),
        minute: Math.floor(rem / 60) % 60,
        second: rem % 60,
    };
}

/**
 * Convert a UTC calendar date/time to the Unix-time counter value.
 * @param {number} year - 1970-2106.
 * @param {number} month - 1-12.
 * @param {number} day - 1..days in month.
 * @param {number} hour - 0-23.
 * @param {number} minute - 0-59.
 * @param {number} second - 0-59.
 * @returns {number} Seconds since 1970-01-01 00:00:00 UTC.
 * @throws {RangeError} If a field is out of range or the result exceeds 32 bits.
 */
function datetimeToSeconds(year, month, day, hour, minute, second) {
    _check('year', year, 1970, 2106);
    _check('month', month, 1, 12);
    _check('day', day, 1, month === 2 && _isLeap(year) ? 29 : _DAYS_IN_MONTH[month - 1]);
    _check('hour', hour, 0, 23);
    _check('minute', minute, 0, 59);
    _check('second', second, 0, 59);
    const y = year - (month <= 2 ? 1 : 0);
    const era = Math.floor(y / 400);
    const yoe = y - era * 400;
    const doy = Math.floor((153 * (month > 2 ? month - 3 : month + 9) + 2) / 5) + day - 1;
    const doe = yoe * 365 + Math.floor(yoe / 4) - Math.floor(yoe / 100) + doy;
    const days = era * 146097 + doe - 719468;
    const seconds = days * 86400 + hour * 3600 + minute * 60 + second;
    if (seconds > _SECONDS_MAX) throw new RangeError('date/time must not be after 2106-02-07 06:28:15');
    return seconds;
}

/**
 * DS1371 I²C 32-bit binary counter watchdog clock (Maxim Integrated /
 * Analog Devices) — minimal interface.
 *
 * A 32-bit binary seconds counter (no BCD calendar) plus a 24-bit counter
 * that works as a periodic alarm, a watchdog or three bytes of RAM. Fixed
 * I²C address 0x68 (shared with the DS1307, DS3231 and PCF8523 — no
 * identity register). `init()` reads STATUS once and writes nothing; the
 * power-up defaults (oscillator running, 32.768 kHz square wave, counter
 * disabled) are left as found.
 *
 * Epoch convention: the counter is treated as Unix time (seconds since
 * 1970-01-01 00:00:00 UTC), valid until 2106-02-07 06:28:15; calendar
 * conversion is done in the driver (UTC, no leap seconds). `weekday` is
 * ISO 8601 (1=Monday..7=Sunday).
 */
class DS1371Minimal {
    /**
     * @param {import('../../connection/register_connection').RegisterConnection} connection - I²C register connection at address 0x68.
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

    /**
     * Confirm the device answers by reading STATUS (no identity register, no writes).
     * @returns {Promise<void>}
     */
    async init() {
        await this._readReg(_REG_STATUS);
    }

    /**
     * Read the 32-bit time-of-day counter in one 4-byte burst.
     * @returns {Promise<number>} Seconds since the Unix epoch; check `oscillatorStopped()` (Full) for validity.
     */
    async getSeconds() {
        const b = await this._conn.readReg(_REG_TOD0, 4);
        return (b[0] | (b[1] << 8) | (b[2] << 16) | (b[3] << 24)) >>> 0;
    }

    /**
     * Write the 32-bit counter in one transaction and clear OSF. The write
     * resets the divider chain; the next increment follows one second later.
     * @param {number} seconds - 0..4294967295 (Unix time).
     * @returns {Promise<void>}
     * @throws {RangeError} If seconds is out of range.
     */
    async setSeconds(seconds) {
        _check('seconds', seconds, 0, _SECONDS_MAX);
        await this._conn.writeReg(_REG_TOD0, Buffer.from([
            seconds & 0xFF, (seconds >>> 8) & 0xFF, (seconds >>> 16) & 0xFF, (seconds >>> 24) & 0xFF]));
        await this._writeReg(_REG_STATUS, _STATUS_AF);  // OSF <- 0; writing AF = 1 leaves AF unchanged
    }

    /**
     * Read the counter and convert it to a UTC calendar date/time (OSF is not checked).
     * @returns {Promise<{year: number, month: number, day: number, weekday: number, hour: number, minute: number, second: number}>}
     */
    async getDatetime() {
        return secondsToDatetime(await this.getSeconds());
    }

    /**
     * Convert a UTC calendar date/time to seconds and write the counter (clears OSF).
     * `weekday` is range-checked but otherwise ignored.
     * @param {number} year - 1970-2106 (up to 2106-02-07 06:28:15).
     * @param {number} month - 1-12.
     * @param {number} day - 1..days in month.
     * @param {number} weekday - 1-7 (ignored).
     * @param {number} hour - 0-23.
     * @param {number} minute - 0-59.
     * @param {number} second - 0-59.
     * @returns {Promise<void>}
     * @throws {RangeError} If any field is out of range.
     */
    async setDatetime(year, month, day, weekday, hour, minute, second) {
        _check('weekday', weekday, 1, 7);
        await this.setSeconds(datetimeToSeconds(year, month, day, hour, minute, second));
    }
}

/**
 * DS1371 full interface — extends Minimal with oscillator control, the
 * square wave, the periodic alarm, the watchdog, the 3-byte RAM and the
 * interrupt API.
 */
class DS1371Full extends DS1371Minimal {
    /**
     * @param {import('../../connection/register_connection').RegisterConnection} connection - I²C register connection at address 0x68.
     */
    constructor(connection) {
        super(connection);
        this._callback = null;
        this._edgeHandler = null;
        this._pollTimer = null;
    }

    async _writeCounter(value) {
        await this._conn.writeReg(_REG_WDALM0, Buffer.from([value & 0xFF, (value >> 8) & 0xFF, (value >> 16) & 0xFF]));
    }

    /**
     * Report the oscillator stop flag.
     * @returns {Promise<boolean>} True if the oscillator is or was stopped since OSF was last cleared.
     */
    async oscillatorStopped() {
        return ((await this._readReg(_REG_STATUS)) & _STATUS_OSF) !== 0;
    }

    /**
     * Clear OSF (AF is left unchanged).
     * @returns {Promise<void>}
     */
    async clearOscillatorFlag() {
        await this._writeReg(_REG_STATUS, _STATUS_AF);
    }

    /**
     * Start the oscillator (EOSC = 0).
     * @returns {Promise<void>}
     */
    async startOscillator() {
        await this._writeReg(_REG_CONTROL, (await this._readReg(_REG_CONTROL)) & ~_CTRL_EOSC);
    }

    /**
     * Stop the oscillator (EOSC = 1) for low-power standby; the counter halts and OSF is set.
     * @returns {Promise<void>}
     */
    async stopOscillator() {
        await this._writeReg(_REG_CONTROL, (await this._readReg(_REG_CONTROL)) | _CTRL_EOSC);
    }

    /**
     * Output a square wave on SQW/INT, or turn it off.
     * @param {number|null} frequencyHz - 1, 4096, 8192 or 32768 (INTCN = 0, RS2:RS1);
     *   `null` selects the interrupt mode with AIE = 0 so the pin stays high impedance.
     * @returns {Promise<void>}
     * @throws {RangeError} If frequencyHz is not a supported rate or null.
     */
    async setSquareWave(frequencyHz) {
        if (frequencyHz !== null && frequencyHz !== undefined && !(frequencyHz in _SQW_RATES)) {
            throw new RangeError('frequencyHz must be 1, 4096, 8192, 32768 or null');
        }
        const control = await this._readReg(_REG_CONTROL);
        if (frequencyHz === null || frequencyHz === undefined) {
            await this._writeReg(_REG_CONTROL, (control | _CTRL_INTCN) & ~_CTRL_AIE);
            return;
        }
        await this._writeReg(_REG_CONTROL, (control & ~(_CTRL_INTCN | _CTRL_RS)) | _SQW_RATES[frequencyHz]);
    }

    /**
     * Start the periodic alarm: AF is set every `seconds` seconds. Clears
     * WACE and WD/ALM, writes the 24-bit value, then sets WACE = 1. With
     * `enableInterrupt` also sets INTCN = AIE = 1 (SQW/INT low until AF is
     * cleared), otherwise AIE = 0.
     * @param {number} seconds - Alarm period, 1-16777215.
     * @param {boolean} [enableInterrupt=true] - Drive SQW/INT on the alarm.
     * @returns {Promise<void>}
     * @throws {RangeError} If seconds is out of range.
     */
    async setAlarm(seconds, enableInterrupt = true) {
        _check('seconds', seconds, 1, _COUNTER_MAX);
        let control = (await this._readReg(_REG_CONTROL)) & ~(_CTRL_WACE | _CTRL_WDALM);
        await this._writeReg(_REG_CONTROL, control);
        await this._writeCounter(seconds);
        control |= _CTRL_WACE;
        if (enableInterrupt) control |= _CTRL_INTCN | _CTRL_AIE;
        else control &= ~_CTRL_AIE;
        await this._writeReg(_REG_CONTROL, control);
    }

    /**
     * Arm the watchdog: timeout = ticks / 4096 s. Clears WACE, sets WD/ALM,
     * writes the 24-bit value (WDS must be low meanwhile), then toggles WACE
     * 0 -> 1 with INTCN = AIE = 1. On timeout AF is set and SQW/INT pulses
     * low for 250 ms. Keep it alive with `feedWatchdog()` or a rising edge on WDS.
     * @param {number} ticks - Timeout in 1/4096 s ticks, 1-16777215.
     * @returns {Promise<void>}
     * @throws {RangeError} If ticks is out of range.
     */
    async setWatchdog(ticks) {
        _check('ticks', ticks, 1, _COUNTER_MAX);
        const control = ((await this._readReg(_REG_CONTROL)) & ~_CTRL_WACE) | _CTRL_WDALM;
        await this._writeReg(_REG_CONTROL, control);
        await this._writeCounter(ticks);
        await this._writeReg(_REG_CONTROL, control | _CTRL_WACE | _CTRL_INTCN | _CTRL_AIE);
    }

    /**
     * Reload and restart the watchdog by reading one counter byte.
     * @returns {Promise<void>}
     */
    async feedWatchdog() {
        await this._readReg(_REG_WDALM0);
    }

    /**
     * Read the 24-bit watchdog/alarm counter seed. Reading the counter
     * reloads it, so in watchdog mode this also feeds the watchdog.
     * @returns {Promise<number>} Counter value (seconds in alarm mode, 1/4096 s ticks in watchdog mode).
     */
    async getWatchdog() {
        const b = await this._conn.readReg(_REG_WDALM0, 3);
        return b[0] | (b[1] << 8) | (b[2] << 16);
    }

    /**
     * Stop the alarm or watchdog (WACE = 0, AIE = 0).
     * @returns {Promise<void>}
     */
    async disableAlarm() {
        await this._writeReg(_REG_CONTROL, (await this._readReg(_REG_CONTROL)) & ~(_CTRL_WACE | _CTRL_AIE));
    }

    /**
     * Report the alarm/watchdog flag.
     * @returns {Promise<boolean>} True when the counter reached zero (AF = 1).
     */
    async alarmFlag() {
        return ((await this._readReg(_REG_STATUS)) & _STATUS_AF) !== 0;
    }

    /**
     * Clear AF (OSF is written back unchanged); a watchdog pulse is not shortened.
     * @returns {Promise<void>}
     */
    async clearAlarmFlag() {
        await this._writeReg(_REG_STATUS, (await this._readReg(_REG_STATUS)) & _STATUS_OSF);
    }

    /**
     * Read the three watchdog/alarm bytes as RAM (only meaningful while WACE = 0).
     * @returns {Promise<Buffer>} 3 bytes.
     */
    async readRam() {
        return Buffer.from(await this._conn.readReg(_REG_WDALM0, 3));
    }

    /**
     * Write the three watchdog/alarm bytes as RAM in one transaction (only while WACE = 0).
     * @param {Buffer|Uint8Array|number[]} data - Exactly 3 bytes.
     * @returns {Promise<void>}
     * @throws {RangeError} If data is not 3 bytes long.
     */
    async writeRam(data) {
        if (data.length !== 3) throw new RangeError('data must be 3 bytes');
        await this._conn.writeReg(_REG_WDALM0, Buffer.from(data));
    }

    /**
     * Read the CONTROL register.
     * @returns {Promise<number>} Raw CONTROL byte (EOSC bit 7, WACE 6, WD/ALM 5, INTCN 3, RS2:RS1 2:1, AIE 0).
     */
    async getControl() {
        return this._readReg(_REG_CONTROL);
    }

    /**
     * Read STATUS and clear AF if it is set.
     * @returns {Promise<number>} Pre-clear STATUS byte — mask with `STATUS_ALARM` / `STATUS_OSC_STOP`.
     */
    async pollInterrupt() {
        const status = await this._readReg(_REG_STATUS);
        if (status & _STATUS_AF) await this._writeReg(_REG_STATUS, status & _STATUS_OSF);
        return status;
    }

    static _checkSource(source) {
        if (source !== DS1371Full.SOURCE_ALARM && source !== DS1371Full.SOURCE_WATCHDOG) {
            throw new RangeError('source must be SOURCE_ALARM or SOURCE_WATCHDOG');
        }
    }

    /**
     * Select the counter mode for `source`, set INTCN = AIE = 1 and toggle
     * WACE 0 -> 1 so a value written earlier by `setAlarm()`/`setWatchdog()` runs.
     * @param {number} source - `DS1371Full.SOURCE_ALARM` or `SOURCE_WATCHDOG`.
     * @returns {Promise<void>}
     * @throws {RangeError} For any other value.
     */
    async enableInterrupt(source) {
        DS1371Full._checkSource(source);
        let control = (await this._readReg(_REG_CONTROL)) & ~(_CTRL_WACE | _CTRL_WDALM);
        if (source === DS1371Full.SOURCE_WATCHDOG) control |= _CTRL_WDALM;
        await this._writeReg(_REG_CONTROL, control);
        await this._writeReg(_REG_CONTROL, control | _CTRL_WACE | _CTRL_INTCN | _CTRL_AIE);
    }

    /**
     * Disable the alarm/watchdog interrupt (AIE = WACE = INTCN = 0); SQW/INT
     * returns to the square wave.
     * @param {number} source - `DS1371Full.SOURCE_ALARM` or `SOURCE_WATCHDOG`.
     * @returns {Promise<void>}
     * @throws {RangeError} For any other value.
     */
    async disableInterrupt(source) {
        DS1371Full._checkSource(source);
        await this._writeReg(_REG_CONTROL,
            (await this._readReg(_REG_CONTROL)) & ~(_CTRL_AIE | _CTRL_WACE | _CTRL_INTCN));
    }

    /**
     * Subscribe to alarm/watchdog interrupts. Uses `connection.intPin.onEdge()`
     * (falling edge on SQW/INT) when an INT-line InputPin is wired; falls back
     * to a 5 ms polling loop otherwise.
     * @param {function(number): void} callback - Called with the pre-clear STATUS byte when AF was set.
     * @returns {Promise<void>}
     */
    async onInterrupt(callback) {
        this._callback = callback;
        const dispatch = async () => {
            const status = await this.pollInterrupt();
            if ((status & _STATUS_AF) && this._callback) this._callback(status);
        };
        if (this._conn.intPin) {
            this._edgeHandler = guard(this, dispatch);
            await this._conn.intPin.onEdge(this._edgeHandler, 'falling');
        } else {
            this._pollTimer = setInterval(guard(this, dispatch), 5);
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
}

/** Fixed 7-bit I²C address. */
DS1371Minimal.I2C_ADDRESS = 0x68;
/** Interrupt source: periodic alarm (WD/ALM = 0, one-second tick). */
DS1371Full.SOURCE_ALARM = 0x01;
/** Interrupt source: watchdog timeout (WD/ALM = 1, 1/4096 s tick, 250 ms pulse). */
DS1371Full.SOURCE_WATCHDOG = 0x02;
/** STATUS bit 7 — oscillator stop flag. */
DS1371Full.STATUS_OSC_STOP = 0x80;
/** STATUS bit 0 — alarm/watchdog flag. */
DS1371Full.STATUS_ALARM = 0x01;
/** Largest value of the 24-bit watchdog/alarm counter. */
DS1371Full.COUNTER_MAX = _COUNTER_MAX;

module.exports = { DS1371Minimal, DS1371Full, secondsToDatetime, datetimeToSeconds };
