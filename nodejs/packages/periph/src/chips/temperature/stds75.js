'use strict';

const { guard } = require('../../background');

const _REG_TEMP  = 0x00;
const _REG_CONF  = 0x01;
const _REG_THYS = 0x02;
const _REG_TOS   = 0x03;

// Conf (0x01) bits.
const _CONF_SHUTDOWN       = 0x01;
const _CONF_M    = 0x02;
const _CONF_POL         = 0x04;
const _CONF_FT_SHIFT = 3;
const _CONF_FT_MASK  = 0x18;
const _CONF_RC_SHIFT = 5;
const _CONF_RC_MASK  = 0x60;
const _CONF_WRITABLE       = 0x7F; // bit 7 reserved, kept 0

const _LIMIT_LSB = 0.0625;
const _LIMIT_MIN = -55.0;
const _LIMIT_MAX = 125.0;
const _FAULT_TOLERANCES = [1, 2, 4, 6];
// Conversion time (datasheet maximum, seconds) per resolution of 9..12 bit.
const _CONVERSION_TIMES = [0.15, 0.3, 0.6, 1.2];

function _signed(value, bits) {
    const sign = 1 << (bits - 1);
    return (value ^ sign) - sign;
}

/**
 * STDS75 digital temperature sensor and thermal watchdog (STMicroelectronics) — minimal
 * interface.
 *
 * Selectable 9–12-bit resolution (0.5 °C down to 0.0625 °C, default 9 bit,
 * ±2 °C from −25 to +100 °C), continuous conversion (150 ms at 9 bit up to
 * 1200 ms at 12 bit). Registers are addressed through a 1-byte pointer;
 * TEMP, THYS and TOS are 16-bit big-endian, CONF is one byte. Eight addresses (0x48–0x4F) via A2/A1/A0.
 *
 * Neither the constructor nor `init()` accesses the bus: the power-on default
 * (9-bit, continuous conversion, comparator mode, active low, fault
 * tolerance 1, TOS 80 °C, THYS 75 °C) already serves the primary use case.
 */
class STDS75Minimal {
    /**
     * @param {import('../../connection/register_connection').RegisterConnection} connection - I²C register connection (0x48–0x4F).
     */
    constructor(connection) {
        this._conn = connection;
    }

    /**
     * Initialise the driver. The Minimal stage makes no bus access.
     * @returns {Promise<void>}
     */
    async init() {}

    async _readWord(reg) {
        const buf = await this._conn.readReg(reg & 0xFF, 2);
        return buf.readUInt16BE(0);
    }

    async _writeWord(reg, value) {
        await this._conn.writeReg(reg & 0xFF, Buffer.from([(value >> 8) & 0xFF, value & 0xFF]));
    }

    /**
     * Read the temperature (two's-complement TEMP word / 256; LSB follows the
     * resolution, 0.5 °C at the default 9 bit).
     * @returns {Promise<number>} Temperature in °C.
     */
    async readTemperature() {
        return _signed(await this._readWord(_REG_TEMP), 16) / 256;
    }
}

/**
 * STDS75 full interface — extends Minimal with the raw value, the CONF
 * register, resolution, the TOS/THYS limits, fault tolerance, polarity,
 * thermostat mode, shutdown/wake and the OS/INT interrupt API.
 *
 * `init()` reads CONF once into a shadow copy; every configuration change is
 * a read-modify-write on that shadow so unrelated bits are preserved.
 */
class STDS75Full extends STDS75Minimal {
    /**
     * @param {import('../../connection/register_connection').RegisterConnection} connection - I²C register connection (0x48–0x4F).
     */
    constructor(connection) {
        super(connection);
        this._conf = null;
        this._alertActive = false;
        this._callback = null;
        this._edgeHandler = null;
        this._pollTimer = null;
    }

    /**
     * Initialise the driver: read CONF into the shadow copy.
     * @returns {Promise<void>}
     */
    async init() {
        await this.readConfig();
    }

