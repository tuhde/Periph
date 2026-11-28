'use strict';

const _REG_SECONDS    = 0x00;
const _REG_MINUTES    = 0x01;
const _REG_CENT_HOURS = 0x02;
const _REG_CAL_CFG1   = 0x07;
const _REG_TCH2       = 0x08;
const _REG_CFG2       = 0x09;
const _REG_SF_KEY1    = 0x20;
const _REG_SF_KEY2    = 0x21;
const _REG_SFR        = 0x22;

const _SF_KEY1 = 0x5E;
const _SF_KEY2 = 0xC7;

const _SECONDS_STOP  = 0x80;
const _MINUTES_OF    = 0x80;
const _HOURS_CENT_EN = 0x80;
const _HOURS_CENT    = 0x40;

const _CFG1_OUT = 0x80;
const _CFG1_FT  = 0x40;
const _CFG1_S   = 0x20;
const _CFG1_CAL = 0x1F;

const _TCH2_SWITCH   = 0x20;
const _CFG2_TCFE     = 0x40;
const _CFG2_MASK     = 0x4F; // TCFE | TCHE[3:0]
const _TCHE_ACTIVE   = 0x05;
const _TCHE_INACTIVE = 0x0A;

const _SFR_FTF = 0x01;

// ppm per CAL step: S = 0 slows the RTC (+), S = 1 speeds it up (-).
const _PPM_PER_STEP_SLOW = 1e6 / 491520;
const _PPM_PER_STEP_FAST = 1e6 / 245760;

/** Lowest accepted setCalibration() value in ppm (reachable -126.1 plus rounding margin). */
const CALIBRATION_MIN_PPM = -126.5;
/** Highest accepted setCalibration() value in ppm (reachable +63.1 plus rounding margin). */
const CALIBRATION_MAX_PPM = 63.5;

/** Fixed 7-bit I²C address. */
const I2C_ADDRESS = 0x68;

function _bcdToInt(b) {
    return ((b >> 4) & 0x0F) * 10 + (b & 0x0F);
}

function _intToBcd(v) {
    return (Math.floor(v / 10) << 4) | (v % 10);
}

/**
 * Convert a CAL_CFG1 register value into the calibration adjustment.
 * @param {number} calCfg1 - CAL_CFG1 byte (only S and CAL are used).
 * @returns {number} Adjustment in ppm (positive slows the RTC, negative speeds it up).
 */
function calibrationToPpm(calCfg1) {
    const cal = calCfg1 & _CFG1_CAL;
    return (calCfg1 & _CFG1_S) ? -cal * _PPM_PER_STEP_FAST : cal * _PPM_PER_STEP_SLOW;
}

/**
 * Pick the S bit and CAL step for the nearest achievable adjustment.
 * @param {number} ppm - Requested adjustment, -126.5..+63.5 (positive slows the RTC).
 * @returns {number} S and CAL bits (`S << 5 | CAL`) for CAL_CFG1.
 * @throws {RangeError} If ppm is outside the accepted range.
 */
function ppmToCalibration(ppm) {
    if (!(ppm >= CALIBRATION_MIN_PPM && ppm <= CALIBRATION_MAX_PPM)) {
        throw new RangeError('ppm must be -126.5..+63.5');
    }
    if (ppm >= 0) return Math.min(Math.floor(ppm / _PPM_PER_STEP_SLOW + 0.5), 31);
    const cal = Math.min(Math.floor(-ppm / _PPM_PER_STEP_FAST + 0.5), 31);
    return cal ? (_CFG1_S | cal) : 0;
}

/**
 * BQ32000 real-time clock with trickle charger and backup switchover (Texas Instruments) —
 * minimal interface.
 *
 * Calendar clock (seconds..year, BCD, 24-hour only) for a 32.768 kHz crystal. `init()` reads the
 * seven clock registers once to confirm the chip answers and writes nothing. Fixed I²C address
 * 0x68 (shared with the DS3231, PCF8523 and others — there is no identity register).
 *
 * `weekday` is 0=Sunday..6=Saturday (the chip stores 1..7). Registers 0x00-0x09 cannot be
 * accessed while the chip runs from VBACK; reads then reject with the bus error.
 */
class BQ32000Minimal {
    /**
     * @param {import('../../connection/register_connection').RegisterConnection} connection - I²C register connection at address 0x68.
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

    async _update(reg, clearMask, setBits) {
        const value = await this._readReg(reg);
        await this._writeReg(reg, (value & ~clearMask & 0xFF) | setBits);
    }

    /**
     * Confirm the device answers by reading the clock registers (no writes — the BQ32000 has
     * no identity register).
     * @returns {Promise<void>}
     */
    async init() {
        await this._conn.readReg(_REG_SECONDS, 7);
    }

