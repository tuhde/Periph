'use strict';

const { guard } = require('../../background');

const REG_ALS_CONF = 0x00;
const REG_ALS_THDH = 0x01;
const REG_ALS_THDL = 0x02;
const REG_PS_CONF12 = 0x03;
const REG_PS_CONF3_MS = 0x04;
const REG_PS_CANC = 0x05;
const REG_PS_THDL = 0x06;
const REG_PS_THDH = 0x07;
const REG_PS_DATA = 0x08;
const REG_ALS_DATA = 0x09;
const REG_WHITE_DATA = 0x0A;
const REG_INT_FLAG = 0x0D;
const REG_ID = 0x0E;

// ALS_CONF (0x00, low byte)
const ALS_IT_MASK = 0x00C0;
const ALS_INT_SWITCH = 0x0020;
const ALS_PERS_MASK = 0x000C;
const ALS_INT_EN = 0x0002;
const ALS_SD = 0x0001;

// PS_CONF1 (0x03 low byte) / PS_CONF2 (0x03 high byte)
const PS_DUTY_MASK = 0x00C0;
const PS_PERS_MASK = 0x0030;
const PS_IT_MASK = 0x000E;
const PS_SD = 0x0001;
const PS_HD = 0x0800;
const PS_INT_CLOSE = 0x0100;
const PS_INT_AWAY = 0x0200;

// PS_CONF3 (0x04 low byte) / PS_MS (0x04 high byte)
const PS_MPS_MASK = 0x0060;
const PS_SMART_PERS = 0x0010;
const PS_AF = 0x0008;
const PS_TRIG = 0x0004;
const PS_SC_ADV = 0x0002;
const PS_SC_EN = 0x0001;
const PS_MS = 0x2000;
const PS_SP = 0x1000;
const PS_SPO = 0x0800;
const LED_I_MASK = 0x0700;
const PS_SUNLIGHT_MASK = PS_SC_EN | PS_SC_ADV | PS_SP | PS_SPO;

const SOURCE_PS_AWAY = 0x01;
const SOURCE_PS_CLOSE = 0x02;
const SOURCE_ALS_HIGH = 0x10;
const SOURCE_ALS_LOW = 0x20;
const FLAG_SUNLIGHT_PROTECT = 0x40;
const FLAG_PS_SATURATED = 0x80;
const SOURCES_ALS = SOURCE_ALS_HIGH | SOURCE_ALS_LOW;
const SOURCES_PS = SOURCE_PS_AWAY | SOURCE_PS_CLOSE;

// Minimal defaults: ALS 50 ms on (reserved high byte 0x01); PS duty 1/160,
// 1T, on, 16 bit; 50 mA.
const DEFAULT_ALS_CONF = 0x0100;
const DEFAULT_PS_CONF12 = 0x0800;
const DEFAULT_PS_CONF3_MS = 0x0000;

const ALS_IT_MS = [50, 100, 200, 400];
const ALS_SENSITIVITY = { 50: 0.024, 100: 0.012, 200: 0.006, 400: 0.003 };
const ALS_MAX_RANGE = { 50: 1573, 100: 786, 200: 393, 400: 197 };
const ALS_PERS = [1, 2, 4, 8];
const PS_DUTY = [160, 320, 640, 1280];
const PS_IT = [1, 1.5, 2, 4, 8, 9];
const PS_MPS = [1, 2, 4, 8];
const LED_MA = [50, 75, 100, 120, 140, 160, 180, 200];

// First ALS result after power-on (50 ms integration + margin).
const INIT_WAIT_MS = 60;
// One active-force PS cycle; the datasheet gives no bound, 30 ms covers 9T x 8 pulses.
const TRIGGER_WAIT_MS = 30;
// Polling interval of onInterrupt() without a pin.
const POLL_INTERVAL_MS = 100;

const sleep = (ms) => new Promise((resolve) => setTimeout(resolve, ms));

/** `<name> must be a, b, c or d` for a value table. */
function mustBe(name, table) {
    return `${name} must be ${table.slice(0, -1).join(', ')} or ${table[table.length - 1]}`;
}

/**
 * ALS resolution of an integration time.
 * @param {number} milliseconds - 50, 100, 200 or 400.
 * @returns {number} lx per count (0.024, 0.012, 0.006 or 0.003).
 * @throws {RangeError} If `milliseconds` is not a valid integration time.
 */
