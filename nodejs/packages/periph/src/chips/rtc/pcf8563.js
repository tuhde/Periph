'use strict';

const { guard } = require('../../background');

const _REG_CONTROL_STATUS_1 = 0x00;
const _REG_CONTROL_STATUS_2 = 0x01;
const _REG_VL_SECONDS       = 0x02;
const _REG_CENTURY_MONTHS   = 0x07;
const _REG_MINUTE_ALARM     = 0x09;
const _REG_CLKOUT_CONTROL   = 0x0D;
const _REG_TIMER_CONTROL    = 0x0E;
const _REG_TIMER            = 0x0F;

// Control_status_1 (0x00) bits.
const _CS1_STOP  = 0x20;
const _CS1_TESTC = 0x08;

// Control_status_2 (0x01) bits; bits 7:5 must be written 0.
const _CS2_TI_TP  = 0x10;
const _CS2_AF     = 0x08;
const _CS2_TF     = 0x04;
const _CS2_AIE    = 0x02;
const _CS2_TIE    = 0x01;
const _CS2_FLAGS  = 0x0C; // AF|TF: write 0 clears, 1 keeps
const _CS2_CONFIG = 0x13; // TI_TP|AIE|TIE

const _VL        = 0x80;
const _CENTURY   = 0x80;
const _ALARM_AE  = 0x80;
const _CLKOUT_FE = 0x80;
const _TIMER_TE  = 0x80;
const _TIMER_TD_1_60HZ = 0x03;

const _SOURCE_CLOCKS = { '4096hz': 0x00, '64hz': 0x01, '1hz': 0x02, '1_60hz': 0x03 };

const _CLKOUT_FD = { 32768: 0x00, 1024: 0x01, 32: 0x02, 1: 0x03 };

function _bcdToInt(b) {
    return ((b >> 4) & 0x0F) * 10 + (b & 0x0F);
}

function _intToBcd(v) {
    return (Math.floor(v / 10) << 4) | (v % 10);
}

/**
 * PCF8563 real-time clock/calendar (NXP) — minimal interface.
 *
 * Reads/writes the BCD calendar clock (24-hour, 2000-2099) with no
 * configuration beyond the connection. `init()` reads the two control
 * registers as a bus check and writes nothing. Fixed I²C address 0x51.
 * The time registers are frozen during an access, so the driver always
 * transfers 0x02-0x08 as one burst (must finish within 1 s). There is no
 * battery switch-over circuit.
 *
 * `weekday` is 0=Sunday..6=Saturday; the chip does not derive it from the
 * date — the host sets it.
 */
class PCF8563Minimal {
    /**
     * @param {import('../../connection/register_connection').RegisterConnection} connection - I²C or SMBus register connection at address 0x51.
     */
    constructor(connection) {
        this._conn = connection;
    }

    async _writeReg(reg, value) {
        await this._conn.writeReg(reg & 0xFF, value & 0xFF);
    }

    async _readReg(reg) {
        return (await this._conn.readReg(reg & 0xFF, 1))[0];
    }

    async _readRegs(reg, n) {
        return this._conn.readReg(reg & 0xFF, n);
    }

    /**
     * Confirm the device answers on the bus (reads Control_status_1/2 — the
     * PCF8563 has no identity register). Writes nothing.
     * @returns {Promise<void>}
     */
    async init() {
        await this._readRegs(_REG_CONTROL_STATUS_1, 2);
    }

    /**
     * Read the calendar clock (one 7-byte burst from 0x02).
     * @returns {Promise<{year: number, month: number, day: number, weekday: number, hour: number, minute: number, second: number}>}
     *   `year` is 2000-2099 (century bit ignored), `hour` is 0-23, `weekday` is 0=Sunday..6=Saturday.
     */
    async getDatetime() {
        const raw = await this._readRegs(_REG_VL_SECONDS, 7);
        return {
            year:    2000 + _bcdToInt(raw[6]),
            month:   _bcdToInt(raw[5] & 0x1F),
            day:     _bcdToInt(raw[3] & 0x3F),
            weekday: raw[4] & 0x07,
            hour:    _bcdToInt(raw[2] & 0x3F),
            minute:  _bcdToInt(raw[1] & 0x7F),
            second:  _bcdToInt(raw[0] & 0x7F),
        };
    }