    /**
     * Read the calendar clock (one 7-byte burst from 0x00). The registers are returned as read
     * (century bit ignored); check `oscillatorFailed()` (Full) to know whether the time is valid.
     * @returns {Promise<{year: number, month: number, day: number, weekday: number, hour: number, minute: number, second: number}>}
     *   `year` is 2000-2099, `hour` is 0-23, `weekday` is 0=Sunday..6=Saturday.
     */
    async getDatetime() {
        const raw = await this._conn.readReg(_REG_SECONDS, 7);
        return {
            year:    2000 + _bcdToInt(raw[6]),
            month:   _bcdToInt(raw[5] & 0x1F),
            day:     _bcdToInt(raw[4] & 0x3F),
            weekday: ((raw[3] & 0x07) + 6) % 7,
            hour:    _bcdToInt(raw[2] & 0x3F),
            minute:  _bcdToInt(raw[1] & 0x7F),
            second:  _bcdToInt(raw[0] & 0x7F),
        };
    }

    /**
     * Write the calendar clock in one 7-byte transaction starting at 0x00, with STOP = 0,
     * OF = 0 (clears the oscillator-fail flag) and CENT_EN = CENT = 0 (century tracking off).
     * @param {number} year    - 2000-2099.
     * @param {number} month   - 1-12.
     * @param {number} day     - 1-31.
     * @param {number} weekday - 0=Sunday..6=Saturday (stored as 1-7).
     * @param {number} hour    - 0-23.
     * @param {number} minute  - 0-59.
     * @param {number} second  - 0-59.
     * @returns {Promise<void>}
     * @throws {RangeError} If year is outside 2000-2099 or weekday outside 0-6.
     */
    async setDatetime(year, month, day, weekday, hour, minute, second) {
        if (year < 2000 || year > 2099) throw new RangeError('year must be 2000-2099');
        if (weekday < 0 || weekday > 6) throw new RangeError('weekday must be 0-6');
        await this._conn.writeReg(_REG_SECONDS, Buffer.from([
            _intToBcd(second) & 0x7F,
            _intToBcd(minute) & 0x7F,
            _intToBcd(hour) & 0x3F,
            weekday + 1,
            _intToBcd(day) & 0x3F,
            _intToBcd(month) & 0x1F,
            _intToBcd(year - 2000),
        ]));
    }
}

/**
 * BQ32000 full interface — extends Minimal with the oscillator-fail flag, oscillator
 * stop/start, the century bits, ppm calibration, the IRQ level and calibration test signal,
 * the trickle charger and raw register access.
 *
 * IRQ is an open-drain output, not an interrupt: the chip has no alarms or timers. Its pull-up
 * must go to VCC.
 */
class BQ32000Full extends BQ32000Minimal {
    /**
     * Read the oscillator-fail flag (MINUTES.OF).
     * @returns {Promise<boolean>} True after the first power-up or an oscillator interruption —
     *   the time is invalid until `setDatetime()` or `clearOscillatorFail()`.
     */
    async oscillatorFailed() {
        return ((await this._readReg(_REG_MINUTES)) & _MINUTES_OF) !== 0;
    }

    /** Clear OF (read-modify-write of MINUTES, keeping the minutes value). @returns {Promise<void>} */
    async clearOscillatorFail() {
        await this._update(_REG_MINUTES, _MINUTES_OF, 0);
    }

    /** Stop the oscillator (SECONDS.STOP = 1); the clock no longer advances. @returns {Promise<void>} */
    async stopOscillator() {
        await this._update(_REG_SECONDS, 0, _SECONDS_STOP);
    }

    /**
     * Start the oscillator (SECONDS.STOP = 0). After the very first power application call
     * `stopOscillator()` then `startOscillator()` once to make sure the oscillator runs.
     * @returns {Promise<void>}
     */
    async startOscillator() {
        await this._update(_REG_SECONDS, _SECONDS_STOP, 0);
    }

    /**
     * Write the century bits of CENT_HOURS, keeping the hours.
     * @param {boolean} enable - True enables century tracking (CENT toggles on 99 -> 00).
     * @param {number} [century=0] - Century bit 0 or 1 (meaning is user-defined).
     * @returns {Promise<void>}
     */
    async setCentury(enable, century = 0) {
        const bits = (enable ? _HOURS_CENT_EN : 0) | (century ? _HOURS_CENT : 0);
        await this._update(_REG_CENT_HOURS, _HOURS_CENT_EN | _HOURS_CENT, bits);
    }

    /**
     * Read the century bits.
     * @returns {Promise<{enabled: boolean, century: number}>}
     */
    async getCentury() {
        const reg = await this._readReg(_REG_CENT_HOURS);
        return { enabled: (reg & _HOURS_CENT_EN) !== 0, century: (reg & _HOURS_CENT) ? 1 : 0 };
    }

