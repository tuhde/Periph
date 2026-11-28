'use strict';

/*
 * SCD30 NDIR CO₂, temperature and humidity sensor module (Sensirion).
 *
 * Command protocol on I²C (fixed address 0x61): a 16-bit command is written MSB first,
 * optionally followed by a 16-bit argument and its CRC-8; a response is read in a separate
 * transaction at least 3 ms later as 16-bit words, each followed by a CRC-8 (polynomial 0x31,
 * init 0xFF). There is no register file, so the driver uses a plain Connection. The module
 * stretches SCL for up to about 150 ms; the I²C master must support clock stretching (lower
 * the bus to 50 kHz otherwise). Settings written by the setters are stored in non-volatile
 * memory and never rewritten by init().
 */

const CMD_START = 0x0010;
const CMD_STOP = 0x0104;
const CMD_INTERVAL = 0x4600;
const CMD_DATA_READY = 0x0202;
const CMD_READ_MEASUREMENT = 0x0300;
const CMD_ASC = 0x5306;
const CMD_FRC = 0x5204;
const CMD_TEMPERATURE_OFFSET = 0x5403;
const CMD_ALTITUDE = 0x5102;
const CMD_FIRMWARE = 0xD100;
const CMD_SOFT_RESET = 0xD304;

const _sleep = (ms) => (ms > 0 ? new Promise((resolve) => setTimeout(resolve, ms)) : Promise.resolve());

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

/** SCD30 data error: CRC mismatch, short read or no new measurement within the timeout. */
class SCD30Error extends Error {
    constructor(message) {
        super(message);
        this.name = 'SCD30Error';
    }
}

const isInt = (v, lo, hi) => Number.isInteger(v) && v >= lo && v <= hi;

/**
 * SCD30 CO₂ sensor module — minimal interface.
 *
 * `init()` reads the firmware version (presence check) and the stored measurement interval,
 * then starts the continuous measurement without pressure compensation; `read()` waits for
 * the next sample. Module defaults: interval 2 s, ASC off, no altitude or pressure
 * compensation, temperature offset 0. The constructor does not touch the bus.
 *
 * @param {import('../../connection/base').Connection} connection - Plain I²C Connection bound
 *   to 0x61 (the master must support clock stretching).
 */
class SCD30Minimal {
    constructor(connection) {
        this._connection = connection;
        this._interval = 2;
        this._pressurePa = 0;
        this._running = false;
        this._readDelayMs = 3;
        this._pollMs = 100;
        this._marginMs = 1000;
        this._resetMs = 2000;
    }

    _frame(command, argument) {
        const b = [(command >> 8) & 0xFF, command & 0xFF];
        if (argument !== undefined) {
            const a = [(argument >> 8) & 0xFF, argument & 0xFF];
            b.push(...a, crc8(a));
        }
        return Buffer.from(b);
    }

    async _command(command, argument) {
        await this._connection.write(this._frame(command, argument));
    }

    async _readWords(command, count) {
        await this._command(command);
        await _sleep(this._readDelayMs);
        const d = Buffer.from(await this._connection.read(3 * count));
        if (d.length !== 3 * count) throw new SCD30Error('SCD30 short read');
        const words = [];
        for (let i = 0; i < count; i++) {
            if (crc8(d.subarray(3 * i, 3 * i + 2)) !== d[3 * i + 2]) throw new SCD30Error('SCD30 CRC mismatch');
            words.push((d[3 * i] << 8) | d[3 * i + 1]);
        }
        return words;
    }

    async _start(pressurePa) {
        await this._command(CMD_START, pressurePa ? Math.floor((pressurePa + 50) / 100) : 0);
        this._pressurePa = pressurePa;
        this._running = true;
    }

    async _dataReady() {
        return (await this._readWords(CMD_DATA_READY, 1))[0] === 1;
    }

    async _readMeasurement() {
        const w = await this._readWords(CMD_READ_MEASUREMENT, 6);
        const b = Buffer.alloc(12);
        w.forEach((v, i) => b.writeUInt16BE(v, 2 * i));
        return [b.readFloatBE(0), b.readFloatBE(4), b.readFloatBE(8)];
    }

