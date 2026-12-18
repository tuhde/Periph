'use strict';

const { guard } = require('../../background');

const _REVID = 0x1;

const _REG_CONFIG1 = 0x00;
const _REG_CONFIG2 = 0x01;
const _REG_INT_POLARITY = 0x02;
const _REG_TIMER_CONFIG = 0x03;
const _REG_INT_EN = 0x04;
const _REG_INT_STATUS = 0x05;
const _REG_SECONDS = 0x06;
const _REG_ALM1_SEC = 0x0D;
const _REG_ALM2_MIN = 0x11;
const _REG_TIMER_COUNT = 0x14;
const _REG_TIMER_INIT = 0x15;
const _REG_RAM = 0x16;
const _REG_PWR_MGMT = 0x56;
const _REG_TRICKLE = 0x57;
const _REG_CLOCK_SYNC = 0x58;
const _REG_REVID = 0x59;

const _CFG1_ECLK = 0x80;
const _CFG1_INTCN = 0x40;
const _CFG1_CLKSEL = 0x30;
const _CFG1_OSCONZ = 0x08;
const _CFG1_RS = 0x06;
const _CFG1_SWRSTN = 0x01;

const _CFG2_DATA_RETEN = 0x40;
const _CFG2_BREF = 0x30;
const _CFG2_I2C_TIMEOUT = 0x08;
const _CFG2_RD_RTC = 0x04;
const _CFG2_SET_RTC = 0x02;

const _POL_AIP = 0x40;
const _POL_EIP1 = 0x20;

const _TMR_TPAUSE = 0x20;
const _TMR_TE = 0x10;
const _TMR_TRPT = 0x04;

const _SOURCE_MASK = 0x37;
const _RAM_SIZE = 64;
const _SET_RTC_MS = 10;

const _SQW_RATES = { 1: 0x00, 4096: 0x02, 8192: 0x04, 32768: 0x06 };
const _TIMER_RATES = { 1024: 0x00, 256: 0x01, 64: 0x02, 16: 0x03 };
const _EXT_CLOCKS = { 1: 0x00, 50: 0x10, 60: 0x20, 32768: 0x30 };
const _THRESHOLDS = [[1.3, 0x00], [1.7, 0x10], [2.0, 0x20], [2.2, 0x30]];
const _TRICKLE = { 3: 0x08, 6: 0x0A, 11: 0x0B };
const _TRICKLE_DIODE = 0x04;

const _SYNC_EXT_1HZ = 0x00;
const _SYNC_EXT_FAST = 0x01;
const _SYNC_INTERNAL = 0x02;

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

function _isSet(v) {
    return v !== null && v !== undefined;
}

function _checkIndex(index) {
    if (index !== 1 && index !== 2) throw new RangeError('index must be 1 or 2');
}

function _checkSource(source) {
    if (!Number.isInteger(source) || source === 0 || (source & ~_SOURCE_MASK)) {
        throw new RangeError('source must be a combination of SOURCE_* constants');
    }
}

/**
 * MAX31341 low-current I²C real-time clock (Maxim / Analog Devices) — minimal interface.
 *
 * A BCD calendar clock (24-hour only, century bit, years 2000-2199) with two
 * alarms, an 8-bit countdown timer, 64 bytes of RAM, a square-wave output, an
 * external-clock input, an analog comparator / backup-battery input with
 * trickle charger and a 5 nA data-retention mode. Fixed I²C address 0x69.
 *
 * The chip powers up with its digital block in reset and the oscillator off;
 * `init()` checks the revision and starts it (without touching a clock that is
 * already running). `weekday` is 1=Monday..7=Sunday (the chip's Day register
 * has no fixed meaning).
 */
class MAX31341Minimal {
    /**
     * @param {import('../../connection/register_connection').RegisterConnection} connection - I²C register connection at address 0x69.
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

    /** Wait `ms` milliseconds (replaceable in tests). */
    async _delay(ms) {
        await new Promise((resolve) => setTimeout(resolve, ms));
    }