    /**
     * Set the calibration to the nearest achievable adjustment; OUT and FT are kept. Positive
     * values slow the RTC (S = 0, ~2.03 ppm per step, up to +63.1), negative values speed it up
     * (S = 1, ~4.07 ppm per step, down to -126.1).
     * @param {number} ppm - Adjustment in ppm, -126.5..+63.5.
     * @returns {Promise<void>}
     * @throws {RangeError} If ppm is outside the accepted range.
     */
    async setCalibration(ppm) {
        const bits = ppmToCalibration(ppm);
        await this._update(_REG_CAL_CFG1, _CFG1_S | _CFG1_CAL, bits);
    }

    /**
     * Read the current calibration adjustment.
     * @returns {Promise<number>} Adjustment in ppm (positive slows the RTC).
     */
    async getCalibration() {
        return calibrationToPpm(await this._readReg(_REG_CAL_CFG1));
    }

    /**
     * Drive IRQ as a static level (FT = 0, OUT = level).
     * @param {boolean} level - True releases the open-drain output (high via the pull-up),
     *   false pulls it low.
     * @returns {Promise<void>}
     */
    async setIrq(level) {
        await this._update(_REG_CAL_CFG1, _CFG1_FT | _CFG1_OUT, level ? _CFG1_OUT : 0);
    }

    /**
     * Output the calibration test signal on IRQ, or turn it off. 512 Hz excludes the ppm
     * adjustment; 1 Hz includes it. SFR.FTF is written through the special-function key
     * sequence (0x5E to 0x20, 0xC7 to 0x21).
     * @param {number|null} hz - 512, 1, or null to return IRQ to the OUT level.
     * @returns {Promise<void>}
     * @throws {RangeError} For other values.
     */
    async setCalibrationOutput(hz) {
        if (hz === null || hz === undefined) {
            await this._update(_REG_CAL_CFG1, _CFG1_FT, 0);
            return;
        }
        if (hz !== 512 && hz !== 1) throw new RangeError('hz must be 512, 1 or null');
        await this._writeSfr(hz === 1 ? _SFR_FTF : 0);
        await this._update(_REG_CAL_CFG1, 0, _CFG1_FT);
    }

    async _writeSfr(value) {
        await this._writeReg(_REG_SF_KEY1, _SF_KEY1);
        await this._writeReg(_REG_SF_KEY2, _SF_KEY2);
        await this._writeReg(_REG_SFR, value);
    }

    /**
     * Enable the trickle charger (TCHE = 0x5, TCH2 = 1, TCFE = fetBypass). Only for a supercap or
     * a suitable rechargeable cell — never a primary coin cell. Reserved bits of TCH2 and CFG2
     * are preserved.
     * @param {boolean} [fetBypass=false] - True also closes the FET bypass switch (TCFE).
     * @returns {Promise<void>}
     */
    async enableTrickleCharge(fetBypass = false) {
        await this._update(_REG_CFG2, _CFG2_MASK, _TCHE_ACTIVE | (fetBypass ? _CFG2_TCFE : 0));
        await this._update(_REG_TCH2, 0, _TCH2_SWITCH);
    }

    /** Disable the trickle charger (TCHE = 0xA, TCH2 = 0, TCFE = 0). @returns {Promise<void>} */
    async disableTrickleCharge() {
        await this._update(_REG_CFG2, _CFG2_MASK, _TCHE_INACTIVE);
        await this._update(_REG_TCH2, _TCH2_SWITCH, 0);
    }

    /**
     * Read one register.
     * @param {number} reg - Register address 0x00-0x09.
     * @returns {Promise<number>} Register value 0-255.
     * @throws {RangeError} If reg is outside 0x00-0x09.
     */
    async readRegister(reg) {
        BQ32000Full._checkReg(reg);
        return this._readReg(reg);
    }

    /**
     * Write one register. For TCH2 (0x08) only bit 5 and for CFG2 (0x09) only bits 6 and 3:0
     * are taken from value; the reserved bits keep their read values.
     * @param {number} reg - Register address 0x00-0x09.
     * @param {number} value - Register value 0-255.
     * @returns {Promise<void>}
     * @throws {RangeError} If reg is outside 0x00-0x09.
     */
    async writeRegister(reg, value) {
        BQ32000Full._checkReg(reg);
        if (reg === _REG_TCH2) await this._update(reg, _TCH2_SWITCH, value & _TCH2_SWITCH);
        else if (reg === _REG_CFG2) await this._update(reg, _CFG2_MASK, value & _CFG2_MASK);
        else await this._writeReg(reg, value);
    }

    static _checkReg(reg) {
        if (!(reg >= 0x00 && reg <= _REG_CFG2)) throw new RangeError('reg must be 0x00-0x09');
    }
}

/** Fixed 7-bit I²C address. */
BQ32000Minimal.I2C_ADDRESS = I2C_ADDRESS;

module.exports = {
    BQ32000Minimal, BQ32000Full, I2C_ADDRESS,
    CALIBRATION_MIN_PPM, CALIBRATION_MAX_PPM, calibrationToPpm, ppmToCalibration,
};
