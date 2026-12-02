'use strict';

/*
 * SGP40 MOx VOC sensor (Sensirion) — raw signal and VOC Index.
 *
 * Command protocol on I²C (fixed address 0x59): a 16-bit command is written MSB first,
 * optionally followed by parameter words each with a CRC-8 (polynomial 0x31, init 0xFF);
 * commands themselves carry no CRC. The response is read in a separate transaction after the
 * measurement duration as 16-bit words, each followed by a CRC-8. There is no register file,
 * so the driver uses a plain Connection.
 *
 * The VOC Index (1–500, 100 = typical) is computed by the Gas Index Algorithm, ported from
 * Sensirion's open-source reference implementation
 * (https://github.com/Sensirion/gas-index-algorithm, version 3.2.0):
 *
 *   Copyright (c) 2022, Sensirion AG. All rights reserved.
 *   BSD 3-Clause License — redistribution and use in source and binary forms, with or without
 *   modification, are permitted provided that the copyright notice, the list of conditions and
 *   the disclaimer of the BSD 3-Clause License are retained; the name of Sensirion AG may not
 *   be used to endorse derived products without permission.
 *
 * The algorithm assumes one sample per second; the caller owns that cadence.
 */

const CMD_MEASURE_RAW = 0x260F;
const CMD_SELF_TEST = 0x280E;
const CMD_HEATER_OFF = 0x3615;
const CMD_GET_SERIAL_NUMBER = 0x3682;
const GENERAL_CALL_RESET = 0x06;
const SELF_TEST_PASSED = 0xD4;

const MEASURE_MS = 30;
const SELF_TEST_MS = 320;
const SHORT_MS = 1;
const RESET_MS = 1;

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

/** SGP40 error: a CRC mismatch, a short read or a missing general-call connection. */
class SGP40Error extends Error {
    constructor(message) {
        super(message);
        this.name = 'SGP40Error';
    }
}

const isInt = (v, lo, hi) => Number.isInteger(v) && v >= lo && v <= hi;

const INITIAL_BLACKOUT = 45;
const INDEX_GAIN = 230;
const SRAW_STD_INITIAL = 50;
const SRAW_STD_BONUS = 220;
const TAU_INITIAL_MEAN = 20;
const INIT_DURATION_MEAN = 3600 * 0.75;
const INIT_TRANSITION_MEAN = 0.01;
const TAU_INITIAL_VARIANCE = 2500;
const INIT_DURATION_VARIANCE = 3600 * 1.45;
const INIT_TRANSITION_VARIANCE = 0.01;
const GATING_THRESHOLD = 340;
const GATING_THRESHOLD_INITIAL = 510;
const GATING_THRESHOLD_TRANSITION = 0.09;
const GATING_MAX_DURATION_MINUTES = 60 * 3;
const GATING_MAX_RATIO = 0.3;
const SIGMOID_L = 500;
const SIGMOID_K = -0.0065;
const SIGMOID_X0 = 213;
const INDEX_OFFSET = 100;
const LP_TAU_FAST = 20;
const LP_TAU_SLOW = 500;
const LP_ALPHA = -0.2;
const SRAW_MINIMUM = 20000;
const TAU_MEAN_HOURS = 12;
const TAU_VARIANCE_HOURS = 12;
const GAMMA_SCALING = 64;
const ADDITIONAL_GAMMA_MEAN_SCALING = 8;
const FIX16_MAX = 32767;

function sigmoid(k, x0, sample) {
    const x = k * (sample - x0);
    if (x < -50) return 1;
    if (x > 50) return 0;
    return 1 / (1 + Math.exp(x));
}

/**
 * Sensirion Gas Index Algorithm (VOC variant, default tuning): index 100 = typical indoor
 * level, learning time 12 h, the first 46 samples (initial blackout) return 0. Port of the
 * reference implementation (BSD 3-Clause, Copyright (c) 2022 Sensirion AG).
 */
class GasIndexAlgorithm {
    constructor() {
        this.reset();
    }