    /**
     * Check RevID_reg (upper nibble 0x1), leave reset and start the oscillator
     * if the chip is still in its power-up state (SWRSTN = 0 or OSCONZ = 1),
     * and keep Rd_RTC = 1. A running clock is never reset.
     * @returns {Promise<void>}
     * @throws {Error} If the revision does not match.
     */
    async init() {
        const revid = (await this._readReg(_REG_REVID)) >> 4;
        if (revid !== _REVID) throw new Error(`MAX31341 not found (REVID 0x${revid.toString(16)})`);
        const cfg1 = await this._readReg(_REG_CONFIG1);
        if (!(cfg1 & _CFG1_SWRSTN) || (cfg1 & _CFG1_OSCONZ)) {
            await this._writeReg(_REG_CONFIG1, (cfg1 | _CFG1_SWRSTN) & ~_CFG1_OSCONZ);
        }
        const cfg2 = await this._readReg(_REG_CONFIG2);
        if (!(cfg2 & _CFG2_RD_RTC)) await this._writeReg(_REG_CONFIG2, cfg2 | _CFG2_RD_RTC);
    }

    /**
     * Read the running clock in one burst (0x06-0x0C).
     * @returns {Promise<{year: number, month: number, day: number, weekday: number, hour: number, minute: number, second: number}>}
     *   `year` 2000-2199 (the century bit adds 100), `weekday` 1=Monday..7=Sunday.
     */
    async getDatetime() {
        const b = await this._conn.readReg(_REG_SECONDS, 7);
        return {
            year: 2000 + _bcdToInt(b[6]) + (b[5] & 0x80 ? 100 : 0),
            month: _bcdToInt(b[5] & 0x1F),
            day: _bcdToInt(b[4] & 0x3F),
            weekday: b[3] & 0x07,
            hour: _bcdToInt(b[2] & 0x3F),
            minute: _bcdToInt(b[1] & 0x7F),
            second: _bcdToInt(b[0] & 0x7F),
        };
    }

    /**
     * Write the time registers in one transaction and load them into the clock
     * by pulsing Set_RTC (1, wait 10 ms, 0). The new time runs one second later.
     * @param {number} year - 2000-2199.
     * @param {number} month - 1-12.
     * @param {number} day - 1-31.
     * @param {number} weekday - 1=Monday..7=Sunday.
     * @param {number} hour - 0-23.
     * @param {number} minute - 0-59.
     * @param {number} second - 0-59.
     * @returns {Promise<void>}
     * @throws {RangeError} If any field is out of range.
     */
    async setDatetime(year, month, day, weekday, hour, minute, second) {
        _check('year', year, 2000, 2199);
        _check('month', month, 1, 12);
        _check('day', day, 1, 31);
        _check('weekday', weekday, 1, 7);
        _check('hour', hour, 0, 23);
        _check('minute', minute, 0, 59);
        _check('second', second, 0, 59);
        await this._conn.writeReg(_REG_SECONDS, Buffer.from([
            _intToBcd(second), _intToBcd(minute), _intToBcd(hour), weekday, _intToBcd(day),
            (year >= 2100 ? 0x80 : 0x00) | _intToBcd(month), _intToBcd(year % 100)]));
        const cfg2 = (await this._readReg(_REG_CONFIG2)) & ~_CFG2_SET_RTC;
        await this._writeReg(_REG_CONFIG2, cfg2 | _CFG2_SET_RTC);
        await this._delay(_SET_RTC_MS);
        await this._writeReg(_REG_CONFIG2, cfg2);
    }
}

/**
 * MAX31341 full interface — extends Minimal with the oscillator flag and
 * control, both alarms, the countdown timer, square wave and external clock,
 * the comparator / power management / trickle charger, the D1 input, the bus
 * timeout, data retention, the RAM and the interrupt API.
 *
 * Int_status_reg clears all flags on a read; the driver keeps flags it has
 * read but not yet reported, so `oscillatorStopped()`, `alarmFlag()` and
 * `pollInterrupt()`/`clearFlags()` never lose a flag to one another.
 */
class MAX31341Full extends MAX31341Minimal {
    /**
     * @param {import('../../connection/register_connection').RegisterConnection} connection - I²C register connection at address 0x69.
     */
    constructor(connection) {
        super(connection);
        this._pending = 0;
        this._callback = null;
        this._edgeHandler = null;
        this._pollTimer = null;
    }

    async _readStatus() {
        this._pending |= await this._readReg(_REG_INT_STATUS);
        return this._pending;
    }

    async _takeFlag(mask) {
        const flag = ((await this._readStatus()) & mask) !== 0;
        this._pending &= ~mask;
        return flag;
    }

    /**
     * Report (and consume) the oscillator stop flag OSF.
     * @returns {Promise<boolean>} True if the oscillator stopped since the flag was last reported.
     */
    async oscillatorStopped() {
        return this._takeFlag(MAX31341Full.STATUS_OSC_STOP);
    }