    /**
     * Set the calendar clock in one transaction (0x02-0x08). The seconds
     * register is written with VL=0 (clock integrity guaranteed) and the
     * century bit C=0.
     * @param {number} year    - 2000-2099 (a RangeError is thrown otherwise).
     * @param {number} month   - 1-12.
     * @param {number} day     - 1-31.
     * @param {number} weekday - 0=Sunday..6=Saturday.
     * @param {number} hour    - 0-23.
     * @param {number} minute  - 0-59.
     * @param {number} second  - 0-59.
     * @returns {Promise<void>}
     */
    async setDatetime(year, month, day, weekday, hour, minute, second) {
        if (year < 2000 || year > 2099) throw new RangeError('year must be 2000-2099');
        await this._conn.writeReg(_REG_VL_SECONDS, Buffer.from([
            _intToBcd(second) & 0x7F, // VL = 0
            _intToBcd(minute) & 0x7F,
            _intToBcd(hour) & 0x3F,
            _intToBcd(day) & 0x3F,
            weekday & 0x07,
            _intToBcd(month) & 0x1F,  // C = 0
            _intToBcd(year - 2000),
        ]));
    }
}

/**
 * PCF8563 full interface — extends Minimal with the voltage-low flag, clock
 * stop/start, the minute/hour/day/weekday alarm, the countdown timer,
 * programmable CLKOUT, the century bit, the alarm/timer flags and the
 * interrupt API.
 *
 * The INT pin is open-drain and active-low; CLKOUT is a separate pin.
 */
class PCF8563Full extends PCF8563Minimal {
    constructor(connection) {
        super(connection);
        this._callback = null;
        this._edgeHandler = null;
        this._pollTimer = null;
    }

    async _updateControl2(clearMask, setBits, clearFlags = 0) {
        // AF and TF are written 1 (unchanged) unless listed in clearFlags.
        const reg = (await this._readReg(_REG_CONTROL_STATUS_2)) & _CS2_CONFIG;
        const value = (reg & ~clearMask) | setBits;
        await this._writeReg(_REG_CONTROL_STATUS_2, value | (_CS2_FLAGS & ~clearFlags));
    }

    async _updateControl1(clearMask, setBits) {
        // Keep STOP and TESTC; TEST1 and the N bits are written 0.
        const reg = (await this._readReg(_REG_CONTROL_STATUS_1)) & (_CS1_STOP | _CS1_TESTC);
        await this._writeReg(_REG_CONTROL_STATUS_1, (reg & ~clearMask) | setBits);
    }

    /**
     * Read the voltage-low flag (VL, bit 7 of VL_seconds).
     * @returns {Promise<boolean>} True if clock integrity is guaranteed (VL=0);
     *   false after power-up, a brown-out or an oscillator stop.
     */
    async clockValid() {
        return ((await this._readReg(_REG_VL_SECONDS)) & _VL) === 0;
    }

    /**
     * Clear VL without changing the time (the seconds value is rewritten unchanged).
     * @returns {Promise<void>}
     */
    async clearVl() {
        const sec = await this._readReg(_REG_VL_SECONDS);
        await this._writeReg(_REG_VL_SECONDS, sec & 0x7F);
    }

    /**
     * Stop the RTC divider chain (STOP=1); CLKOUT at 32.768 kHz stays available.
     * @returns {Promise<void>}
     */
    async stop() {
        await this._updateControl1(0, _CS1_STOP);
    }

    /**
     * Release the RTC divider chain (STOP=0); the first increment follows
     * within one 8.192 kHz cycle.
     * @returns {Promise<void>}
     */
    async start() {
        await this._updateControl1(_CS1_STOP, 0);
    }

    /**
     * Write the alarm registers (0x09-0x0C) and clear AF. A field left
     * `null` is disabled (AE_x=1); a value enables it (AE_x=0). The alarm
     * fires when every enabled field matches (minute resolution).
     * @param {object} [fields]
     * @param {?number} [fields.minute=null]  - 0-59.
     * @param {?number} [fields.hour=null]    - 0-23.
     * @param {?number} [fields.day=null]     - Day of month, 1-31.
     * @param {?number} [fields.weekday=null] - 0=Sunday..6=Saturday.
     * @returns {Promise<void>}
     */
    async setAlarm({ minute = null, hour = null, day = null, weekday = null } = {}) {
        await this._conn.writeReg(_REG_MINUTE_ALARM, Buffer.from([
            minute === null ? _ALARM_AE : _intToBcd(minute) & 0x7F,
            hour === null ? _ALARM_AE : _intToBcd(hour) & 0x3F,
            day === null ? _ALARM_AE : _intToBcd(day) & 0x3F,
            weekday === null ? _ALARM_AE : weekday & 0x07,
        ]));
        await this._updateControl2(0, 0, _CS2_AF);
    }