    /** Re-initialise all algorithm state (drops the learned baseline). */
    reset() {
        this._interval = 1;
        this._uptime = 0;
        this._sraw = 0;
        this._gasIndex = 0;
        this._initialized = false;
        this._mean = 0;
        this._srawOffset = 0;
        this._std = SRAW_STD_INITIAL;
        const h = this._interval / 3600;
        this._gammaMean = (ADDITIONAL_GAMMA_MEAN_SCALING * GAMMA_SCALING * h) / (TAU_MEAN_HOURS + h);
        this._gammaVariance = (GAMMA_SCALING * h) / (TAU_VARIANCE_HOURS + h);
        this._gammaInitialMean = (ADDITIONAL_GAMMA_MEAN_SCALING * GAMMA_SCALING * this._interval) /
            (TAU_INITIAL_MEAN + this._interval);
        this._gammaInitialVariance = (GAMMA_SCALING * this._interval) / (TAU_INITIAL_VARIANCE + this._interval);
        this._gMean = 0;
        this._gVariance = 0;
        this._uptimeGamma = 0;
        this._uptimeGating = 0;
        this._gatingDurationMinutes = 0;
        this._moxStd = this._std;
        this._moxMean = this._mean + this._srawOffset;
        this._a1 = this._interval / (LP_TAU_FAST + this._interval);
        this._a2 = this._interval / (LP_TAU_SLOW + this._interval);
        this._lpInitialized = false;
        this._x1 = this._x2 = this._x3 = 0;
    }

    _calculateGamma() {
        const limit = FIX16_MAX - this._interval;
        if (this._uptimeGamma < limit) this._uptimeGamma += this._interval;
        if (this._uptimeGating < limit) this._uptimeGating += this._interval;
        const sigmoidGammaMean = sigmoid(INIT_TRANSITION_MEAN, INIT_DURATION_MEAN, this._uptimeGamma);
        const gammaMean = this._gammaMean + (this._gammaInitialMean - this._gammaMean) * sigmoidGammaMean;
        const gatingThresholdMean = GATING_THRESHOLD + (GATING_THRESHOLD_INITIAL - GATING_THRESHOLD) *
            sigmoid(INIT_TRANSITION_MEAN, INIT_DURATION_MEAN, this._uptimeGating);
        const sigmoidGatingMean = sigmoid(GATING_THRESHOLD_TRANSITION, gatingThresholdMean, this._gasIndex);
        this._gMean = sigmoidGatingMean * gammaMean;
        const sigmoidGammaVariance = sigmoid(INIT_TRANSITION_VARIANCE, INIT_DURATION_VARIANCE, this._uptimeGamma);
        const gammaVariance = this._gammaVariance +
            (this._gammaInitialVariance - this._gammaVariance) * (sigmoidGammaVariance - sigmoidGammaMean);
        const gatingThresholdVariance = GATING_THRESHOLD + (GATING_THRESHOLD_INITIAL - GATING_THRESHOLD) *
            sigmoid(INIT_TRANSITION_VARIANCE, INIT_DURATION_VARIANCE, this._uptimeGating);
        const sigmoidGatingVariance = sigmoid(GATING_THRESHOLD_TRANSITION, gatingThresholdVariance, this._gasIndex);
        this._gVariance = sigmoidGatingVariance * gammaVariance;
        this._gatingDurationMinutes += (this._interval / 60) *
            ((1 - sigmoidGatingMean) * (1 + GATING_MAX_RATIO) - GATING_MAX_RATIO);
        if (this._gatingDurationMinutes < 0) this._gatingDurationMinutes = 0;
        if (this._gatingDurationMinutes > GATING_MAX_DURATION_MINUTES) this._uptimeGating = 0;
    }