    /**
     * Start the oscillator (OSCONZ = 0).
     * @returns {Promise<void>}
     */
    async startOscillator() {
        await this._updateReg(_REG_CONFIG1, _CFG1_OSCONZ, 0);
    }

    /**
     * Stop the oscillator (OSCONZ = 1); the clock stops counting.
     * @returns {Promise<void>}
     */
    async stopOscillator() {
        await this._updateReg(_REG_CONFIG1, 0, _CFG1_OSCONZ);
    }

    /**
     * Reset the digital block (SWRSTN 0 -> 1), keeping Config_reg1.
     * @returns {Promise<void>}
     */
    async softReset() {
        const cfg1 = await this._readReg(_REG_CONFIG1);
        await this._writeReg(_REG_CONFIG1, cfg1 & ~_CFG1_SWRSTN);
        await this._writeReg(_REG_CONFIG1, cfg1 | _CFG1_SWRSTN);
    }

    /**
     * Program alarm 1 or 2 and enable its flag/interrupt (A1IE/A2IE = 1).
     *
     * Fields left null/undefined are masked. Only the datasheet's rate-table
     * combinations are accepted: the given fields must be a contiguous run from
     * the lowest one (second for alarm 1, minute for alarm 2); no fields =
     * every second (alarm 1) / every minute (alarm 2).
     * @param {number} index - 1 or 2.
     * @param {{second?: number|null, minute?: number|null, hour?: number|null, day?: number|null, date?: number|null}} [fields]
     *   `day` = weekday 1-7 (DY_DT = 1), `date` = day of month 1-31; exclusive. Alarm 2 has no `second`.
     * @returns {Promise<void>}
     * @throws {RangeError} On a bad index, range or combination.
     */
    async setAlarm(index, fields = {}) {
        _checkIndex(index);
        const { second = null, minute = null, hour = null, day = null, date = null } = fields;
        if (index === 2 && _isSet(second)) throw new RangeError('alarm 2 has no seconds');
        if (_isSet(day) && _isSet(date)) throw new RangeError('give day or date, not both');
        if (_isSet(second)) _check('second', second, 0, 59);
        if (_isSet(minute)) _check('minute', minute, 0, 59);
        if (_isSet(hour)) _check('hour', hour, 0, 23);
        if (_isSet(day)) _check('day', day, 1, 7);
        if (_isSet(date)) _check('date', date, 1, 31);
        const daydate = _isSet(day) ? day : date;
        const values = index === 1 ? [second, minute, hour, daydate] : [minute, hour, daydate];
        let masked = false;
        for (const v of values) {
            if (!_isSet(v)) masked = true;
            else if (masked) throw new RangeError('unsupported alarm combination: fields must be given from the lowest up');
        }
        const regs = values.map((v, i) => {
            if (!_isSet(v)) return 0x80;
            if (i === values.length - 1) return (_isSet(day) ? 0x40 : 0x00) | _intToBcd(v);
            return _intToBcd(v);
        });
        await this._conn.writeReg(index === 1 ? _REG_ALM1_SEC : _REG_ALM2_MIN, Buffer.from(regs));
        await this._updateReg(_REG_INT_EN, 0, index === 1 ? MAX31341Full.SOURCE_ALARM1 : MAX31341Full.SOURCE_ALARM2);
    }

    /**
     * Decode the alarm registers.
     * @param {number} index - 1 or 2.
     * @returns {Promise<{second: number|null, minute: number|null, hour: number|null, day: number|null, date: number|null}>}
     *   Masked fields (and alarm 2's second) are null; only one of day/date is set.
     * @throws {RangeError} If index is not 1 or 2.
     */
    async getAlarm(index) {
        _checkIndex(index);
        const b = index === 1
            ? [...(await this._conn.readReg(_REG_ALM1_SEC, 4))]
            : [0x80, ...(await this._conn.readReg(_REG_ALM2_MIN, 3))];
        const field = (raw, mask) => (raw & 0x80 ? null : _bcdToInt(raw & mask));
        const dd = field(b[3], 0x3F);
        const dy = (b[3] & 0x40) !== 0;
        return {
            second: field(b[0], 0x7F),
            minute: field(b[1], 0x7F),
            hour: field(b[2], 0x3F),
            day: dy ? dd : null,
            date: dy ? null : dd,
        };
    }

