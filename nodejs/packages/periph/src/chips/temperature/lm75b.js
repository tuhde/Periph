'use strict';

const { guard } = require('../../background');

const _REG_TEMP  = 0x00;
const _REG_CONF  = 0x01;
const _REG_THYST = 0x02;
const _REG_TOS   = 0x03;

// Conf (0x01) bits.
const _CONF_SHUTDOWN       = 0x01;
const _CONF_OS_COMP_INT    = 0x02;
const _CONF_OS_POL         = 0x04;
const _CONF_OS_F_QUE_SHIFT = 3;
const _CONF_OS_F_QUE_MASK  = 0x18;
const _CONF_WRITABLE       = 0x1F; // bits 7:5 reserved, kept 0

const _TEMP_LSB  = 0.125;
const _LIMIT_LSB = 0.5;
const _LIMIT_MIN = -55.0;
const _LIMIT_MAX = 125.0;
const _FAULT_QUEUES = [1, 2, 4, 6];

function _signed(value, bits) {
    const sign = 1 << (bits - 1);
    return (value ^ sign) - sign;
}

/**
 * LM75B digital temperature sensor and thermal watchdog (NXP) — minimal
 * interface.
 *
 * 11-bit two's-complement temperature (0.125 °C per LSB, ±2 °C from −25 to
 * +100 °C), one conversion every 100 ms. Registers are addressed through a
 * 1-byte pointer; Temp, Thyst and Tos are 16-bit big-endian, Conf is one
 * byte. Eight addresses (0x48–0x4F) via A2/A1/A0.
 *
 * Neither the constructor nor `init()` accesses the bus: the power-on default
 * (normal mode, comparator OS active low, fault queue 1, Tos 80 °C,
 * Thyst 75 °C) already serves the primary use case.
 */
class LM75BMinimal {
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
     * Read the temperature (11-bit two's complement, 0.125 °C per LSB).
     * @returns {Promise<number>} Temperature in °C.
     */
    async readTemperature() {
        return _signed((await this._readWord(_REG_TEMP)) >> 5, 11) * _TEMP_LSB;
    }
}

/**
 * LM75B full interface — extends Minimal with the raw count, the Conf
 * register, the Tos/Thyst thresholds, fault queue, OS polarity and mode,
 * shutdown/wake and the OS interrupt API.
 *
 * `init()` reads Conf once into a shadow copy; every configuration change is
 * a read-modify-write on that shadow so unrelated bits are preserved.
 */
class LM75BFull extends LM75BMinimal {
    /**
     * @param {import('../../connection/register_connection').RegisterConnection} connection - I²C register connection (0x48–0x4F).
     */
    constructor(connection) {
        super(connection);
        this._conf = null;
        this._osActive = false;
        this._callback = null;
        this._edgeHandler = null;
        this._pollTimer = null;
    }

    /**
     * Initialise the driver: read Conf into the shadow copy.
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
     * @returns {Promise<number>} Signed 11-bit count; temperature = count × 0.125 °C.
     */
    async readRaw() {
        return _signed((await this._readWord(_REG_TEMP)) >> 5, 11);
    }

    /**
     * Read the Conf register (reset value 0x00) and refresh the shadow copy.
     * @returns {Promise<number>} Register value.
     */
    async readConfig() {
        const value = (await this._conn.readReg(_REG_CONF, 1))[0];
        this._conf = value & _CONF_WRITABLE;
        return value;
    }

    /**
     * Write the Conf register; the reserved bits 7:5 are forced to 0.
     * @param {number} value - Register value (OS_F_QUE, OS_POL, OS_COMP_INT, SHUTDOWN).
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
        return (counts & 0x1FF) << 7;
    }

    async _getLimit(reg) {
        return _signed((await this._readWord(reg)) >> 7, 9) * _LIMIT_LSB;
    }

    /**
     * Set the overtemperature shutdown threshold Tos (reset 80 °C).
     * @param {number} celsius - Threshold in °C, rounded to 0.5 °C and clamped to −55…+125 °C.
     * @returns {Promise<void>}
     */
    async setTos(celsius) {
        await this._writeWord(_REG_TOS, LM75BFull._encodeLimit(celsius));
    }