    _estimatorProcess(sraw) {
        if (!this._initialized) {
            this._initialized = true;
            this._srawOffset = sraw;
            this._mean = 0;
            return;
        }
        if (this._mean >= 100 || this._mean <= -100) {
            this._srawOffset += this._mean;
            this._mean = 0;
        }
        sraw -= this._srawOffset;
        this._calculateGamma();
        const delta = (sraw - this._mean) / GAMMA_SCALING;
        const c = delta < 0 ? this._std - delta : this._std + delta;
        let scaling = 1;
        if (c > 1440) scaling = (c / 1440) * (c / 1440);
        this._std = Math.sqrt(scaling * (GAMMA_SCALING - this._gVariance)) *
            Math.sqrt(this._std * (this._std / (GAMMA_SCALING * scaling)) +
                (this._gVariance * delta / scaling) * delta);
        this._mean += (this._gMean * delta) / ADDITIONAL_GAMMA_MEAN_SCALING;
    }

    _sigmoidScaled(sample) {
        const x = SIGMOID_K * (sample - SIGMOID_X0);
        if (x < -50) return SIGMOID_L;
        if (x > 50) return 0;
        if (sample >= 0) {
            // the VOC offset default (100) is not 1, so shift = (L - 5 * offset) / 4 = 0
            const shift = (SIGMOID_L - 5 * INDEX_OFFSET) / 4;
            return (SIGMOID_L + shift) / (1 + Math.exp(x)) - shift;
        }
        return SIGMOID_L / (1 + Math.exp(x));
    }

    _lowpass(sample) {
        if (!this._lpInitialized) {
            this._x1 = this._x2 = this._x3 = sample;
            this._lpInitialized = true;
        }
        this._x1 = (1 - this._a1) * this._x1 + this._a1 * sample;
        this._x2 = (1 - this._a2) * this._x2 + this._a2 * sample;
        const delta = Math.abs(this._x1 - this._x2);
        const tau = (LP_TAU_SLOW - LP_TAU_FAST) * Math.exp(LP_ALPHA * delta) + LP_TAU_FAST;
        const a3 = this._interval / (this._interval + tau);
        this._x3 = (1 - a3) * this._x3 + a3 * sample;
        return this._x3;
    }

    /**
     * Feed one raw sample (one per second) and return the VOC Index.
     * @param {number} sraw - SRAW_VOC ticks (0–65535).
     * @returns {number} 0 during the initial blackout (first 46 samples), otherwise 1–500.
     */
    process(sraw) {
        if (this._uptime <= INITIAL_BLACKOUT) {
            this._uptime += this._interval;
        } else {
            if (sraw > 0 && sraw < 65000) {
                if (sraw < SRAW_MINIMUM + 1) sraw = SRAW_MINIMUM + 1;
                else if (sraw > SRAW_MINIMUM + 32767) sraw = SRAW_MINIMUM + 32767;
                this._sraw = sraw - SRAW_MINIMUM;
            }
            const model = ((this._sraw - this._moxMean) / (-1 * (this._moxStd + SRAW_STD_BONUS))) * INDEX_GAIN;
            this._gasIndex = this._sigmoidScaled(model);
            this._gasIndex = this._lowpass(this._gasIndex);
            if (this._gasIndex < 0.5) this._gasIndex = 0.5;
            if (this._sraw > 0) {
                this._estimatorProcess(this._sraw);
                this._moxStd = this._std;
                this._moxMean = this._mean + this._srawOffset;
            }
        }
        return Math.floor(this._gasIndex + 0.5);
    }
}

/**
 * Convert relative humidity and temperature to the two 16-bit tick words.
 * @param {number|null|undefined} humidityRh - %RH (clamped to 0–100).
 * @param {number|null|undefined} temperatureC - °C (clamped to -45–130).
 * @returns {number[]} `[rhTicks, tTicks]`; the defaults (50 %RH, 25 °C) when both are null.
 * @throws {RangeError} If only one of the two values is given.
 */
function compensationWords(humidityRh, temperatureC) {
    const noRh = humidityRh === null || humidityRh === undefined;
    const noT = temperatureC === null || temperatureC === undefined;
    if (noRh && noT) return [0x8000, 0x6666];
    if (noRh || noT) throw new RangeError('humidityRh and temperatureC must be given together');
    const rh = Math.min(Math.max(humidityRh, 0), 100);
    const t = Math.min(Math.max(temperatureC, -45), 130);
    return [Math.floor((rh * 65535) / 100 + 0.5), Math.floor(((t + 45) * 65535) / 175 + 0.5)];
}

