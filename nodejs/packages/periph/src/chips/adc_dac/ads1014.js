'use strict';

const { ADS101xBase, RATES_101X, REG_CONFIG, SOURCE_CONVERSION_READY, SOURCE_COMPARATOR } = require('./_ads111x_base');

/**
 * ADS1014 12-bit I²C ADC with PGA and comparator (Texas Instruments) —
 * minimal interface.
 *
 * Single-input (AIN0 − AIN1) ΔΣ ADC with internal reference and oscillator.
 * Registers are 16-bit, big-endian, addressed through a persistent Address
 * Pointer. Four selectable addresses (0x48–0x4B) via the ADDR strap. The
 * chip has no ID register, so construction performs no I²C traffic.
 *
 * Defaults: ±2.048 V range (1 mV/LSB), 1600 SPS, single-shot, comparator
 * disabled. The whole Config word is written for every conversion.
 *
 * Implementation shared with the ADS111x family (_ads111x_base.js, ADS101xBase:
 * 12-bit result and thresholds, 128–3300 SPS).
 */
class ADS1014Minimal extends ADS101xBase {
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
     * @returns {Promise<number>} Voltage AIN0 − AIN1 in volts (raw × full-scale / 2048).
     */
    async readVoltage() {
        return (await this.readRaw()) * this._lsb();
    }
}

/**
 * ADS1014 full interface — extends Minimal with PGA gain, data rate,
 * continuous conversion, the programmable comparator and the Level-2
 * ALERT/RDY interrupt API.
 */
class ADS1014Full extends ADS1014Minimal {
    /**
     * Select the full-scale range used by all following reads. Thresholds
     * must be rewritten after a gain change.
     * @param {number} pga - PGA_6_144 (0) … PGA_0_256 (5).
     * @returns {Promise<void>}
     * @throws {RangeError} If pga is outside 0–5 (6 and 7 alias ±0.256 V).
     */
    async setGain(pga) {
        await this._setGain(pga);
    }

    /**
     * Read the configured PGA code.
     * @returns {number} PGA code 0–5.
     */
    getGain() {
        return this._pga;
    }

    /**
     * Full-scale range of the current gain.
     * @returns {number} ±FSR in volts (6.144, 4.096, 2.048, 1.024, 0.512 or 0.256).
     */
    fullScale() {
        return this._fullScale();
    }