    /**
     * Decode the alarm registers (0x09-0x0C).
     * @returns {Promise<{minute: ?number, hour: ?number, day: ?number, weekday: ?number}>}
     *   `null` for disabled fields (AE_x=1).
     */
    async getAlarm() {
        const b = await this._readRegs(_REG_MINUTE_ALARM, 4);
        return {
            minute:  b[0] & 0x80 ? null : _bcdToInt(b[0] & 0x7F),
            hour:    b[1] & 0x80 ? null : _bcdToInt(b[1] & 0x3F),
            day:     b[2] & 0x80 ? null : _bcdToInt(b[2] & 0x3F),
            weekday: b[3] & 0x80 ? null : b[3] & 0x07,
        };
    }

    /**
     * Disable all four alarm fields (AE_x=1) and the alarm interrupt (AIE=0).
     * @returns {Promise<void>}
     */
    async disableAlarm() {
        await this._conn.writeReg(_REG_MINUTE_ALARM, Buffer.from([_ALARM_AE, _ALARM_AE, _ALARM_AE, _ALARM_AE]));
        await this._updateControl2(_CS2_AIE, 0);
    }

    /**
     * Configure and start the countdown timer: stops it, loads the value,
     * then sets the source clock and TE. TF is set at the end of every
     * period (value / source clock). Does not set TIE — call
     * `enableInterrupt(SOURCE_TIMER)` to route it to INT.
     * @param {number} value - Countdown value, 1-255.
     * @param {string} source - '4096hz', '64hz', '1hz' or '1_60hz'.
     * @param {boolean} [pulsed=false] - INT pulses per period (TI_TP=1) instead of following TF.
     * @returns {Promise<void>}
     * @throws {RangeError} If value or source is out of range.
     */
    async configureTimer(value, source, pulsed = false) {
        if (!Number.isInteger(value) || value < 1 || value > 255) throw new RangeError('value must be 1-255');
        if (!(source in _SOURCE_CLOCKS)) throw new RangeError('source must be 4096hz, 64hz, 1hz or 1_60hz');
        const td = _SOURCE_CLOCKS[source];
        await this._writeReg(_REG_TIMER_CONTROL, td);
        await this._writeReg(_REG_TIMER, value);
        await this._updateControl2(_CS2_TI_TP, pulsed ? _CS2_TI_TP : 0);
        await this._writeReg(_REG_TIMER_CONTROL, _TIMER_TE | td);
    }

    /**
     * Stop the timer (TE=0) and select the 1/60 Hz source for power saving.
     * @returns {Promise<void>}
     */
    async disableTimer() {
        await this._writeReg(_REG_TIMER_CONTROL, _TIMER_TD_1_60HZ);
    }

    /**
     * Read the live countdown value; reads until two consecutive reads
     * agree, since the counter cannot be frozen.
     * @returns {Promise<number>} 0-255.
     */
    async readTimer() {
        let prev = await this._readReg(_REG_TIMER);
        for (;;) {
            const cur = await this._readReg(_REG_TIMER);
            if (cur === prev) return cur;
            prev = cur;
        }
    }

    /**
     * Drive CLKOUT at the given frequency, or disable it.
     * @param {?number} frequencyHz - 32768, 1024, 32 or 1, or `null` to disable (high impedance).
     * @returns {Promise<void>}
     * @throws {RangeError} If the frequency is not supported.
     */
    async setClockOutput(frequencyHz) {
        if (frequencyHz === null || frequencyHz === undefined) {
            await this._writeReg(_REG_CLKOUT_CONTROL, 0x00);
            return;
        }
        if (!(frequencyHz in _CLKOUT_FD)) throw new RangeError('frequencyHz must be 32768, 1024, 32, 1 or null');
        await this._writeReg(_REG_CLKOUT_CONTROL, _CLKOUT_FE | _CLKOUT_FD[frequencyHz]);
    }

    /**
     * Write the century bit C (bit 7 of Century_months); the chip toggles
     * it at the 99 → 00 rollover.
     * @param {number} value - 0 or 1.
     * @returns {Promise<void>}
     */
    async setCentury(value) {
        const reg = (await this._readReg(_REG_CENTURY_MONTHS)) & 0x1F;
        await this._writeReg(_REG_CENTURY_MONTHS, reg | (value ? _CENTURY : 0));
    }