    /**
     * Disable an alarm's interrupt and flag (A1IE/A2IE = 0).
     * @param {number} index - 1 or 2.
     * @returns {Promise<void>}
     * @throws {RangeError} If index is not 1 or 2.
     */
    async disableAlarm(index) {
        _checkIndex(index);
        await this._updateReg(_REG_INT_EN, index === 1 ? MAX31341Full.SOURCE_ALARM1 : MAX31341Full.SOURCE_ALARM2, 0);
    }

    /**
     * Report (and consume) an alarm flag A1F/A2F.
     * @param {number} index - 1 or 2.
     * @returns {Promise<boolean>} True if the alarm matched since the flag was last reported.
     * @throws {RangeError} If index is not 1 or 2.
     */
    async alarmFlag(index) {
        _checkIndex(index);
        return this._takeFlag(index === 1 ? MAX31341Full.SOURCE_ALARM1 : MAX31341Full.SOURCE_ALARM2);
    }

    /**
     * Read Int_status_reg (clearing it) and drop all kept flags.
     * @returns {Promise<number>} Every flag set since the flags were last reported (SOURCE_* / STATUS_* bits).
     */
    async clearFlags() {
        const status = await this._readStatus();
        this._pending = 0;
        return status;
    }

    /**
     * Output a square wave on INTB/CLKOUT, or switch it to interrupt output.
     * @param {number|null} frequencyHz - 1, 4096, 8192 or 32768 (INTCN = 0); null sets INTCN = 1.
     * @returns {Promise<void>}
     * @throws {RangeError} For any other frequency.
     */
    async setSquareWave(frequencyHz) {
        if (!_isSet(frequencyHz)) {
            await this._updateReg(_REG_CONFIG1, 0, _CFG1_INTCN);
            return;
        }
        if (!(frequencyHz in _SQW_RATES)) throw new RangeError('frequencyHz must be 1, 4096, 8192, 32768 or null');
        await this._updateReg(_REG_CONFIG1, _CFG1_INTCN | _CFG1_RS, _SQW_RATES[frequencyHz]);
    }

    /**
     * Synchronise to a reference on INTA/CLKIN, or use the crystal.
     * @param {number|null} frequency - 1, 50, 60 or 32768 Hz (ECLK = 1, CLKSEL, Clock_sync_reg = 00 for 1 Hz,
     *   01 otherwise); null returns to the internal oscillator (Clock_sync_reg = 10).
     * @returns {Promise<void>}
     * @throws {RangeError} For any other frequency.
     */
    async setExternalClock(frequency) {
        if (!_isSet(frequency)) {
            await this._updateReg(_REG_CONFIG1, _CFG1_ECLK, 0);
            await this._writeReg(_REG_CLOCK_SYNC, _SYNC_INTERNAL);
            return;
        }
        if (!(frequency in _EXT_CLOCKS)) throw new RangeError('frequency must be 1, 50, 60, 32768 or null');
        await this._writeReg(_REG_CLOCK_SYNC, frequency === 1 ? _SYNC_EXT_1HZ : _SYNC_EXT_FAST);
        await this._updateReg(_REG_CONFIG1, _CFG1_CLKSEL, _CFG1_ECLK | _EXT_CLOCKS[frequency]);
    }

    /**
     * Start the countdown: TIF is set after count / frequencyHz seconds. Resets
     * the timer (TE = 0), writes Timer_Init, then sets TFS/TRPT and TE = 1.
     * @param {number} count - 1-255.
     * @param {number} frequencyHz - 1024, 256, 64 or 16.
     * @param {boolean} [repeat=false] - Reload Timer_Init at zero and keep counting.
     * @returns {Promise<void>}
     * @throws {RangeError} If an argument is out of range.
     */
    async setTimer(count, frequencyHz, repeat = false) {
        _check('count', count, 1, 255);
        if (!(frequencyHz in _TIMER_RATES)) throw new RangeError('frequencyHz must be 1024, 256, 64 or 16');
        const cfg = _TIMER_RATES[frequencyHz] | (repeat ? _TMR_TRPT : 0);
        await this._writeReg(_REG_TIMER_CONFIG, cfg);
        await this._writeReg(_REG_TIMER_INIT, count);
        await this._writeReg(_REG_TIMER_CONFIG, cfg | _TMR_TE);
    }