    /**
     * Read the firmware version and the stored interval, then start the continuous measurement.
     * @returns {Promise<void>}
     * @throws {SCD30Error} On a CRC mismatch (bus errors reject from the connection).
     */
    async init() {
        await this._readWords(CMD_FIRMWARE, 1);
        const interval = (await this._readWords(CMD_INTERVAL, 1))[0];
        this._interval = interval >= 2 && interval <= 1800 ? interval : 2;
        await this._start(0);
    }

    /**
     * Wait for the next sample and return CO₂, temperature and humidity.
     *
     * Polls the data-ready status every 100 ms for up to the measurement interval plus 1 s,
     * reads the 18-byte measurement and verifies all six CRCs.
     * @returns {Promise<{co2_ppm: number, temperature_c: number, humidity_rh: number}>} CO₂ in
     *   ppm, °C, %RH.
     * @throws {SCD30Error} On a timeout or a CRC mismatch (no partial values).
     */
    async read() {
        const start = Date.now();
        const timeout = this._interval * 1000 + this._marginMs;
        while (!(await this._dataReady())) {
            if (Date.now() - start >= timeout) throw new SCD30Error(`SCD30 no new measurement within ${timeout} ms`);
            await _sleep(this._pollMs);
        }
        const [co2, t, rh] = await this._readMeasurement();
        return { co2_ppm: co2, temperature_c: t, humidity_rh: rh };
    }
}

/**
 * SCD30 full interface — extends SCD30Minimal with single values, the data-ready status,
 * start/stop with ambient-pressure compensation, the measurement interval, automatic
 * self-calibration, forced recalibration, the temperature offset, altitude compensation, the
 * firmware version, soft reset and raw command access.
 *
 * @param {import('../../connection/base').Connection} connection - Plain I²C Connection bound to 0x61.
 */
class SCD30Full extends SCD30Minimal {
    /**
     * Wait for a fresh sample and return the CO₂ concentration.
     * @returns {Promise<number>} CO₂ in ppm.
     */
    async readCo2() {
        return (await this.read()).co2_ppm;
    }

    /**
     * Wait for a fresh sample and return the temperature (offset applied).
     * @returns {Promise<number>} Temperature in °C.
     */
    async readTemperature() {
        return (await this.read()).temperature_c;
    }

    /**
     * Wait for a fresh sample and return the relative humidity.
     * @returns {Promise<number>} Relative humidity in %RH.
     */
    async readHumidity() {
        return (await this.read()).humidity_rh;
    }

    /**
     * Data-ready status (0x0202).
     * @returns {Promise<boolean>} True when a new measurement can be read.
     */
    async dataReady() {
        return this._dataReady();
    }

    /**
     * Read the current measurement without waiting (0x0300); call after `dataReady()`.
     * @returns {Promise<number[]>} `[co2_ppm, temperature_c, humidity_rh]`.
     * @throws {SCD30Error} On a CRC mismatch.
     */
    async readMeasurement() {
        return this._readMeasurement();
    }

    /**
     * Start the continuous measurement (0x0010).
     * @param {number} [pressurePa=0] - Ambient pressure in Pa (70000–140000) for pressure
     *   compensation, or 0 to disable it; sent as mbar rounded to the nearest 100 Pa.
     * @returns {Promise<void>}
     * @throws {RangeError} For an out-of-range pressure (before any bus traffic).
     */
    async start(pressurePa = 0) {
        if (pressurePa !== 0 && !isInt(pressurePa, 70000, 140000)) {
            throw new RangeError('pressurePa must be 0 or 70000..140000');
        }
        await this._start(pressurePa);
    }

    /**
     * Stop the continuous measurement (0x0104).
     * @returns {Promise<void>}
     */
    async stop() {
        await this._command(CMD_STOP);
        this._running = false;
    }

    /**
     * Set the measurement interval (0x4600, stored in non-volatile memory).
     * @param {number} seconds - Interval, 2–1800 s.
     * @returns {Promise<void>}
     * @throws {RangeError} If out of range.
     */
    async setInterval(seconds) {
        if (!isInt(seconds, 2, 1800)) throw new RangeError('seconds must be 2..1800');
        await this._command(CMD_INTERVAL, seconds);
        this._interval = seconds;
    }

    /**
     * Read the measurement interval.
     * @returns {Promise<number>} Interval in s.
     */
    async getInterval() {
        return (await this._readWords(CMD_INTERVAL, 1))[0];
    }

    /**
     * Enable or disable automatic self-calibration (0x5306); ASC needs fresh air weekly.
     * @param {boolean} enabled - True to enable.
     * @returns {Promise<void>}
     */
    async setAutoCalibration(enabled) {
        await this._command(CMD_ASC, enabled ? 1 : 0);
    }