function alsSensitivity(milliseconds) {
    if (!(milliseconds in ALS_SENSITIVITY)) throw new RangeError('VCNL4200: milliseconds must be 50, 100, 200 or 400');
    return ALS_SENSITIVITY[milliseconds];
}

/**
 * Maximum ALS detection range of an integration time.
 * @param {number} milliseconds - 50, 100, 200 or 400.
 * @returns {number} The datasheet range in lx (1573, 786, 393 or 197).
 * @throws {RangeError} If `milliseconds` is not a valid integration time.
 */
function alsMaxRange(milliseconds) {
    alsSensitivity(milliseconds);
    return ALS_MAX_RANGE[milliseconds];
}

/**
 * Minimal interface shared by the VCNL4200 and the VCNL4040 (vcnl4040.js), which
 * differ only in register addresses, value tables and defaults (`static _CHIP`).
 * Use VCNL4200Minimal or VCNL4040Minimal.
 */
class VCNL4x00Minimal {
    /** Per-chip parameters (`static _CHIP` of the concrete class). */
    get _chip() {
        return this.constructor._CHIP;
    }

    async _wait(ms) {
        const scaled = ms * this.constructor.waitFactor;
        if (scaled > 0) await sleep(scaled);
    }

    _code(table, value, message) {
        const code = table.indexOf(value);
        if (code < 0) throw new RangeError(`${this._chip.NAME}: ${message}`);
        return code;
    }

    /**
     * @param {import('../../connection/register_connection').RegisterConnection} connection - I²C register connection (1-byte command code).
     */
    constructor(connection) {
        this._conn = connection;
        this._alsItMs = this._chip.ALS_IT_MS[0];
        this._psBits = 16;
    }

    async _readWord(cmd) {
        const b = await this._conn.readReg(cmd, 2);
        return b[0] | (b[1] << 8);
    }

    async _writeWord(cmd, value) {
        await this._conn.writeReg(cmd, Buffer.from([value & 0xFF, (value >> 8) & 0xFF]));
    }

    /**
     * Check the ID (0x1058, mask 0xF0FF), power on the ALS (50 ms, 0.024 lx/count)
     * and the PS (16 bit, duty 1/160, 1T, 50 mA) and wait for the first
     * ALS result (scaled by `VCNL4200Minimal.waitFactor`).
     * @returns {Promise<void>}
     * @throws {Error} If the ID register does not read 0x1058 (mask 0xF0FF).
     */
    async init() {
        if (((await this._readWord(this._chip.REG_ID)) & this._chip.DEVICE_ID_MASK) !== this._chip.DEVICE_ID) {
            throw new Error(`${this._chip.NAME}: unexpected device ID`);
        }
        this._alsItMs = this._chip.ALS_IT_MS[0];
        this._psBits = 16;
        await this._writeWord(REG_ALS_CONF, this._chip.DEFAULT_ALS_CONF);
        await this._writeWord(REG_PS_CONF12, this._chip.DEFAULT_PS_CONF12);
        await this._writeWord(REG_PS_CONF3_MS, this._chip.DEFAULT_PS_CONF3_MS);
        await this._wait(this._chip.INIT_WAIT_MS);
    }

    /**
     * Read the proximity output.
     * @returns {Promise<number>} PS_DATA counts (0–65535, 0–4095 at 12 bit); larger = closer.
     */
    async readProximity() {
        return this._readWord(REG_PS_DATA);
    }

    /**
     * Read the ambient light.
     * @returns {Promise<number>} ALS_DATA × the sensitivity of the current integration time, in lx.
     */
    async readLux() {
        return (await this._readWord(REG_ALS_DATA)) * this._chip.ALS_SENSITIVITY[this._alsItMs];
    }
}

/**
 * VCNL4200 long-distance proximity and ambient light sensor (Vishay) — minimal interface.
 *
 * Combines a long-distance proximity sensor (12- or 16-bit output, external
 * 940 nm IRED on the 50–200 mA current sink), a 16-bit ambient-light sensor
 * (0.003–0.024 lx/count) and a white channel. The I²C address is fixed at
 * 0x51; every command code selects a 16-bit register transferred low byte
 * first.
 */
class VCNL4200Minimal extends VCNL4x00Minimal {}