    /**
     * Pause the running countdown (TPAUSE = 1).
     * @returns {Promise<void>}
     */
    async pauseTimer() {
        await this._updateReg(_REG_TIMER_CONFIG, 0, _TMR_TPAUSE);
    }

    /**
     * Resume a paused countdown (TPAUSE = 0).
     * @returns {Promise<void>}
     */
    async resumeTimer() {
        await this._updateReg(_REG_TIMER_CONFIG, _TMR_TPAUSE, 0);
    }

    /**
     * Stop and reset the countdown (TE = 0, TPAUSE = 0).
     * @returns {Promise<void>}
     */
    async stopTimer() {
        await this._updateReg(_REG_TIMER_CONFIG, _TMR_TE | _TMR_TPAUSE, 0);
    }

    /**
     * Read the current countdown value.
     * @returns {Promise<number>} Timer_Count, 0-255.
     */
    async readTimer() {
        return this._readReg(_REG_TIMER_COUNT);
    }

    /**
     * Use AIN as a threshold comparator (D_MODE = 00).
     * @param {number} thresholdV - 1.3, 1.7, 2.0 or 2.2 V (BREF).
     * @param {boolean} [rising=false] - Flag on a rising (true) or falling (false) crossing (AIP).
     * @returns {Promise<void>}
     * @throws {RangeError} For another threshold.
     */
    async setComparator(thresholdV, rising = false) {
        const match = _THRESHOLDS.find(([v]) => Math.abs(thresholdV - v) < 0.05);
        if (!match) throw new RangeError('thresholdV must be 1.3, 1.7, 2.0 or 2.2');
        await this._updateReg(_REG_PWR_MGMT, 0x03, 0x00);
        await this._updateReg(_REG_CONFIG2, _CFG2_BREF, match[1]);
        await this._updateReg(_REG_INT_POLARITY, _POL_AIP, rising ? _POL_AIP : 0);
    }

    /**
     * Use AIN as backup supply with power management (D_MODE = 01); the analog
     * flag then serves as the power-fail flag.
     * @param {boolean|null} [manualBackup=null] - null = automatic supply selection;
     *   true = run from AIN, false = run from VCC (manual, D_MAN_SEL = 1).
     * @returns {Promise<void>}
     */
    async setPowerManagement(manualBackup = null) {
        let value = 0x01;
        if (_isSet(manualBackup)) value |= 0x04 | (manualBackup ? 0x08 : 0x00);
        await this._writeReg(_REG_PWR_MGMT, value);
    }

    /**
     * Configure the trickle charger from VCC to AIN (power-management mode only).
     * Maximum current = (VCC - Vdiode - VAIN) / R.
     * @param {number|null} resistorKohm - 3, 6 or 11; null turns the charger off.
     * @param {boolean} [diode=false] - Add a series diode to the Schottky diode.
     * @returns {Promise<void>}
     * @throws {RangeError} For another resistor value.
     */
    async setTrickleCharger(resistorKohm, diode = false) {
        if (!_isSet(resistorKohm)) {
            await this._writeReg(_REG_TRICKLE, 0x00);
            return;
        }
        if (!(resistorKohm in _TRICKLE)) throw new RangeError('resistorKohm must be 3, 6, 11 or null');
        await this._writeReg(_REG_TRICKLE, _TRICKLE[resistorKohm] | (diode ? _TRICKLE_DIODE : 0));
    }

    /**
     * Select the D1 edge that sets EIF1 (EIP1).
     * @param {boolean} rising - true = rising edge, false = falling edge.
     * @returns {Promise<void>}
     */
    async setDigitalInterruptPolarity(rising) {
        await this._updateReg(_REG_INT_POLARITY, _POL_EIP1, rising ? _POL_EIP1 : 0);
    }

    /**
     * Enable or disable the I²C bus timeout (SCL low 25-35 ms resets the interface).
     * @param {boolean} enabled - true keeps the timeout (power-up default).
     * @returns {Promise<void>}
     */
    async setTimeout(enabled) {
        await this._updateReg(_REG_CONFIG2, _CFG2_I2C_TIMEOUT, enabled ? _CFG2_I2C_TIMEOUT : 0);
    }

    /**
     * Enter the 5 nA data-retention mode (DATA_RETEN = 1, then OSCONZ = 1).
     * RAM and registers are kept; the clock stops counting.
     * @returns {Promise<void>}
     */
    async enterDataRetention() {
        await this._updateReg(_REG_CONFIG2, 0, _CFG2_DATA_RETEN);
        await this._updateReg(_REG_CONFIG1, 0, _CFG1_OSCONZ);
    }

