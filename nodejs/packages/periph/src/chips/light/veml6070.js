'use strict';

const { guard } = require('../../background');

const ADDRESS = 0x38;
const ADDRESS_MSB = 0x39;
const ADDRESS_ARA = 0x18;

const _CMD_DEFAULT = 0x06; // IT = 1T, reserved bit 1 = 1, SD = 0, ACK = 0
const _CMD_RESERVED = 0x02;
const _BIT_SD = 0x01;
const _BIT_ACK_THD = 0x10;
const _BIT_ACK = 0x20;
const _IT_SHIFT = 2;
const _IT_MASK = 0x0C;

const INTEGRATION_TIMES = [0.5, 1, 2, 4];
const THRESHOLDS = [102, 145];

/**
 * VEML6070 UVA light sensor (Vishay) — minimal interface.
 *
 * The chip has no register pointer: one 8-bit command byte is written to address 0x38, and the
 * 16-bit UV value is read as two single bytes, the MSB from address 0x39 and the LSB from
 * address 0x38. The driver therefore takes two plain I²C connections on the same bus.
 *
 * `init()` writes the command 0x06 (integration time 1T, running, ACK output off). `readUva()`
 * does not block: the caller waits at least the refresh time (125 ms at 1T with RSET = 300 kΩ)
 * between samples. The constructor does not touch the bus.
 */
class VEML6070Minimal {
    /**
     * @param {import('../../connection/connection').Connection} connection - I²C connection at address 0x38 (command write and LSB read).
     * @param {import('../../connection/connection').Connection} connectionMsb - I²C connection at address 0x39 (MSB read only; never written).
     */
    constructor(connection, connectionMsb) {
        this._conn = connection;
        this._connMsb = connectionMsb;
        this._command = _CMD_DEFAULT;
    }

    async _writeCommand(cmd) {
        cmd = (cmd & 0x3D) | _CMD_RESERVED; // bits 7:6 = 0, bit 1 = 1
        await this._conn.write(Buffer.from([cmd]));
        this._command = cmd;
    }

    /**
     * Write the default command 0x06 (1T, running, ACK off) to address 0x38.
     * @returns {Promise<void>}
     */
    async init() {
        await this._writeCommand(_CMD_DEFAULT);
    }

    /**
     * Read the 16-bit UVA value (MSB from 0x39, then LSB from 0x38).
     * @returns {Promise<number>} UV value in steps, 0-65535.
     */
    async readUva() {
        const msb = Buffer.from(await this._connMsb.read(1))[0];
        const lsb = Buffer.from(await this._conn.read(1))[0];
        return (msb << 8) | lsb;
    }
}

/**
 * VEML6070 full interface — integration time, shutdown, ACK output, irradiance.
 *
 * Extends VEML6070Minimal with the integration time (½T, 1T, 2T, 4T), the software shutdown,
 * the ACK (alert) output with its 102/145-step threshold, the irradiance and refresh-time
 * conversions for a given RSET, and the interrupt API built on the I²C Alert Response Address
 * (0x18). The command register cannot be read back; the driver keeps a shadow copy of the last
 * written byte (`command()`).
 */
class VEML6070Full extends VEML6070Minimal {
    /**
     * @param {import('../../connection/connection').Connection} connection - I²C connection at address 0x38.
     * @param {import('../../connection/connection').Connection} connectionMsb - I²C connection at address 0x39.
     * @param {import('../../connection/connection').Connection|null} [araConnection=null] - Optional I²C connection at the
     *   Alert Response Address 0x18; required by `pollInterrupt()`.
     */
    constructor(connection, connectionMsb, araConnection = null) {
        super(connection, connectionMsb);
        this._ara = araConnection;
        this._callback = null;
        this._edgeHandler = null;
        this._pollTimer = null;
    }

    /**
     * Clear a pending ACK (one ARA read, if an ARA connection was given), then write 0x06.
     * @returns {Promise<void>}
     */
    async init() {
        if (this._ara) {
            try {
                await this._ara.read(1);
            } catch (e) {
                // no device was alerting: the ARA read is not acknowledged
            }
        }
        await super.init();
    }

    /**
     * Refresh (integration) time for the current IT and an RSET value.
     * @param {number} [rsetKohm=300] - RSET resistor in kΩ.
     * @returns {number} Seconds (1T = RSET / 2.4 ms: 300 kΩ -> 0.125 s).
     * @throws {RangeError} If rsetKohm is not positive.
     */
    refreshTime(rsetKohm = 300) {
        if (!(rsetKohm > 0)) throw new RangeError('rsetKohm must be > 0');
        return rsetKohm / 2.4 * this.getIntegrationTime() / 1000;
    }