/**
 * SGP40 VOC sensor — minimal interface.
 *
 * `init()` reads the 48-bit serial number (presence check); no measurement is started (the
 * hotplate starts with the first `read()`). Call `read()` once per second. Defaults:
 * compensation 50 %RH / 25 °C, Gas Index Algorithm with default tuning. The constructor does
 * not touch the bus.
 *
 * @param {import('../../connection/base').Connection} connection - Plain I²C Connection bound to 0x59.
 */
class SGP40Minimal {
    constructor(connection) {
        this._connection = connection;
        this._algorithm = new GasIndexAlgorithm();
        this._humidity = null;
        this._temperature = null;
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
        if (d.length !== 3 * count) throw new SGP40Error('SGP40 short read');
        const words = [];
        for (let i = 0; i < count; i++) {
            if (crc8(d.subarray(3 * i, 3 * i + 2)) !== d[3 * i + 2]) throw new SGP40Error('SGP40 CRC mismatch');
            words.push((d[3 * i] << 8) | d[3 * i + 1]);
        }
        return words;
    }

    async _readWords(command, count, delayMs, words = []) {
        await this._command(command, words);
        await this._delay(delayMs);
        return this._readResponse(count);
    }

    async _measureRaw(humidityRh, temperatureC) {
        const words = compensationWords(humidityRh, temperatureC);
        return (await this._readWords(CMD_MEASURE_RAW, 1, MEASURE_MS, words))[0];
    }

    /**
     * Read the serial number (presence check). No measurement is started.
     * @returns {Promise<void>}
     * @throws {SGP40Error} On a CRC mismatch (bus errors reject from the connection).
     */
    async init() {
        await this._readWords(CMD_GET_SERIAL_NUMBER, 3, SHORT_MS);
    }

    /**
     * Measure the VOC signal (0x260F with the stored compensation, 30 ms) and return the raw
     * ticks and the VOC Index. Call once per second; the first 46 samples (initial blackout)
     * report a VOC Index of 0.
     * @returns {Promise<{voc_raw: number, voc_index: number}>} Raw ticks and VOC Index (0 or 1–500).
     * @throws {SGP40Error} On a CRC mismatch or a short read (the algorithm is not advanced).
     */
    async read() {
        const raw = await this._measureRaw(this._humidity, this._temperature);
        return { voc_raw: raw, voc_index: this._algorithm.process(raw) };
    }
}

/**
 * SGP40 full interface — extends SGP40Minimal with raw and index reads that take live
 * humidity/temperature, algorithm reset, stored compensation, the self-test, heater off, the
 * serial number, the general-call soft reset and raw command access.
 *
 * @param {import('../../connection/base').Connection} connection - Plain I²C Connection bound to 0x59.
 */
class SGP40Full extends SGP40Minimal {
    /**
     * Read one raw VOC signal (0x260F, 30 ms). With both arguments the compensation is enabled
     * for this measurement; with neither the stored compensation (default 50 %RH / 25 °C) is
     * sent. The Gas Index Algorithm is not advanced.
     * @param {number|null} [humidityRh] - Relative humidity in %RH (0–100).
     * @param {number|null} [temperatureC] - Temperature in °C (-45–130).
     * @returns {Promise<number>} SRAW_VOC ticks (0–65535).
     * @throws {RangeError} If only one of the two arguments is given.
     * @throws {SGP40Error} On a CRC mismatch or a short read.
     */
    async readRaw(humidityRh = null, temperatureC = null) {
        if (humidityRh === null && temperatureC === null) {
            humidityRh = this._humidity;
            temperatureC = this._temperature;
        }
        return this._measureRaw(humidityRh, temperatureC);
    }