VCNL4200Minimal._CHIP = {
    NAME: 'VCNL4200',
    DEVICE_ID: 0x1058,
    DEVICE_ID_MASK: 0xF0FF,
    REG_INT_FLAG,
    REG_ID,
    DEFAULT_ALS_CONF,
    DEFAULT_PS_CONF12,
    DEFAULT_PS_CONF3_MS,
    ALS_IT_MS,
    ALS_SENSITIVITY,
    PS_DUTY,
    PS_IT,
    PS_MS,
    INIT_WAIT_MS,
    TRIGGER_WAIT_MS,
};
VCNL4200Minimal.I2C_ADDRESS = 0x51;
VCNL4200Minimal.DEVICE_ID = 0x1058;
VCNL4200Minimal.DEVICE_ID_MASK = 0xF0FF;
VCNL4200Minimal.SOURCE_PS_AWAY = SOURCE_PS_AWAY;
VCNL4200Minimal.SOURCE_PS_CLOSE = SOURCE_PS_CLOSE;
VCNL4200Minimal.SOURCE_ALS_HIGH = SOURCE_ALS_HIGH;
VCNL4200Minimal.SOURCE_ALS_LOW = SOURCE_ALS_LOW;
VCNL4200Minimal.FLAG_SUNLIGHT_PROTECT = FLAG_SUNLIGHT_PROTECT;
VCNL4200Minimal.FLAG_PS_SATURATED = FLAG_PS_SATURATED;
/** Multiplier for every wait (tests set it to 0 to skip the sleeps). */
VCNL4200Minimal.waitFactor = 1;

/**
 * Full interface shared by the VCNL4200 and the VCNL4040, applied to either chip's
 * Minimal class. Use VCNL4200Full or VCNL4040Full.
 * @param {typeof VCNL4x00Minimal} Base - VCNL4200Minimal or VCNL4040Minimal.
 */
