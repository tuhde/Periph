'use strict';

/*
 * SGP30 MOx gas sensor (Sensirion) — TVOC and CO₂eq.
 *
 * Command protocol on I²C (fixed address 0x58): a 16-bit command is written MSB first,
 * optionally followed by parameter words each with a CRC-8 (polynomial 0x31, init 0xFF); the
 * response is read in a separate transaction after the measurement duration as 16-bit words,
 * each followed by a CRC-8. There is no register file, so the driver uses a plain Connection.
 *
 * The SGP30 is a 1.8 V device (VDD and VDDH 1.62–1.98 V). The on-chip air-quality algorithm
 * needs Measure_air_quality once per second; the caller owns that cadence. The first 15 s
 * after Init_air_quality return 400 ppm / 0 ppb.
 */

const CMD_INIT_AIR_QUALITY = 0x2003;
const CMD_MEASURE_AIR_QUALITY = 0x2008;
const CMD_GET_BASELINE = 0x2015;
const CMD_SET_BASELINE = 0x201E;
const CMD_SET_HUMIDITY = 0x2061;
const CMD_MEASURE_TEST = 0x2032;
const CMD_GET_FEATURE_SET = 0x202F;
const CMD_MEASURE_RAW = 0x2050;
const CMD_GET_SERIAL_ID = 0x3682;
const GENERAL_CALL_RESET = 0x06;
const SELF_TEST_PASSED = 0xD400;

const INIT_MS = 10;
const MEASURE_MS = 12;
const RAW_MS = 25;
const BASELINE_MS = 10;
const HUMIDITY_MS = 10;
const TEST_MS = 220;
const FEATURE_MS = 10;
const SERIAL_MS = 1;
const RESET_MS = 1;
const CMD_MS = 10;

/**
 * Sensirion CRC-8 (polynomial 0x31, init 0xFF, no reflection, no final XOR).
 * @param {Buffer|number[]} data - Bytes to check (normally one 16-bit word).
 * @returns {number} The CRC (`crc8([0xBE, 0xEF]) === 0x92`).
 */
function crc8(data) {
    let crc = 0xFF;
    for (const b of data) {
        crc ^= b;
        for (let i = 0; i < 8; i++) crc = crc & 0x80 ? ((crc << 1) ^ 0x31) & 0xFF : (crc << 1) & 0xFF;
    }
    return crc;
}

/**
 * Absolute humidity from relative humidity and temperature.
 * @param {number} humidityRh - Relative humidity in %RH.
 * @param {number} temperatureC - Temperature in °C.
 * @returns {number} Absolute humidity in g/m³.
 */
function absoluteHumidity(humidityRh, temperatureC) {
    const t = temperatureC;
    return (216.7 * ((humidityRh / 100) * 6.112 * Math.exp((17.62 * t) / (243.12 + t)))) / (273.15 + t);
}

/** SGP30 error: a CRC mismatch, a short read or a missing general-call connection. */
class SGP30Error extends Error {
    constructor(message) {
        super(message);
        this.name = 'SGP30Error';
    }
}

const isInt = (v, lo, hi) => Number.isInteger(v) && v >= lo && v <= hi;

/**
 * SGP30 gas sensor — minimal interface.
 *
 * `init()` reads the 48-bit serial ID (presence check) and sends Init_air_quality; call
 * `read()` once per second. Chip defaults (not rewritten): humidity compensation with the
 * on-chip default 11.57 g/m³, no baseline restore. The constructor does not touch the bus.
 *
 * @param {import('../../connection/base').Connection} connection - Plain I²C Connection bound to 0x58.
 */
class SGP30Minimal {
    constructor(connection) {
        this._connection = connection;
    }

    /** Wait `ms` milliseconds (overridable in tests). */
    _delay(ms) {
        return ms > 0 ? new Promise((resolve) => setTimeout(resolve, ms)) : Promise.resolve();
    }

    async _command(command, words = []) {
        const b = [(command >> 8) & 0xFF, command & 0xFF];
        for (const w of words) {
            const p = [(w >> 8) & 0xFF, w & 0xFF];
            b.push(...p, crc8(p));
        }
        await this._connection.write(Buffer.from(b));
    }

    async _readResponse(count) {
        const d = Buffer.from(await this._connection.read(3 * count));
        if (d.length !== 3 * count) throw new SGP30Error('SGP30 short read');
        const words = [];
        for (let i = 0; i < count; i++) {
            if (crc8(d.subarray(3 * i, 3 * i + 2)) !== d[3 * i + 2]) throw new SGP30Error('SGP30 CRC mismatch');
            words.push((d[3 * i] << 8) | d[3 * i + 1]);
        }
        return words;
    }

