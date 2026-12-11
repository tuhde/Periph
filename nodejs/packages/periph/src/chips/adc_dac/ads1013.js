'use strict';

const { ADS101xBase, RATES_101X, REG_CONFIG } = require('./_ads111x_base');

/**
 * ADS1013 12-bit I²C ADC with a fixed ±2.048 V range (Texas Instruments) —
 * minimal interface.
 *
 * Smallest member of the ADS101x family: one input (AIN0 − AIN1), no PGA,
 * no multiplexer, no comparator, no ALERT/RDY pin. Registers are 16-bit,
 * big-endian, addressed through a persistent Address Pointer. Four
 * selectable addresses (0x48–0x4B) via the ADDR strap. The chip has no ID
 * register, so construction performs no I²C traffic.
 *
 * Defaults: 1600 SPS, single-shot. The whole Config word is written for
 * every conversion.
 *
 * Implementation shared with the ADS111x family (_ads111x_base.js, ADS101xBase:
 * 12-bit result and thresholds, 128–3300 SPS).
 */
class ADS1013Minimal extends ADS101xBase {
    /**
     * Run one single-shot conversion of AIN0 − AIN1. Writes the whole Config
     * word with OS = 1, polls OS until the chip is idle again, then reads
     * CONVERSION.
     * @returns {Promise<number>} 12-bit two's-complement code, −2048…2047.
     */
    async readRaw() {
        return this._convert(0);
    }

    /**
     * Run one single-shot conversion and convert it to volts.
     * @returns {Promise<number>} Voltage AIN0 − AIN1 in volts (raw × 0.001).
     */
    async readVoltage() {
        return (await this.readRaw()) * 0.001;
    }
}

/**
 * ADS1013 full interface — extends Minimal with data-rate selection and
 * continuous conversion.
 */
class ADS1013Full extends ADS1013Minimal {
    /**
     * Fixed full-scale range.
     * @returns {number} Always 2.048 (volts).
     */
    fullScale() {
        return 2.048;
    }

    /**
     * Size of one conversion code.
     * @returns {number} Always 0.001 (volts).
     */
    lsb() {
        return 0.001;
    }

    /**
     * Select the conversion data rate.
     * @param {number} dr - DR_128 (0) … DR_3300 (6).
     * @returns {Promise<void>}
     * @throws {RangeError} If dr is outside 0–6 (7 aliases 3300 SPS).
     */
    async setDataRate(dr) {
        await this._setDataRate(dr);
    }

    /**
     * Read the configured data-rate code.
     * @returns {number} DR code 0–6.
     */
    getDataRate() {
        return this._dr;
    }

    /**
     * Current data rate.
     * @returns {number} 128, 250, 490, 920, 1600, 2400 or 3300 samples per second.
     */
    dataRateSps() {
        return RATES_101X[this._dr];
    }

    /**
     * Start continuous conversion (MODE = 0) at the current data rate.
     * @returns {Promise<void>}
     */
    async startContinuous() {
        await this._startContinuous(0);
    }

    /**
     * Read the most recent completed result without touching Config (valid
     * at least 1/DR after startContinuous()).
     * @returns {Promise<number>} 12-bit two's-complement code, −2048…2047.
     */
    async readContinuousRaw() {
        return this._readContinuousRaw();
    }

    /**
     * Read the most recent completed result in volts.
     * @returns {Promise<number>} readContinuousRaw() × lsb().
     */
    async readContinuous() {
        return (await this._readContinuousRaw()) * this.lsb();
    }

    /**
     * Stop continuous conversion (MODE = 1, single-shot / power-down).
     * @returns {Promise<void>}
     */
    async stopContinuous() {
        await this._stopContinuous();
    }

    /**
     * Report whether a single-shot conversion is running (OS = 0; only
     * meaningful in single-shot mode).
     * @returns {Promise<boolean>} True while converting.
     */
    async isConverting() {
        return this._isConverting();
    }

    /**
     * Read the raw CONFIG register.
     * @returns {Promise<number>} 16-bit CONFIG value.
     */
    async readConfig() {
        return this._readReg(REG_CONFIG);
    }

    /**
     * Write CONFIG = 0x8583 back and clear the cached settings. Not an I²C
     * general-call reset.
     * @returns {Promise<void>}
     */
    async reset() {
        await this._reset(false);
    }
}

ADS1013Minimal.I2C_ADDRESS = 0x48;

/** Data-rate codes. */
ADS1013Full.DR_128 = 0;
ADS1013Full.DR_250 = 1;
ADS1013Full.DR_490 = 2;
ADS1013Full.DR_920 = 3;
ADS1013Full.DR_1600 = 4;
ADS1013Full.DR_2400 = 5;
ADS1013Full.DR_3300 = 6;

module.exports = {  ADS1013Minimal, ADS1013Full };