    async _updateConf(clear, set) {
        if (this._conf === null) await this.readConfig();
        await this.writeConfig((this._conf & ~clear) | set);
    }

    /**
     * Read the raw signed temperature count.
     * @returns {Promise<number>} Signed 16-bit register value; temperature = raw / 256 °C.
     */
    async readRaw() {
        return _signed(await this._readWord(_REG_TEMP), 16);
    }

    /**
     * Read the CONF register (reset value 0x00) and refresh the shadow copy.
     * @returns {Promise<number>} Register value.
     */
    async readConfig() {
        const value = (await this._conn.readReg(_REG_CONF, 1))[0];
        this._conf = value & _CONF_WRITABLE;
        return value;
    }

    /**
     * Write the CONF register; the reserved bit 7 is forced to 0.
     * @param {number} value - Register value (RC, FT, POL, M, SD).
     * @returns {Promise<void>}
     */
    async writeConfig(value) {
        this._conf = value & _CONF_WRITABLE;
        await this._conn.writeReg(_REG_CONF, Buffer.from([this._conf]));
    }

    static _encodeLimit(celsius) {
        const c = Math.min(Math.max(celsius, _LIMIT_MIN), _LIMIT_MAX);
        const steps = c / _LIMIT_LSB;
        const counts = steps >= 0 ? Math.floor(steps + 0.5) : -Math.floor(-steps + 0.5);
        return (counts & 0xFFF) << 4;
    }

    async _getLimit(reg) {
        return _signed((await this._readWord(reg)) >> 4, 12) * _LIMIT_LSB;
    }

    /**
     * Set the over-temperature limit TOS (reset 80 °C).
     * @param {number} celsius - Limit in °C, rounded to 0.0625 °C and clamped to −55…+125 °C.
     * @returns {Promise<void>}
     */
    async setTos(celsius) {
        await this._writeWord(_REG_TOS, STDS75Full._encodeLimit(celsius));
    }

    /**
     * Read the over-temperature limit TOS.
     * @returns {Promise<number>} Limit in °C.
     */
    async getTos() {
        return this._getLimit(_REG_TOS);
    }

    /**
     * Set the hysteresis limit THYS (reset 75 °C).
     * @param {number} celsius - Limit in °C, rounded to 0.0625 °C and clamped to −55…+125 °C.
     * @returns {Promise<void>}
     */
    async setThys(celsius) {
        await this._writeWord(_REG_THYS, STDS75Full._encodeLimit(celsius));
    }

    /**
     * Read the hysteresis limit THYS.
     * @returns {Promise<number>} Limit in °C.
     */
    async getThys() {
        return this._getLimit(_REG_THYS);
    }

    /**
     * Set the temperature resolution (RC1:RC0). The conversion time follows
     * the setting; see conversionTime().
     * @param {number} bits - 9, 10, 11 or 12 (LSB 0.5 / 0.25 / 0.125 / 0.0625 °C).
     * @returns {Promise<void>}
     * @throws {RangeError} If bits is not 9–12.
     */
    async setResolution(bits) {
        if (!Number.isInteger(bits) || bits < 9 || bits > 12) throw new RangeError('bits must be 9..12');
        await this._updateConf(_CONF_RC_MASK, (bits - 9) << _CONF_RC_SHIFT);
    }

    /**
     * Read the configured resolution (reads CONF).
     * @returns {Promise<number>} Resolution in bits (9–12).
     */
    async getResolution() {
        return 9 + (((await this.readConfig()) & _CONF_RC_MASK) >> _CONF_RC_SHIFT);
    }

    /**
     * Conversion time for the configured resolution (datasheet maximum),
     * from the CONF shadow; no bus access.
     * @returns {number} 0.15 / 0.3 / 0.6 / 1.2 s for 9 / 10 / 11 / 12 bit.
     */
    conversionTime() {
        return _CONVERSION_TIMES[((this._conf || 0) & _CONF_RC_MASK) >> _CONF_RC_SHIFT];
    }