    /**
     * Leave data-retention mode (DATA_RETEN = 0, then OSCONZ = 0).
     * @returns {Promise<void>}
     */
    async exitDataRetention() {
        await this._updateReg(_REG_CONFIG2, _CFG2_DATA_RETEN, 0);
        await this._updateReg(_REG_CONFIG1, _CFG1_OSCONZ, 0);
    }

    /**
     * Read RAM bytes in one burst.
     * @param {number} address - 0-63.
     * @param {number} length - 1..64 - address.
     * @returns {Promise<Buffer>}
     * @throws {RangeError} If the range leaves the 64-byte RAM.
     */
    async readRam(address, length) {
        _check('address', address, 0, _RAM_SIZE - 1);
        _check('length', length, 1, _RAM_SIZE - address);
        return Buffer.from(await this._conn.readReg(_REG_RAM + address, length));
    }

    /**
     * Write RAM bytes in one transaction.
     * @param {number} address - 0-63.
     * @param {Buffer|number[]} data - 1..64 - address bytes.
     * @returns {Promise<void>}
     * @throws {RangeError} If the range leaves the 64-byte RAM.
     */
    async writeRam(address, data) {
        _check('address', address, 0, _RAM_SIZE - 1);
        _check('length', data.length, 1, _RAM_SIZE - address);
        await this._conn.writeReg(_REG_RAM + address, Buffer.from(data));
    }

    /**
     * Read the chip revision.
     * @returns {Promise<number>} REVID (RevID_reg bits 7:4), 0x1 for the MAX31341B/C.
     */
    async revision() {
        return (await this._readReg(_REG_REVID)) >> 4;
    }

    /**
     * Read (and thereby clear) Int_status_reg.
     * @returns {Promise<number>} Every flag set since the flags were last reported (SOURCE_* / STATUS_* bits).
     */
    async pollInterrupt() {
        return this.clearFlags();
    }

    /**
     * Enable interrupt sources (Int_en_reg) and set INTCN = 1.
     * @param {number} source - Bitwise OR of SOURCE_* constants.
     * @returns {Promise<void>}
     * @throws {RangeError} If empty or unknown bits are set.
     */
    async enableInterrupt(source) {
        _checkSource(source);
        await this._updateReg(_REG_INT_EN, 0, source);
        await this._updateReg(_REG_CONFIG1, 0, _CFG1_INTCN);
    }

    /**
     * Disable interrupt sources (clear their Int_en_reg bits).
     * @param {number} source - Bitwise OR of SOURCE_* constants.
     * @returns {Promise<void>}
     * @throws {RangeError} If empty or unknown bits are set.
     */
    async disableInterrupt(source) {
        _checkSource(source);
        await this._updateReg(_REG_INT_EN, source, 0);
    }

    /**
     * Subscribe to interrupts: falling edge on `connection.intPin` (INTA or
     * INTB) if present, otherwise a 5 ms polling timer.
     * @param {function(number): void} callback - Called with the Int_status_reg flags when any is set.
     * @returns {Promise<void>}
     */
    async onInterrupt(callback) {
        this._callback = callback;
        const dispatch = async () => {
            const status = await this.pollInterrupt();
            if (status && this._callback) this._callback(status);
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
MAX31341Minimal.I2C_ADDRESS = 0x69;
/** Interrupt source: alarm 1 match. */
MAX31341Full.SOURCE_ALARM1 = 0x01;
/** Interrupt source: alarm 2 match. */
MAX31341Full.SOURCE_ALARM2 = 0x02;
/** Interrupt source: countdown timer reached zero. */
MAX31341Full.SOURCE_TIMER = 0x04;
/** Interrupt source: edge on D1. */
MAX31341Full.SOURCE_DIGITAL = 0x10;
/** Interrupt source: AIN crossed the threshold (power-fail flag in power-management mode). */
MAX31341Full.SOURCE_ANALOG = 0x20;
/** Status bit 7 — external clock out of range. */
MAX31341Full.STATUS_LOSS_OF_SIGNAL = 0x80;
/** Status bit 6 — oscillator stopped. */
MAX31341Full.STATUS_OSC_STOP = 0x40;
/** Size of the RAM in bytes. */
MAX31341Full.RAM_SIZE = _RAM_SIZE;

module.exports = { MAX31341Minimal, MAX31341Full };