    /**
     * Read one raw sample and return the VOC Index (advances the algorithm once).
     * @param {number|null} [humidityRh] - Relative humidity in %RH, or null for the stored/default value.
     * @param {number|null} [temperatureC] - Temperature in °C, or null for the stored/default value.
     * @returns {Promise<number>} VOC Index — 0 during the initial blackout, otherwise 1–500.
     * @throws {RangeError} If only one of the two arguments is given.
     * @throws {SGP40Error} On a CRC mismatch or a short read.
     */
    async readVocIndex(humidityRh = null, temperatureC = null) {
        return this._algorithm.process(await this.readRaw(humidityRh, temperatureC));
    }

    /** Re-initialise the Gas Index Algorithm (drops the learned baseline; the blackout restarts). */
    resetAlgorithm() {
        this._algorithm.reset();
    }

    /**
     * Store the compensation used by later read/readRaw/readVocIndex calls.
     * @param {number|null} humidityRh - Relative humidity in %RH, or null for the defaults.
     * @param {number|null} temperatureC - Temperature in °C, or null for the defaults.
     * @throws {RangeError} If only one of the two arguments is null.
     */
    setCompensation(humidityRh, temperatureC) {
        if ((humidityRh === null || humidityRh === undefined) !== (temperatureC === null || temperatureC === undefined)) {
            throw new RangeError('humidityRh and temperatureC must be given together');
        }
        this._humidity = humidityRh === undefined ? null : humidityRh;
        this._temperature = temperatureC === undefined ? null : temperatureC;
    }

    /**
     * Run the hotplate/MOX self-test (0x280E, 320 ms).
     * @returns {Promise<boolean>} True if the result byte is 0xD4 (all tests passed).
     */
    async selfTest() {
        return ((await this._readWords(CMD_SELF_TEST, 1, SELF_TEST_MS))[0] >> 8) === SELF_TEST_PASSED;
    }

    /**
     * Turn the hotplate off (0x3615); the next measurement restarts it (allow warm-up).
     * @returns {Promise<void>}
     */
    async heaterOff() {
        await this._command(CMD_HEATER_OFF);
        await this._delay(SHORT_MS);
    }

    /**
     * Read the 48-bit serial number (0x3682).
     * @returns {Promise<number>} `word0 << 32 | word1 << 16 | word2` (fits a Number exactly).
     */
    async serialNumber() {
        const w = await this._readWords(CMD_GET_SERIAL_NUMBER, 3, SHORT_MS);
        return w[0] * 2 ** 32 + w[1] * 2 ** 16 + w[2];
    }

    /**
     * Send the general-call soft reset (0x06 to address 0x00), wait 1 ms and clear the
     * algorithm state. The reset reaches every device on the bus that supports the general
     * call — use a dedicated bus.
     * @param {import('../../connection/base').Connection} generalCall - Plain Connection bound to I²C address 0x00.
     * @returns {Promise<void>}
     * @throws {SGP40Error} If no general-call connection is given.
     */
    async softReset(generalCall) {
        if (!generalCall) throw new SGP40Error('SGP40 soft reset needs a connection bound to address 0x00');
        await generalCall.write(Buffer.from([GENERAL_CALL_RESET]));
        await this._delay(RESET_MS);
        this._algorithm.reset();
    }

    /**
     * Raw read: write a 16-bit command, wait 30 ms, read one CRC-checked word.
     * @param {number} command - 16-bit command code.
     * @returns {Promise<number>} The response word.
     * @throws {RangeError} If command is not 0–0xFFFF.
     * @throws {SGP40Error} On a CRC mismatch.
     */
    async readWord(command) {
        if (!isInt(command, 0, 0xFFFF)) throw new RangeError('command must be 0..0xFFFF');
        return (await this._readWords(command, 1, MEASURE_MS))[0];
    }

    /**
     * Raw write: a 16-bit command followed by parameter words, each with its CRC appended by
     * the driver; waits 1 ms.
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
        await this._delay(SHORT_MS);
    }
}

module.exports = { SGP40Minimal, SGP40Full, SGP40Error, GasIndexAlgorithm, crc8 };
