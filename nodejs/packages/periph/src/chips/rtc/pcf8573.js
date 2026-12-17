'use strict';

const { guard } = require('../../background');

// Mode pointers: control nibble in bits 6:4, address nibble in bits 2:0.
const _MP_TIME             = 0x00; // execute address, time hours (auto-increments)
const _MP_TIME_DAYS        = 0x02; // execute address, time days
const _MP_ALARM            = 0x04; // execute address, alarm hours
const _MP_FLAGS            = 0x10; // read control/status flags
const _MP_RESET_PRESCALER  = 0x20;
const _MP_TIME_ADJUST      = 0x30;
const _MP_RESET_NODA       = 0x40;
const _MP_SET_NODA         = 0x50;
const _MP_RESET_COMP       = 0x60;

function _bcdToInt(b) {
    return ((b >> 4) & 0x0F) * 10 + (b & 0x0F);
}

function _intToBcd(v) {
    return (Math.floor(v / 10) << 4) | (v % 10);
}

function _check(name, value, low, high) {
    if (!Number.isInteger(value) || value < low || value > high) {
        throw new RangeError(`${name} must be ${low}-${high}`);
    }
}

function _encode(month, day, hour, minute) {
    _check('month', month, 1, 12);
    _check('day', day, 1, 31);
    _check('hour', hour, 0, 23);
    _check('minute', minute, 0, 59);
    return Buffer.from([_intToBcd(hour), _intToBcd(minute), _intToBcd(day), _intToBcd(month)]);
}

function _decode(raw) {
    return {
        month:  _bcdToInt(raw[3] & 0x1F),
        day:    _bcdToInt(raw[2] & 0x3F),
        hour:   _bcdToInt(raw[0] & 0x3F),
        minute: _bcdToInt(raw[1] & 0x7F),
    };
}

/**
 * PCF8573 clock/calendar with power-fail detector (NXP / Philips) — minimal
 * interface.
 *
 * BCD time counter with minutes, hours, days and months only (no seconds,
 * weekday or year register). Every transfer starts with a mode-pointer byte
 * `0 C2 C1 C0 0 B2 B1 B0`, passed as the register argument; only control
 * 000 (execute address) takes data bytes. No bus access at construction or
 * in `init()`. I²C address 0x68-0x6B (A1, A0).
 */
class PCF8573Minimal {
    /**
     * @param {import('../../connection/register_connection').RegisterConnection} connection - I²C register connection at 0x68-0x6B.
     */
    constructor(connection) {
        this._conn = connection;
    }

    async _command(modePointer) {
        await this._conn.writeReg(modePointer, Buffer.alloc(0));
    }

    /**
     * Initialise the driver. The PCF8573 needs no configuration, so this does
     * no bus access; it exists for API symmetry.
     * @returns {Promise<void>}
     */
    async init() {}

    /**
     * Read the time counter (mode pointer 0x00, one 4-byte read).
     * @returns {Promise<{month: number, day: number, hour: number, minute: number}>} `hour` is 0-23.
     */
    async getTime() {
        return _decode(await this._conn.readReg(_MP_TIME, 4));
    }

    /**
     * Write the time counter (execute address 0x00, also clears POWF) and
     * reset the prescaler (0x20) so the seconds restart at 0.
     * @param {number} month  - 1-12.
     * @param {number} day    - 1-31.
     * @param {number} hour   - 0-23.
     * @param {number} minute - 0-59.
     * @returns {Promise<void>}
     * @throws {RangeError} If a value is out of range.
     */
    async setTime(month, day, hour, minute) {
        await this._conn.writeReg(_MP_TIME, _encode(month, day, hour, minute));
        await this._command(_MP_RESET_PRESCALER);
    }
}

/**
 * PCF8573 full interface — extends Minimal with the power-fail flag, the
 * flags byte, the alarm register, NODA, the COMP flag, time adjust,
 * prescaler reset, the leap-day write and the interrupt API.
 *
 * The COMP output is high while the COMP flag is set.
 */
class PCF8573Full extends PCF8573Minimal {
    constructor(connection) {
        super(connection);
        this._callback = null;
        this._edgeHandler = null;
        this._pollTimer = null;
        this._intPin = null;
    }

    async _readFlagsByte() {
        return (await this._conn.readReg(_MP_FLAGS, 1))[0];
    }

    /**
     * Read the power-fail flag POWF.
     * @returns {Promise<boolean>} True after a power failure (the counters are then undefined).
     */
    async powerFailed() {
        return ((await this._readFlagsByte()) & PCF8573Full.FLAG_POWF) !== 0;
    }

    /**
     * Clear POWF by rewriting the current time counter unchanged.
     * @returns {Promise<void>}
     */
    async clearPowerFailed() {
        const raw = await this._conn.readReg(_MP_TIME, 4);
        await this._conn.writeReg(_MP_TIME, Buffer.from(raw));
    }