    /**
     * Set the number of consecutive faults that activate OS/INT (FT1:FT0).
     * @param {number} count - 1, 2, 4 or 6 conversions.
     * @returns {Promise<void>}
     * @throws {RangeError} If count is not a supported value.
     */
    async setFaultTolerance(count) {
        const code = _FAULT_TOLERANCES.indexOf(count);
        if (code < 0) throw new RangeError('count must be 1, 2, 4 or 6');
        await this._updateConf(_CONF_FT_MASK, code << _CONF_FT_SHIFT);
    }

    /**
     * Set the OS/INT output polarity (POL).
     * @param {boolean} activeHigh - true for active high, false for active low (default).
     * @returns {Promise<void>}
     */
    async setPolarity(activeHigh) {
        await this._updateConf(_CONF_POL, activeHigh ? _CONF_POL : 0);
    }

    /**
     * Select the thermostat mode (M).
     * @param {boolean} interrupt - true for interrupt mode, false for comparator mode (default).
     * @returns {Promise<void>}
     */
    async setThermostatMode(interrupt) {
        await this._updateConf(_CONF_M, interrupt ? _CONF_M : 0);
    }

    /**
     * Enter shutdown mode (SD = 1); also clears an interrupt-mode alert.
     * @returns {Promise<void>}
     */
    async shutdown() {
        await this._updateConf(0, _CONF_SHUTDOWN);
    }

    /**
     * Return to continuous conversion (SD = 0); the first result is available after one conversion time.
     * @returns {Promise<void>}
     */
    async wake() {
        await this._updateConf(_CONF_SHUTDOWN, 0);
    }

    /**
     * Report whether the device is in shutdown mode (reads CONF bit 0).
     * @returns {Promise<boolean>} true if SD is set.
     */
    async isShutdown() {
        return ((await this.readConfig()) & _CONF_SHUTDOWN) !== 0;
    }

    /**
     * Read the temperature and update the driver's alert model. Reads TEMP
     * (which also clears an interrupt-mode alert), then TOS and THYS.
     * The model becomes active when the temperature exceeds TOS and inactive
     * again when it falls to or below THYS; the fault tolerance is not modelled.
     * @returns {Promise<boolean>} true while the modelled alert state is active.
     */
    async pollInterrupt() {
        const t = await this.readTemperature();
        if (t > await this.getTos()) this._alertActive = true;
        else if (t <= await this.getThys()) this._alertActive = false;
        return this._alertActive;
    }

    /**
     * Subscribe to OS/INT events. With an interrupt pin on the connection the
     * callback runs on every active OS/INT edge (direction follows POL);
     * otherwise a polling task (one conversion time per poll) calls it while
     * pollInterrupt() reports an active alert state.
     * @param {(temperatureC: number) => void} callback
     * @returns {Promise<void>}
     */
    async onInterrupt(callback) {
        this._callback = callback;
        if (this._conn.intPin) {
            if (this._conf === null) await this.readConfig();
            const activeHigh = (this._conf & _CONF_POL) !== 0;
            this._edgeHandler = guard(this, async () => {
                const t = await this.readTemperature();
                if (this._callback) this._callback(t);
            });
            await this._conn.intPin.onEdge(this._edgeHandler, activeHigh ? 'rising' : 'falling');
        } else {
            let busy = false;
            this._pollTimer = setInterval(guard(this, async () => {
                if (busy) return;
                busy = true;
                try {
                    if (await this.pollInterrupt()) {
                        const t = await this.readTemperature();
                        if (this._callback) this._callback(t);
                    }
                } finally {
                    busy = false;
                }
            }), this.conversionTime() * 1000);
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

STDS75Minimal.I2C_ADDRESS = 0x48;

module.exports = { STDS75Minimal, STDS75Full };
