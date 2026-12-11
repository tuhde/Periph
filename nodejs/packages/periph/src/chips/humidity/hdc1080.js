'use strict';

// The HDC1080 shares the HDC1008 register map and measurement sequence; it reuses the HDC1008
// driver and adds the manufacturer and device ID registers.

const { HDC1008Minimal, HDC10xxFull } = require('./hdc1008');

const _REG_MANUFACTURER_ID = 0xFE;
const _REG_DEVICE_ID = 0xFF;

/**
 * HDC1080 humidity and temperature sensor (Texas Instruments) — minimal interface.
 *
 * `init()` writes the configuration 0x1000 (14-bit T and RH, sequence mode, heater off).
 * `read()` triggers one sequence measurement (pointer 0x00), polls the NACKed read header
 * (timeout 50 ms) and converts the temperature and humidity words. The constructor does not
 * touch the bus.
 */
class HDC1080Minimal extends HDC1008Minimal {
    static get NAME() { return 'HDC1080'; }
}

/**
 * HDC1080 full interface — single values, resolution, heater, battery flag, serial ID and the ID registers.
 *
 * Extends HDC10xxFull, the full interface shared with the HDC1008.
 */
class HDC1080Full extends HDC10xxFull {
    static get NAME() { return 'HDC1080'; }

    async _readWord(reg) {
        await this._conn.write(Buffer.from([reg]));
        const d = Buffer.from(await this._conn.read(2));
        return (d[0] << 8) | d[1];
    }

    /** @returns {Promise<number>} The manufacturer ID register 0xFE (0x5449 = Texas Instruments). */
    async manufacturerId() {
        return this._readWord(_REG_MANUFACTURER_ID);
    }

    /** @returns {Promise<number>} The device ID register 0xFF (0x1050 for the HDC1080). */
    async deviceId() {
        return this._readWord(_REG_DEVICE_ID);
    }
}

/** Default 7-bit I²C address (fixed, no address pins). */
HDC1080Minimal.I2C_ADDRESS = 0x40;

module.exports = { HDC1080Minimal, HDC1080Full };