    /**
     * Read the automatic self-calibration state.
     * @returns {Promise<boolean>} True when ASC is active.
     */
    async getAutoCalibration() {
        return (await this._readWords(CMD_ASC, 1))[0] === 1;
    }

    /**
     * Apply a forced recalibration (0x5204) after ≥ 2 minutes at the reference concentration.
     * @param {number} ppm - Reference CO₂ concentration, 400–2000 ppm.
     * @returns {Promise<void>}
     * @throws {RangeError} If out of range.
     */
    async setForcedCalibration(ppm) {
        if (!isInt(ppm, 400, 2000)) throw new RangeError('ppm must be 400..2000');
        await this._command(CMD_FRC, ppm);
    }

    /**
     * Read the forced recalibration reference value.
     * @returns {Promise<number>} Reference CO₂ in ppm (default 400).
     */
    async getForcedCalibration() {
        return (await this._readWords(CMD_FRC, 1))[0];
    }

    /**
     * Set the temperature offset for self-heating (0x5403, 0.01 K units).
     * @param {number} kelvin - Offset 0–655.35 K, rounded to 0.01 K; a positive offset lowers
     *   the reported temperature.
     * @returns {Promise<void>}
     * @throws {RangeError} If out of range.
     */
    async setTemperatureOffset(kelvin) {
        const value = Math.floor(kelvin * 100 + 0.5);
        if (!(kelvin >= 0) || !isInt(value, 0, 0xFFFF)) throw new RangeError('kelvin must be 0..655.35');
        await this._command(CMD_TEMPERATURE_OFFSET, value);
    }

    /**
     * Read the temperature offset.
     * @returns {Promise<number>} Offset in K.
     */
    async getTemperatureOffset() {
        return (await this._readWords(CMD_TEMPERATURE_OFFSET, 1))[0] / 100;
    }

    /**
     * Set the altitude compensation (0x5102); overridden by a non-zero start pressure.
     * @param {number} metres - Altitude above sea level, 0–65535 m.
     * @returns {Promise<void>}
     * @throws {RangeError} If out of range.
     */
    async setAltitude(metres) {
        if (!isInt(metres, 0, 0xFFFF)) throw new RangeError('metres must be 0..65535');
        await this._command(CMD_ALTITUDE, metres);
    }

    /**
     * Read the altitude compensation.
     * @returns {Promise<number>} Altitude in m.
     */
    async getAltitude() {
        return (await this._readWords(CMD_ALTITUDE, 1))[0];
    }

    /**
     * Read the firmware version (0xD100).
     * @returns {Promise<number[]>} `[major, minor]`.
     */
    async firmwareVersion() {
        const w = (await this._readWords(CMD_FIRMWARE, 1))[0];
        return [w >> 8, w & 0xFF];
    }

    /**
     * Restart the module (0xD304), wait 2 s and restart a running measurement with the same
     * ambient pressure. Stored settings survive.
     * @returns {Promise<void>}
     */
    async softReset() {
        await this._command(CMD_SOFT_RESET);
        await _sleep(this._resetMs);
        if (this._running) await this._start(this._pressurePa);
    }

    /**
     * Raw read: write a 16-bit command, wait 3 ms and read one CRC-checked word.
     * @param {number} command - 16-bit command code.
     * @returns {Promise<number>} The response word.
     * @throws {RangeError} If command is not 0–0xFFFF.
     * @throws {SCD30Error} On a CRC mismatch.
     */
    async readWord(command) {
        if (!isInt(command, 0, 0xFFFF)) throw new RangeError('command must be 0..0xFFFF');
        return (await this._readWords(command, 1))[0];
    }

    /**
     * Raw write: a 16-bit command with a 16-bit argument and its CRC.
     * @param {number} command - 16-bit command code.
     * @param {number} value - 16-bit argument.
     * @returns {Promise<void>}
     * @throws {RangeError} If command or value is not 0–0xFFFF.
     */
    async writeWord(command, value) {
        if (!isInt(command, 0, 0xFFFF) || !isInt(value, 0, 0xFFFF)) {
            throw new RangeError('command and value must be 0..0xFFFF');
        }
        await this._command(command, value);
    }
}

module.exports = { SCD30Minimal, SCD30Full, SCD30Error, crc8 };