    /**
     * Size of one conversion code.
     * @returns {number} fullScale() / 2048 in volts.
     */
    lsb() {
        return this._lsb();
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
     * Write the reset values back (CONFIG 0x8583, LO_THRESH 0x8000, HI_THRESH
     * 0x7FFF) and clear the cached settings. Not an I²C general-call reset.
     * @returns {Promise<void>}
     */
    async reset() {
        await this._reset(true);
    }

    /**
     * Configure the comparator and enable it as the ALERT/RDY source.
     * @param {number} [mode=COMP_TRADITIONAL] - COMP_TRADITIONAL (0) or COMP_WINDOW (1).
     * @param {number} [polarity=ACTIVE_LOW] - ACTIVE_LOW (0) or ACTIVE_HIGH (1).
     * @param {boolean} [latch=false] - Latch the alert until CONVERSION is read.
     * @param {number} [queue=QUEUE_1] - QUEUE_1 (0), QUEUE_2 (1) or QUEUE_4 (2) consecutive out-of-range conversions.
     * @returns {Promise<void>}
     * @throws {RangeError} If an argument is out of range.
     */
    async configureComparator(mode = 0, polarity = 0, latch = false, queue = 0) {
        await this._configureComparator(mode, polarity, latch, queue);
    }

    /**
     * Disable the comparator (COMP_QUE = 11); ALERT/RDY goes high-impedance.
     * @returns {Promise<void>}
     */
    async disableComparator() {
        await this._disableComparator();
    }

    /**
     * Write the comparator low threshold (LO_THRESH = raw << 4).
     * @param {number} raw - 12-bit two's-complement code, −2048…2047.
     * @returns {Promise<void>}
     * @throws {RangeError} If raw is out of range.
     */
    async setLowThresholdRaw(raw) {
        await this._setLowThresholdRaw(raw);
    }

    /**
     * Write the comparator high threshold (HI_THRESH = raw << 4).
     * @param {number} raw - 12-bit two's-complement code, −2048…2047.
     * @returns {Promise<void>}
     * @throws {RangeError} If raw is out of range.
     */
    async setHighThresholdRaw(raw) {
        await this._setHighThresholdRaw(raw);
    }

    /**
     * Write both comparator thresholds from volts (converted with lsb(),
     * clamped to the code range).
     * @param {number} low - Low threshold in volts.
     * @param {number} high - High threshold in volts.
     * @returns {Promise<void>}
     * @throws {RangeError} If high is not greater than low.
     */
    async setThresholds(low, high) {
        await this._setThresholds(low, high);
    }

    /**
     * Read both thresholds back.
     * @returns {Promise<[number, number]>} [low, high] as sign-extended 12-bit codes.
     */
    async getThresholdsRaw() {
        return this._getThresholdsRaw();
    }

    /**
     * Release a latched comparator output by reading CONVERSION.
     * @returns {Promise<void>}
     */
    async clearAlert() {
        await this._clearAlert();
    }

    /**
     * Route one source to ALERT/RDY; the other is disabled.
     * SOURCE_CONVERSION_READY writes HI_THRESH = 0x8000 and LO_THRESH = 0x0000
     * and sets COMP_QUE = 00. SOURCE_COMPARATOR restores the thresholds last
     * set through the driver and the configured queue.
     * @param {number} source - SOURCE_CONVERSION_READY or SOURCE_COMPARATOR.
     * @returns {Promise<void>}
     * @throws {RangeError} For an unknown source, or for SOURCE_COMPARATOR when the thresholds set through the driver have high ≤ low.
     */
    async enableInterrupt(source) {
        await this._enableInterrupt(source);
    }

    /**
     * Release ALERT/RDY (COMP_QUE = 11). The two sources share the pin, so it
     * is released whichever source is given.
     * @param {number} _source - SOURCE_CONVERSION_READY or SOURCE_COMPARATOR.
     * @returns {Promise<void>}
     */
    async disableInterrupt(_source) {
        await this._disableComparator();
    }

    /**
     * Report whether the enabled source is asserted. The chip has no
     * interrupt-status register: with an InputPin on the connection, the
     * ALERT/RDY level is sampled against COMP_POL (and a latched comparator
     * alert is cleared by reading CONVERSION). Without a pin,
     * SOURCE_CONVERSION_READY falls back to CONFIG.OS (single-shot only) and
     * SOURCE_COMPARATOR returns 0.
     * @returns {Promise<number>} The enabled SOURCE_* constant if asserted, else 0.
     */
    async pollInterrupt() {
        return this._pollInterrupt();
    }

    /**
     * Subscribe to ALERT/RDY events. With `connection.intPin` the callback
     * runs on every asserting edge (falling for ACTIVE_LOW, rising for
     * ACTIVE_HIGH). Otherwise a 5 ms polling loop calls back whenever
     * pollInterrupt() changes. Call enableInterrupt() first.
     * @param {function(number): void} callback - Receives the pollInterrupt() value.
     * @returns {Promise<void>}
     */
    async onInterrupt(callback) {
        await this._onInterrupt(callback);
    }

    /**
     * Unsubscribe and stop delivery.
     * @returns {Promise<void>}
     */
    async offInterrupt() {
        await this._offInterrupt();
    }
}

ADS1014Minimal.I2C_ADDRESS = 0x48;

/** PGA full-scale settings. */
ADS1014Full.PGA_6_144 = 0;
ADS1014Full.PGA_4_096 = 1;
ADS1014Full.PGA_2_048 = 2;
ADS1014Full.PGA_1_024 = 3;
ADS1014Full.PGA_0_512 = 4;
ADS1014Full.PGA_0_256 = 5;
/** Data-rate codes. */
ADS1014Full.DR_128 = 0;
ADS1014Full.DR_250 = 1;
ADS1014Full.DR_490 = 2;
ADS1014Full.DR_920 = 3;
ADS1014Full.DR_1600 = 4;
ADS1014Full.DR_2400 = 5;
ADS1014Full.DR_3300 = 6;
/** Comparator mode, polarity and queue settings. */
ADS1014Full.COMP_TRADITIONAL = 0;
ADS1014Full.COMP_WINDOW = 1;
ADS1014Full.ACTIVE_LOW = 0;
ADS1014Full.ACTIVE_HIGH = 1;
ADS1014Full.QUEUE_1 = 0;
ADS1014Full.QUEUE_2 = 1;
ADS1014Full.QUEUE_4 = 2;
/** Interrupt sources — only one can drive ALERT/RDY at a time. */
ADS1014Full.SOURCE_CONVERSION_READY = SOURCE_CONVERSION_READY;
ADS1014Full.SOURCE_COMPARATOR = SOURCE_COMPARATOR;

module.exports = {  ADS1014Minimal, ADS1014Full };