const VCNL4x00Full = (Base) => class extends Base {
    /**
     * @param {import('../../connection/register_connection').RegisterConnection} connection - I²C register connection (1-byte command code).
     */
    constructor(connection) {
        super(connection);
        this._logicOutput = false;
        this._callback = null;
        this._intPinUsed = null;
        this._pollTimer = null;
        this._polling = false;
        this._edgeHandler = guard(this, () => this._service());
    }

    async _update(cmd, mask, value) {
        const word = await this._readWord(cmd);
        await this._writeWord(cmd, (word & ~mask & 0xFFFF) | (value & mask));
    }

    async _setBit(cmd, bit, on) {
        await this._update(cmd, bit, on ? bit : 0);
    }

    /**
     * Read the raw ALS output.
     * @returns {Promise<number>} ALS_DATA counts (0–65535).
     */
    async readAls() {
        return this._readWord(REG_ALS_DATA);
    }

    /**
     * Read the raw white-channel output.
     * @returns {Promise<number>} WHITE_DATA counts (0–65535).
     */
    async readWhite() {
        return this._readWord(REG_WHITE_DATA);
    }

    /**
     * Set the ALS integration time (ALS_IT): 50 ms = 0.024 lx/count (1573 lx)
     * … 400 ms = 0.003 lx/count (197 lx).
     * @param {number} milliseconds - 50, 100, 200 or 400.
     * @returns {Promise<void>}
     * @throws {RangeError} If `milliseconds` is not valid.
     */
    async setAlsIntegrationTime(milliseconds) {
        const code = this._code(this._chip.ALS_IT_MS, milliseconds, mustBe('milliseconds', this._chip.ALS_IT_MS));
        await this._update(REG_ALS_CONF, ALS_IT_MASK, code << 6);
        this._alsItMs = milliseconds;
    }

    /**
     * Read the ALS integration time.
     * @returns {Promise<number>} 50, 100, 200 or 400 ms.
     */
    async getAlsIntegrationTime() {
        this._alsItMs = this._chip.ALS_IT_MS[((await this._readWord(REG_ALS_CONF)) & ALS_IT_MASK) >> 6];
        return this._alsItMs;
    }

    /**
     * Set how many consecutive out-of-window ALS results raise the interrupt (ALS_PERS).
     * @param {number} count - 1, 2, 4 or 8.
     * @returns {Promise<void>}
     * @throws {RangeError} If `count` is not valid.
     */
    async setAlsPersistence(count) {
        const code = this._code(ALS_PERS, count, 'count must be 1, 2, 4 or 8');
        await this._update(REG_ALS_CONF, ALS_PERS_MASK, code << 2);
    }

    /**
     * Power on the ALS (ALS_SD = 0).
     * @returns {Promise<void>}
     */
    async alsEnable() {
        await this._setBit(REG_ALS_CONF, ALS_SD, false);
    }

    /**
     * Shut down the ALS (ALS_SD = 1).
     * @returns {Promise<void>}
     */
    async alsDisable() {
        await this._setBit(REG_ALS_CONF, ALS_SD, true);
    }

    /**
     * Set the ALS interrupt window in counts (counts = lux / sensitivity).
     * @param {number} low - ALS_THDL, 0–65535.
     * @param {number} high - ALS_THDH, 0–65535.
     * @returns {Promise<void>}
     * @throws {RangeError} If a threshold is out of range.
     */
    async setAlsThresholds(low, high) {
        for (const v of [low, high]) {
            if (!Number.isInteger(v) || v < 0 || v > 0xFFFF) throw new RangeError(`${this._chip.NAME}: thresholds must be 0-65535`);
        }
        await this._writeWord(REG_ALS_THDL, low);
        await this._writeWord(REG_ALS_THDH, high);
    }

    /**
     * Read the ALS interrupt window.
     * @returns {Promise<{low: number, high: number}>} Counts.
     */
    async getAlsThresholds() {
        return { low: await this._readWord(REG_ALS_THDL), high: await this._readWord(REG_ALS_THDH) };
    }

    /**
     * Power on the PS (PS_SD = 0).
     * @returns {Promise<void>}
     */
    async psEnable() {
        await this._setBit(REG_PS_CONF12, PS_SD, false);
    }

    /**
     * Shut down the PS (PS_SD = 1).
     * @returns {Promise<void>}
     */
    async psDisable() {
        await this._setBit(REG_PS_CONF12, PS_SD, true);
    }

    /**
     * Select a 12- or 16-bit PS output (PS_HD); set it before the PS thresholds.
     * @param {number} bits - 12 or 16.
     * @returns {Promise<void>}
     * @throws {RangeError} If `bits` is not 12 or 16.
     */
    async setPsResolution(bits) {
        if (bits !== 12 && bits !== 16) throw new RangeError(`${this._chip.NAME}: bits must be 12 or 16`);
        await this._setBit(REG_PS_CONF12, PS_HD, bits === 16);
        this._psBits = bits;
    }

    /**
     * Set the IRED on/off duty ratio to 1/ratio (this._chip.PS_DUTY).
     * @param {number} ratio - 160, 320, 640 or 1280.
     * @returns {Promise<void>}
     * @throws {RangeError} If `ratio` is not valid.
     */
    async setPsDuty(ratio) {
        const code = this._code(this._chip.PS_DUTY, ratio, mustBe('ratio', this._chip.PS_DUTY));
        await this._update(REG_PS_CONF12, PS_DUTY_MASK, code << 6);
    }

    /**
     * Set the PS integration time in units of T (this._chip.PS_IT).
     * @param {number} t - 1, 1.5, 2, 4, 8 or 9.
     * @returns {Promise<void>}
     * @throws {RangeError} If `t` is not valid.
     */
    async setPsIntegrationTime(t) {
        const code = this._code(this._chip.PS_IT, t, mustBe('t', this._chip.PS_IT));
        await this._update(REG_PS_CONF12, PS_IT_MASK, code << 1);
    }

    /**
     * Set how many consecutive PS hits raise the interrupt (PS_PERS).
     * @param {number} count - 1–4.
     * @returns {Promise<void>}
     * @throws {RangeError} If `count` is out of range.
     */
    async setPsPersistence(count) {
        if (!Number.isInteger(count) || count < 1 || count > 4) throw new RangeError(`${this._chip.NAME}: count must be 1-4`);
        await this._update(REG_PS_CONF12, PS_PERS_MASK, (count - 1) << 4);
    }

    /**
     * Set the number of IRED pulses per PS measurement (PS_MPS).
     * @param {number} count - 1, 2, 4 or 8.
     * @returns {Promise<void>}
     * @throws {RangeError} If `count` is not valid.
     */
    async setPsMultiPulse(count) {
        const code = this._code(PS_MPS, count, 'count must be 1, 2, 4 or 8');
        await this._update(REG_PS_CONF3_MS, PS_MPS_MASK, code << 5);
    }

    /**
     * Set the IRED pulse current (LED_I).
     * @param {number} milliamperes - 50, 75, 100, 120, 140, 160, 180 or 200.
     * @returns {Promise<void>}
     * @throws {RangeError} If `milliamperes` is not valid.
     */
    async setLedCurrent(milliamperes) {
        const code = this._code(LED_MA, milliamperes, 'milliamperes must be 50, 75, 100, 120, 140, 160, 180 or 200');
        await this._update(REG_PS_CONF3_MS, LED_I_MASK, code << 8);
    }

    /**
     * Set the PS interrupt window in counts.
     * @param {number} low - PS_THDL (away), 0–65535 (0–4095 at 12 bit).
     * @param {number} high - PS_THDH (close), 0–65535 (0–4095 at 12 bit).
     * @returns {Promise<void>}
     * @throws {RangeError} If a threshold exceeds the current PS resolution.
     */
    async setPsThresholds(low, high) {
        const limit = (1 << this._psBits) - 1;
        for (const v of [low, high]) {
            if (!Number.isInteger(v) || v < 0 || v > limit) throw new RangeError(`${this._chip.NAME}: thresholds must be 0-${limit}`);
        }
        await this._writeWord(REG_PS_THDL, low);
        await this._writeWord(REG_PS_THDH, high);
    }

    /**
     * Read the PS interrupt window.
     * @returns {Promise<{low: number, high: number}>} Counts.
     */
    async getPsThresholds() {
        return { low: await this._readWord(REG_PS_THDL), high: await this._readWord(REG_PS_THDH) };
    }

    /**
     * Set the PS cancellation level subtracted from every result (PS_CANC);
     * calibrate it with no target in front of the sensor.
     * @param {number} level - 0–65535 counts.
     * @returns {Promise<void>}
     * @throws {RangeError} If `level` is out of range.
     */
    async setPsCancellation(level) {
        if (!Number.isInteger(level) || level < 0 || level > 0xFFFF) throw new RangeError(`${this._chip.NAME}: level must be 0-65535`);
        await this._writeWord(REG_PS_CANC, level);
    }

    /**
     * Enable or disable smart persistence (PS_SMART_PERS).
     * @param {boolean} on - true enables it.
     * @returns {Promise<void>}
     */
    async setPsSmartPersistence(on) {
        await this._setBit(REG_PS_CONF3_MS, PS_SMART_PERS, on);
    }

    /**
     * Enable or disable active-force mode (PS_AF); the PS then measures only on triggerPs().
     * @param {boolean} on - true enables it.
     * @returns {Promise<void>}
     */
    async setPsActiveForce(on) {
        await this._setBit(REG_PS_CONF3_MS, PS_AF, on);
    }

    /**
     * Trigger one PS measurement in active-force mode: writes PS_TRIG
     * (self-clearing), waits for the cycle and reads PS_DATA.
     * @returns {Promise<number>} PS_DATA counts.
     */
    async triggerPs() {
        await this._setBit(REG_PS_CONF3_MS, PS_TRIG, true);
        await this._wait(this._chip.TRIGGER_WAIT_MS);
        return this._readWord(REG_PS_DATA);
    }

    /**
     * Switch INT between interrupt and proximity logic output (this._chip.PS_MS). In
     * logic-output mode INT is low while a target is close and high once it is
     * away; it cannot signal ALS interrupts then.
     * @param {boolean} on - true selects the logic-output mode.
     * @returns {Promise<void>}
     */
    async setPsLogicOutput(on) {
        await this._setBit(REG_PS_CONF3_MS, this._chip.PS_MS, on);
        this._logicOutput = Boolean(on);
    }

    /**
     * Read the ID register.
     * @returns {Promise<number>} ID word (0x1058; bits 11:8 hold the version code).
     */
    async deviceId() {
        return this._readWord(this._chip.REG_ID);
    }

    /**
     * Read and clear the interrupt flags.
     * @returns {Promise<number>} INT_FLAG high byte (SOURCE_* and FLAG_* bits).
     */
    async status() {
        return (await this._readWord(this._chip.REG_INT_FLAG)) >> 8;
    }

    async _setSources(source, on) {
        if (!Number.isInteger(source) || source === 0 || (source & ~(SOURCES_ALS | SOURCES_PS))) {
            throw new RangeError(`${this._chip.NAME}: source must be an OR of SOURCE_* constants`);
        }
        if (on && (source & SOURCES_ALS) && this._logicOutput) {
            throw new Error(`${this._chip.NAME}: ALS interrupts are unavailable in logic-output mode`);
        }
        if (source & SOURCES_ALS) await this._setBit(REG_ALS_CONF, ALS_INT_EN, on);
        let bits = 0;
        if (source & SOURCE_PS_CLOSE) bits |= PS_INT_CLOSE;
        if (source & SOURCE_PS_AWAY) bits |= PS_INT_AWAY;
        if (bits) await this._update(REG_PS_CONF12, bits, on ? bits : 0);
    }

    /**
     * Enable interrupt sources; either ALS source sets ALS_INT_EN (both), the
     * PS sources set the PS_INT close/away bits.
     * @param {number} source - OR of SOURCE_* constants.
     * @returns {Promise<void>}
     * @throws {RangeError} On unknown bits.
     * @throws {Error} For ALS sources in logic-output mode.
     */
    async enableInterrupt(source) {
        await this._setSources(source, true);
    }

    /**
     * Disable interrupt sources; either ALS source clears ALS_INT_EN (both).
     * @param {number} source - OR of SOURCE_* constants.
     * @returns {Promise<void>}
     * @throws {RangeError} On unknown bits.
     */
    async disableInterrupt(source) {
        await this._setSources(source, false);
    }

    /**
     * Read and clear INT_FLAG.
     * @returns {Promise<number>} Pending SOURCE_* / FLAG_* bits (0 if none).
     */
    async pollInterrupt() {
        return this.status();
    }

    /**
     * Subscribe to INT (falling edge). The callback receives the INT_FLAG byte
     * read by pollInterrupt(); without a pin the flags are polled every 100 ms.
     * @param {function(number): void} callback - Called with the flags.
     * @param {{intPin?: object}} [options] - Optional pin overriding connection.intPin.
     * @returns {Promise<void>}
     */
    async onInterrupt(callback, options = {}) {
        this._callback = callback;
        const intPin = options.intPin ?? this._conn.intPin ?? null;
        this._intPinUsed = intPin;
        if (this._pollTimer) { clearInterval(this._pollTimer); this._pollTimer = null; }
        if (intPin) {
            await intPin.onEdge(this._edgeHandler, 'falling');
        } else {
            this._pollTimer = setInterval(guard(this, () => this._service()), POLL_INTERVAL_MS);
        }
    }

    /**
     * Unsubscribe and stop delivery.
     * @returns {Promise<void>}
     */
    async offInterrupt() {
        if (this._intPinUsed) {
            await this._intPinUsed.offEdge(this._edgeHandler);
            this._intPinUsed = null;
        }
        if (this._pollTimer) { clearInterval(this._pollTimer); this._pollTimer = null; }
        this._callback = null;
    }

    async _service() {
        if (this._polling) return;
        this._polling = true;
        try {
            const flags = await this.pollInterrupt();
            if (flags && this._callback) this._callback(flags);
        } finally {
            this._polling = false;
        }
    }
};