    /**
     * Read the alarm flag AF.
     * @returns {Promise<boolean>}
     */
    async alarmFlag() {
        return ((await this._readReg(_REG_CONTROL_STATUS_2)) & _CS2_AF) !== 0;
    }

    /**
     * Read the timer flag TF.
     * @returns {Promise<boolean>}
     */
    async timerFlag() {
        return ((await this._readReg(_REG_CONTROL_STATUS_2)) & _CS2_TF) !== 0;
    }

    /**
     * Clear AF (written 0; TF is written 1 and stays unchanged).
     * @returns {Promise<void>}
     */
    async clearAlarmFlag() {
        await this._updateControl2(0, 0, _CS2_AF);
    }

    /**
     * Clear TF (written 0; AF is written 1 and stays unchanged).
     * @returns {Promise<void>}
     */
    async clearTimerFlag() {
        await this._updateControl2(0, 0, _CS2_TF);
    }

    // -- Interrupt API ----------------------------------------------------

    /**
     * Read Control_status_2, clear the reported AF/TF flags (TI_TP, AIE and
     * TIE preserved) and return them. Only the flags seen set are written 0.
     * @returns {Promise<number>} `SOURCE_ALARM` and/or `SOURCE_TIMER` (0 if none).
     */
    async pollInterrupt() {
        const reg = await this._readReg(_REG_CONTROL_STATUS_2);
        const flags = reg & _CS2_FLAGS;
        if (flags) {
            await this._writeReg(_REG_CONTROL_STATUS_2, (reg & _CS2_CONFIG) | (_CS2_FLAGS & ~flags));
        }
        return flags;
    }

    _enableBits(source) {
        return (source & PCF8563Full.SOURCE_ALARM ? _CS2_AIE : 0)
            | (source & PCF8563Full.SOURCE_TIMER ? _CS2_TIE : 0);
    }

    /**
     * Enable one or more interrupt sources (AIE / TIE).
     * @param {number} source - Bitwise OR of `PCF8563Full.SOURCE_ALARM` / `SOURCE_TIMER`.
     * @returns {Promise<void>}
     */
    async enableInterrupt(source) {
        await this._updateControl2(0, this._enableBits(source));
    }

    /**
     * Disable one or more interrupt sources (AIE / TIE).
     * @param {number} source - Bitwise OR of `PCF8563Full.SOURCE_ALARM` / `SOURCE_TIMER`.
     * @returns {Promise<void>}
     */
    async disableInterrupt(source) {
        await this._updateControl2(this._enableBits(source), 0);
    }

    /**
     * Subscribe to interrupts. Uses the INT pin (falling edge) through
     * `intPin` or `connection.intPin` when wired; falls back to a 1 s
     * polling loop otherwise.
     * @param {function(number): void} callback - Called with the AF/TF bitmask (SOURCE_ALARM / SOURCE_TIMER).
     * @param {?object} [intPin=null] - InputPin overriding `connection.intPin`.
     * @returns {Promise<void>}
     */
    async onInterrupt(callback, intPin = null) {
        this._callback = callback;
        const dispatch = async () => {
            const flags = await this.pollInterrupt();
            if (flags && this._callback) this._callback(flags);
        };
        this._intPin = intPin || this._conn.intPin || null;
        if (this._intPin) {
            this._edgeHandler = guard(this, dispatch);
            await this._intPin.onEdge(this._edgeHandler, 'falling');
        } else {
            this._pollTimer = setInterval(guard(this, dispatch), 1000);
        }
    }

    /**
     * Unsubscribe from interrupts.
     * @returns {Promise<void>}
     */
    async offInterrupt() {
        if (this._intPin && this._edgeHandler) {
            await this._intPin.offEdge(this._edgeHandler);
            this._edgeHandler = null;
        }
        this._intPin = null;
        if (this._pollTimer) {
            clearInterval(this._pollTimer);
            this._pollTimer = null;
        }
        this._callback = null;
    }
}

/** Alarm matched (AF). */
PCF8563Full.SOURCE_ALARM = 0x08;
/** Countdown timer period ended (TF). */
PCF8563Full.SOURCE_TIMER = 0x04;

/** Fixed 7-bit I²C address. */
PCF8563Minimal.I2C_ADDRESS = 0x51;

module.exports = { PCF8563Minimal, PCF8563Full };