    /**
     * Read the overtemperature shutdown threshold Tos.
     * @returns {Promise<number>} Threshold in °C.
     */
    async getTos() {
        return this._getLimit(_REG_TOS);
    }

    /**
     * Set the hysteresis threshold Thyst (reset 75 °C).
     * @param {number} celsius - Threshold in °C, rounded to 0.5 °C and clamped to −55…+125 °C.
     * @returns {Promise<void>}
     */
    async setThyst(celsius) {
        await this._writeWord(_REG_THYST, LM75BFull._encodeLimit(celsius));
    }

    /**
     * Read the hysteresis threshold Thyst.
     * @returns {Promise<number>} Threshold in °C.
     */
    async getThyst() {
        return this._getLimit(_REG_THYST);
    }

    /**
     * Set the number of consecutive faults that activate OS (OS_F_QUE).
     * @param {number} count - 1, 2, 4 or 6 conversions (100 ms each).
     * @returns {Promise<void>}
     * @throws {RangeError} If count is not a supported value.
     */
    async setFaultQueue(count) {
        const code = _FAULT_QUEUES.indexOf(count);
        if (code < 0) throw new RangeError('count must be 1, 2, 4 or 6');
        await this._updateConf(_CONF_OS_F_QUE_MASK, code << _CONF_OS_F_QUE_SHIFT);
    }

    /**
     * Set the OS output polarity (OS_POL).
     * @param {boolean} activeHigh - true for active high, false for active low (default).
     * @returns {Promise<void>}
     */
    async setOsPolarity(activeHigh) {
        await this._updateConf(_CONF_OS_POL, activeHigh ? _CONF_OS_POL : 0);
    }

    /**
     * Select the OS output mode (OS_COMP_INT).
     * @param {boolean} interrupt - true for interrupt mode, false for comparator mode (default).
     * @returns {Promise<void>}
     */
    async setOsMode(interrupt) {
        await this._updateConf(_CONF_OS_COMP_INT, interrupt ? _CONF_OS_COMP_INT : 0);
    }

    /**
     * Enter shutdown mode (SHUTDOWN = 1); also resets an interrupt-mode OS output.
     * @returns {Promise<void>}
     */
    async shutdown() {
        await this._updateConf(0, _CONF_SHUTDOWN);
    }

    /**
     * Return to normal mode (SHUTDOWN = 0); the next result is ready after ≤ 100 ms.
     * @returns {Promise<void>}
     */
    async wake() {
        await this._updateConf(_CONF_SHUTDOWN, 0);
    }

    /**
     * Report whether the device is in shutdown mode (reads Conf bit 0).
     * @returns {Promise<boolean>} true if SHUTDOWN is set.
     */
    async isShutdown() {
        return ((await this.readConfig()) & _CONF_SHUTDOWN) !== 0;
    }

    /**
     * Read the temperature and update the driver's OS model. Reads Temp
     * (which also resets an interrupt-mode OS output), then Tos and Thyst.
     * The model becomes active when the temperature exceeds Tos and inactive
     * again when it falls to or below Thyst; the fault queue is not modelled.
     * @returns {Promise<boolean>} true while the modelled OS state is active.
     */
    async pollInterrupt() {
        const t = await this.readTemperature();
        if (t > await this.getTos()) this._osActive = true;
        else if (t <= await this.getThyst()) this._osActive = false;
        return this._osActive;
    }

    /**
     * Subscribe to OS events. With an interrupt pin on the connection the
     * callback runs on every active OS edge (direction follows OS_POL);
     * otherwise a 1 s polling task calls it while pollInterrupt() reports an
     * active OS state.
     * @param {(temperatureC: number) => void} callback
     * @returns {Promise<void>}
     */
    async onInterrupt(callback) {
        this._callback = callback;
        if (this._conn.intPin) {
            if (this._conf === null) await this.readConfig();
            const activeHigh = (this._conf & _CONF_OS_POL) !== 0;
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
            }), 1000);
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

LM75BMinimal.I2C_ADDRESS = 0x48;

module.exports = { LM75BMinimal, LM75BFull };