/**
 * VCNL4200 full interface — extends Minimal with the raw ALS and white
 * channels, ALS and PS configuration, thresholds, cancellation, active-force
 * and logic-output modes, power control and interrupt delivery. Fields that
 * share a word (0x00, 0x03, 0x04) are changed by read-modify-write.
 */
class VCNL4200Full extends VCNL4x00Full(VCNL4200Minimal) {
    /**
     * Select the channel that drives the ALS interrupt (ALS_INT_SWITCH).
     * @param {boolean} white - true compares the white channel with the ALS thresholds, false the ALS channel.
     * @returns {Promise<void>}
     */
    async setAlsInterruptChannel(white) {
        await this._setBit(REG_ALS_CONF, ALS_INT_SWITCH, white);
    }

    /**
     * Configure sunlight cancellation and protection in one write.
     * @param {boolean} cancel - PS_SC_EN, enable sunlight cancellation.
     * @param {boolean} [doubleImmunity=false] - PS_SC_ADV, 2 × typical sunlight immunity.
     * @param {boolean} [capability1_5x=false] - PS_SP, 1.5 × typical sunlight capability.
     * @param {boolean} [outputFF=false] - PS_SPO, PS output 0xFF (instead of 0x00) in sunlight protection.
     * @returns {Promise<void>}
     */
    async setPsSunlight(cancel, doubleImmunity = false, capability1_5x = false, outputFF = false) {
        const bits = (cancel ? PS_SC_EN : 0) | (doubleImmunity ? PS_SC_ADV : 0) |
            (capability1_5x ? PS_SP : 0) | (outputFF ? PS_SPO : 0);
        await this._update(REG_PS_CONF3_MS, PS_SUNLIGHT_MASK, bits);
    }
}

module.exports = { VCNL4200Minimal, VCNL4200Full, VCNL4x00Minimal, VCNL4x00Full, alsSensitivity, alsMaxRange };