    /**
     * Read the UVA value and convert it to irradiance: 5 µW/cm² per step (0.05 W/m²) at
     * RSET = 240 kΩ, 1T (refresh 100 ms), scaled inversely with the refresh time (inferred from
     * the datasheet; needs confirmation on hardware).
     * @param {number} [rsetKohm=300] - RSET resistor in kΩ.
     * @returns {Promise<number>} UVA irradiance in W/m².
     */
    async readIrradiance(rsetKohm = 300) {
        const refreshMs = this.refreshTime(rsetKohm) * 1000;
        return (await this.readUva()) * 0.05 * (100 / refreshMs);
    }

    /**
     * Set the integration time (IT bits).
     * @param {number} factor - 0.5, 1, 2 or 4.
     * @returns {Promise<void>}
     * @throws {RangeError} If factor is not one of 0.5, 1, 2, 4.
     */
    async setIntegrationTime(factor) {
        const code = INTEGRATION_TIMES.indexOf(factor);
        if (code < 0) throw new RangeError('integration time factor must be 0.5, 1, 2 or 4');
        await this._writeCommand((this._command & ~_IT_MASK) | (code << _IT_SHIFT));
    }

    /**
     * Integration time factor from the shadow command.
     * @returns {number} 0.5, 1, 2 or 4.
     */
    getIntegrationTime() {
        return INTEGRATION_TIMES[(this._command & _IT_MASK) >> _IT_SHIFT];
    }

    /**
     * Enter the 1 µA shutdown mode (SD = 1).
     * @returns {Promise<void>}
     */
    async shutdown() {
        await this._writeCommand(this._command | _BIT_SD);
    }

    /**
     * Leave shutdown (SD = 0); wait one refresh time before reading.
     * @returns {Promise<void>}
     */
    async wake() {
        await this._writeCommand(this._command & ~_BIT_SD);
    }

    /**
     * Configure the ACK (alert) output.
     * @param {boolean} enabled - True to enable ACK activity.
     * @param {number} [thresholdSteps=102] - 102 or 145 (ACK_THD).
     * @returns {Promise<void>}
     * @throws {RangeError} If thresholdSteps is not 102 or 145.
     */
    async setAck(enabled, thresholdSteps = 102) {
        if (!THRESHOLDS.includes(thresholdSteps)) throw new RangeError('thresholdSteps must be 102 or 145');
        let cmd = this._command & ~(_BIT_ACK | _BIT_ACK_THD);
        if (enabled) cmd |= _BIT_ACK;
        if (thresholdSteps === 145) cmd |= _BIT_ACK_THD;
        await this._writeCommand(cmd);
    }

    /**
     * Last written command byte (the chip has no read-back).
     * @returns {number} Command byte, 0x06 after init().
     */
    command() {
        return this._command;
    }

    /**
     * Subscribe to ACK assertions: falling edge on `connection.intPin` (the ACK line) if present,
     * otherwise a 5 ms timer polling the ARA. On an edge the ARA is read (when available) to
     * release the line.
     * @param {function(number): void} callback - Called with 1 when the sensor asserted ACK.
     * @returns {Promise<void>}
     * @throws {Error} If there is neither an INT pin nor an ARA connection.
     */
    async onInterrupt(callback) {
        if (!this._conn.intPin && !this._ara) {
            throw new Error('VEML6070 interrupts need an ACK pin or an ARA connection');
        }
        this._callback = callback;
        const dispatch = async () => {
            const status = this._ara ? await this.pollInterrupt() : 1;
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

    /**
     * Read the Alert Response Address once; this releases ACK.
     * @returns {Promise<number>} 1 if a device acknowledged the ARA read (the VEML6070 was alerting), 0 otherwise.
     * @throws {Error} If no ARA connection was given.
     */
    async pollInterrupt() {
        if (!this._ara) throw new Error('pollInterrupt needs an ARA connection (address 0x18)');
        try {
            await this._ara.read(1);
        } catch (e) {
            return 0;
        }
        return 1;
    }

    /**
     * Enable the ACK output with a threshold (`setAck(true, thresholdSteps)`).
     * @param {number} [thresholdSteps=102] - 102 or 145.
     * @returns {Promise<void>}
     * @throws {RangeError} If thresholdSteps is not 102 or 145.
     */
    async enableInterrupt(thresholdSteps = 102) {
        await this.setAck(true, thresholdSteps);
    }

    /**
     * Disable the ACK output (ACK = 0; the threshold bit is kept).
     * @returns {Promise<void>}
     */
    async disableInterrupt() {
        await this._writeCommand(this._command & ~_BIT_ACK);
    }
}

module.exports = { VEML6070Minimal, VEML6070Full, ADDRESS, ADDRESS_MSB, ADDRESS_ARA, INTEGRATION_TIMES, THRESHOLDS };