    async _readWords(command, count, delayMs) {
        await this._command(command);
        await this._delay(delayMs);
        return this._readResponse(count);
    }

    async _initAirQuality() {
        await this._command(CMD_INIT_AIR_QUALITY);
        await this._delay(INIT_MS);
    }

    /**
     * Read the serial ID (presence check) and send Init_air_quality (10 ms).
     * @returns {Promise<void>}
     * @throws {SGP30Error} On a CRC mismatch (bus errors reject from the connection).
     */
    async init() {
        await this._readWords(CMD_GET_SERIAL_ID, 3, SERIAL_MS);
        await this._initAirQuality();
    }

    /**
     * Measure the air quality (Measure_air_quality, 0x2008, 12 ms) and return CO₂eq and TVOC.
     * Call once per second; the first 15 s after Init_air_quality return 400 ppm / 0 ppb.
     * @returns {Promise<{co2eq_ppm: number, tvoc_ppb: number}>} CO₂ equivalent in ppm, TVOC in ppb.
     * @throws {SGP30Error} On a CRC mismatch or a short read (no partial values).
     */
    async read() {
        const w = await this._readWords(CMD_MEASURE_AIR_QUALITY, 2, MEASURE_MS);
        return { co2eq_ppm: w[0], tvoc_ppb: w[1] };
    }
}

/**
 * SGP30 full interface — extends SGP30Minimal with single values, the raw H₂/ethanol signals,
 * baseline read-out and restore, absolute-humidity compensation (direct or from relative
 * humidity and temperature), the self-test, feature set, serial ID, the general-call soft reset
 * and raw command access.
 *
 * @param {import('../../connection/base').Connection} connection - Plain I²C Connection bound to 0x58.
 */
class SGP30Full extends SGP30Minimal {
    /**
     * Measure and return the CO₂ equivalent (one air-quality measurement).
     * @returns {Promise<number>} CO₂eq in ppm (400–60000).
     */
    async readCo2eq() {
        return (await this.read()).co2eq_ppm;
    }

    /**
     * Measure and return the total VOC (one air-quality measurement).
     * @returns {Promise<number>} TVOC in ppb (0–60000).
     */
    async readTvoc() {
        return (await this.read()).tvoc_ppb;
    }

    /**
     * Read the raw H₂ and ethanol signals (Measure_raw_signals, 0x2050, 25 ms).
     * `ln(c / c_ref) = (s_ref - s_out) / 512`.
     * @returns {Promise<[number, number]>} `[h2Signal, ethanolSignal]` as raw 16-bit ticks.
     */
    async readRaw() {
        const w = await this._readWords(CMD_MEASURE_RAW, 2, RAW_MS);
        return [w[0], w[1]];
    }

    /**
     * Read the algorithm baseline (Get_baseline, 0x2015, 10 ms). Store it in non-volatile
     * memory and restore it with setBaseline() after the next initAirQuality().
     * @returns {Promise<[number, number]>} `[co2eq, tvoc]` baseline words.
     */
    async getBaseline() {
        const w = await this._readWords(CMD_GET_BASELINE, 2, BASELINE_MS);
        return [w[0], w[1]];
    }

    /**
     * Restore the algorithm baseline (Set_baseline, 0x201E, 10 ms). Only valid after
     * initAirQuality(). The chip takes (TVOC, CO₂eq); the driver hides the swap.
     * @param {number} co2eq - CO₂eq baseline word from getBaseline().
     * @param {number} tvoc - TVOC baseline word from getBaseline().
     * @returns {Promise<void>}
     * @throws {RangeError} If a value is not 0–0xFFFF.
     */
    async setBaseline(co2eq, tvoc) {
        if (!isInt(co2eq, 0, 0xFFFF) || !isInt(tvoc, 0, 0xFFFF)) {
            throw new RangeError('baseline values must be 0..0xFFFF');
        }
        await this._command(CMD_SET_BASELINE, [tvoc, co2eq]);
        await this._delay(BASELINE_MS);
    }

    /**
     * Set the absolute humidity for compensation (Set_humidity, 0x2061), sent as
     * `round(g/m³ × 256)` (8.8 fixed point); 0 turns the compensation off.
     * @param {number} absoluteHumidityGM3 - Absolute humidity in g/m³, 0 or 1/256–255.996.
     * @returns {Promise<void>}
     * @throws {RangeError} If the value does not fit the 8.8 word.
     */
    async setHumidity(absoluteHumidityGM3) {
        const value = absoluteHumidityGM3 >= 0 ? Math.floor(absoluteHumidityGM3 * 256 + 0.5) : -1;
        if (!isInt(value, 0, 0xFFFF)) throw new RangeError('absoluteHumidityGM3 must be 0..255.996');
        await this._command(CMD_SET_HUMIDITY, [value]);
        await this._delay(HUMIDITY_MS);
    }