    /**
     * Read and decode the flags byte (mode pointer 0x10).
     * @returns {Promise<{noda: boolean, comp: boolean, powf: boolean, secLevel: boolean, minLevel: boolean}>}
     */
    async readFlags() {
        const f = await this._readFlagsByte();
        return {
            noda: (f & PCF8573Full.FLAG_NODA) !== 0,
            comp: (f & PCF8573Full.FLAG_COMP) !== 0,
            powf: (f & PCF8573Full.FLAG_POWF) !== 0,
            secLevel: (f & PCF8573Full.FLAG_SEC) !== 0,
            minLevel: (f & PCF8573Full.FLAG_MIN) !== 0,
        };
    }

    /**
     * Write the alarm register (0x04-0x07, auto-increment).
     * @param {number} month  - 1-12.
     * @param {number} day    - 1-31.
     * @param {number} hour   - 0-23.
     * @param {number} minute - 0-59.
     * @returns {Promise<void>}
     * @throws {RangeError} If a value is out of range.
     */
    async setAlarm(month, day, hour, minute) {
        await this._conn.writeReg(_MP_ALARM, _encode(month, day, hour, minute));
    }

    /**
     * Read the alarm register.
     * @returns {Promise<{month: number, day: number, hour: number, minute: number}>}
     */
    async getAlarm() {
        return _decode(await this._conn.readReg(_MP_ALARM, 4));
    }

    /**
     * Select whether the alarm compares the date (NODA).
     * @param {boolean} compareDate - True resets NODA (0x40: month, day, hour and minute compared);
     *   false sets NODA (0x50: hours and minutes only, every day).
     * @returns {Promise<void>}
     */
    async setCompareDate(compareDate) {
        await this._command(compareDate ? _MP_RESET_NODA : _MP_SET_NODA);
    }

    /**
     * Read the alarm flag COMP.
     * @returns {Promise<boolean>} True if the alarm has matched since the flag was cleared.
     */
    async alarmFlag() {
        return ((await this._readFlagsByte()) & PCF8573Full.FLAG_COMP) !== 0;
    }

    /**
     * Clear COMP (control 0x60); the COMP output goes low.
     * @returns {Promise<void>}
     */
    async clearAlarmFlag() {
        await this._command(_MP_RESET_COMP);
    }

    /**
     * Round the time to the nearest minute (control 0x30): seconds below 30
     * are reset without a carry, 30 or more carry into the minutes.
     * @returns {Promise<void>}
     */
    async adjustTime() {
        await this._command(_MP_TIME_ADJUST);
    }

    /**
     * Restart the seconds count from 0 without a minute carry (control 0x20).
     * @returns {Promise<void>}
     */
    async resetPrescaler() {
        await this._command(_MP_RESET_PRESCALER);
    }

    /**
     * Write only the days counter (execute address 0x02), e.g. to insert
     * 29 February in a leap year.
     * @param {number} day - 1-31.
     * @returns {Promise<void>}
     * @throws {RangeError} If `day` is outside 1-31.
     */
    async setDay(day) {
        _check('day', day, 1, 31);
        await this._conn.writeReg(_MP_TIME_DAYS, Buffer.from([_intToBcd(day)]));
    }

    // -- Interrupt API ----------------------------------------------------

    async _pollFlags() {
        const flags = await this._readFlagsByte();
        if (!(flags & PCF8573Full.FLAG_COMP)) return 0;
        await this._command(_MP_RESET_COMP);
        return flags;
    }

    /**
     * Read the flags; if COMP is set, clear it.
     * @returns {Promise<boolean>} True if the alarm had matched.
     */
    async pollInterrupt() {
        return (await this._pollFlags()) !== 0;
    }

    /**
     * Subscribe to alarm events. Uses the COMP output (rising edge) through
     * `intPin` or `connection.intPin` when wired; falls back to a 1 s
     * polling loop otherwise.
     * @param {function(number): void} callback - Called with the flags byte read when COMP was set.
     * @param {?object} [intPin=null] - InputPin overriding `connection.intPin`.
     * @returns {Promise<void>}
     */
    async onInterrupt(callback, intPin = null) {
        this._callback = callback;
        const dispatch = async () => {
            const flags = await this._pollFlags();
            if (flags && this._callback) this._callback(flags);
        };
        this._intPin = intPin || this._conn.intPin || null;
        if (this._intPin) {
            this._edgeHandler = guard(this, dispatch);
            await this._intPin.onEdge(this._edgeHandler, 'rising');
        } else {
            this._pollTimer = setInterval(guard(this, dispatch), 1000);
        }
    }

    /**
     * Unsubscribe from alarm events.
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

/** Flags byte bit — power failure (latched). */
PCF8573Full.FLAG_POWF = 0x01;
/** Flags byte bit — alarm matched (COMP, latched). */
PCF8573Full.FLAG_COMP = 0x02;
/** Flags byte bit — alarm compares hours and minutes only (NODA). */
PCF8573Full.FLAG_NODA = 0x04;
/** Flags byte bit — level of the SEC output. */
PCF8573Full.FLAG_SEC = 0x08;
/** Flags byte bit — level of the MIN output. */
PCF8573Full.FLAG_MIN = 0x10;

/** Default 7-bit I²C address (A1 = A0 = 0); 0x68-0x6B selectable. */
PCF8573Minimal.I2C_ADDRESS = 0x68;

module.exports = { PCF8573Minimal, PCF8573Full };