    /**
     * Convert relative humidity and temperature to absolute humidity and set it.
     * Uses `216.7 × (RH/100 × 6.112 × exp(17.62 T / (243.12 + T))) / (273.15 + T)`.
     * @param {number} humidityRh - Relative humidity in %RH (0–100).
     * @param {number} temperatureC - Temperature in °C.
     * @returns {Promise<number>} The absolute humidity sent, in g/m³.
     */
    async setHumidityFromRh(humidityRh, temperatureC) {
        const ah = absoluteHumidity(humidityRh, temperatureC);
        await this.setHumidity(ah);
        return ah;
    }

    /**
     * Send Init_air_quality (0x2003, 10 ms); restarts the 15 s initialisation phase.
     * @returns {Promise<void>}
     */
    async initAirQuality() {
        await this._initAirQuality();
    }

    /**
     * Run the on-chip self-test (Measure_test, 0x2032, 220 ms). Production test — it disturbs
     * the running algorithm, so call initAirQuality() afterwards.
     * @returns {Promise<boolean>} True if the result is 0xD400.
     */
    async selfTest() {
        return (await this._readWords(CMD_MEASURE_TEST, 1, TEST_MS))[0] === SELF_TEST_PASSED;
    }

    /**
     * Read the feature-set version (0x202F, 10 ms).
     * @returns {Promise<number>} Feature-set word, e.g. 0x0020.
     */
    async featureSet() {
        return (await this._readWords(CMD_GET_FEATURE_SET, 1, FEATURE_MS))[0];
    }

    /**
     * Read the 48-bit serial ID (0x3682, 0.5 ms).
     * @returns {Promise<number>} `word0 << 32 | word1 << 16 | word2` (fits a Number exactly).
     */
    async serialId() {
        const w = await this._readWords(CMD_GET_SERIAL_ID, 3, SERIAL_MS);
        return w[0] * 2 ** 32 + w[1] * 2 ** 16 + w[2];
    }

    /**
     * Send the general-call soft reset (0x06 to address 0x00), wait 1 ms and re-run
     * initAirQuality(). The reset reaches every device on the bus that supports the general
     * call — use a dedicated bus.
     * @param {import('../../connection/base').Connection} generalCall - Plain Connection bound to I²C address 0x00.
     * @returns {Promise<void>}
     * @throws {SGP30Error} If no general-call connection is given.
     */
    async softReset(generalCall) {
        if (!generalCall) throw new SGP30Error('SGP30 soft reset needs a connection bound to address 0x00');
        await generalCall.write(Buffer.from([GENERAL_CALL_RESET]));
        await this._delay(RESET_MS);
        await this._initAirQuality();
    }

    /**
     * Raw read: write a 16-bit command, wait 10 ms, read one CRC-checked word.
     * @param {number} command - 16-bit command code.
     * @returns {Promise<number>} The response word.
     * @throws {RangeError} If command is not 0–0xFFFF.
     * @throws {SGP30Error} On a CRC mismatch.
     */
    async readWord(command) {
        if (!isInt(command, 0, 0xFFFF)) throw new RangeError('command must be 0..0xFFFF');
        return (await this._readWords(command, 1, CMD_MS))[0];
    }

    /**
     * Raw write: a 16-bit command followed by parameter words, each with its CRC appended by
     * the driver; waits 10 ms.
     * @param {number} command - 16-bit command code.
     * @param {Buffer|number[]} [data] - Parameter bytes without CRCs, an even number.
     * @returns {Promise<void>}
     * @throws {RangeError} If command is not 0–0xFFFF or data has an odd length.
     */
    async writeCommand(command, data = []) {
        if (!isInt(command, 0, 0xFFFF)) throw new RangeError('command must be 0..0xFFFF');
        const d = Buffer.from(data);
        if (d.length % 2) throw new RangeError('data must hold whole 16-bit words');
        const words = [];
        for (let i = 0; i < d.length; i += 2) words.push((d[i] << 8) | d[i + 1]);
        await this._command(command, words);
        await this._delay(CMD_MS);
    }
}

module.exports = { SGP30Minimal, SGP30Full, SGP30Error, crc8, absoluteHumidity };
