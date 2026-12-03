'use strict';

/*
 * SPS30 laser particulate matter sensor (Sensirion) — I²C driver.
 *
 * Pointer protocol on I²C (fixed address 0x69, SEL tied to GND before power-up): a 16-bit
 * pointer address is written MSB first ("set pointer"), optionally followed by data words each
 * with a CRC-8 (polynomial 0x31, init 0xFF); a read returns 16-bit words, each followed by a
 * CRC-8. The pointer itself carries no CRC. There is no register file, so the driver uses a
 * plain Connection.
 *
 * In measurement mode the module delivers one sample per second: mass concentrations PM1.0,
 * PM2.5, PM4.0, PM10 (µg/m³), cumulative number concentrations PM0.5 … PM10 (1/cm³) and the
 * typical particle size (µm), each a big-endian IEEE-754 float.
 */

const PTR_START_MEASUREMENT = 0x0010;
const PTR_STOP_MEASUREMENT = 0x0104;
const PTR_READ_DATA_READY = 0x0202;
const PTR_READ_MEASURED_VALUES = 0x0300;
const PTR_AUTO_CLEANING_INTERVAL = 0x8004;
const PTR_START_FAN_CLEANING = 0x5607;
const PTR_ARTICLE_CODE = 0xD025;
const PTR_SERIAL_NUMBER = 0xD033;
const PTR_RESET = 0xD304;

const MEASUREMENT_MODE = 0x0300;   // data bytes 0x03 (mode), 0x00 (dummy)
const COMMAND_MS = 20;
const RESET_MS = 100;
const FAN_CLEANING_MS = 10000;
const POLL_MS = 100;
const POLL_COUNT = 40;             // 1 s sampling interval + 3 s margin
const STRING_WORDS = 16;           // 32 characters, 2 per word + CRC

const MASS_KEYS = ['pm1_0', 'pm2_5', 'pm4_0', 'pm10'];
const NUMBER_KEYS = ['nc0_5', 'nc1_0', 'nc2_5', 'nc4_0', 'nc10'];
const ALL_KEYS = [...MASS_KEYS, ...NUMBER_KEYS, 'typical_size_um'];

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

/** SPS30 error: a CRC mismatch, a short read or a data-ready timeout. */
class SPS30Error extends Error {
    constructor(message) {
        super(message);
        this.name = 'SPS30Error';
    }
}

const isInt = (v, lo, hi) => Number.isInteger(v) && v >= lo && v <= hi;

/**
 * SPS30 particulate matter sensor — minimal interface.
 *
 * `init()` reads the article code (presence check) and starts the measurement (the fan starts;
 * first valid values after < 8 s). `read()` waits for the next sample and returns the four mass
 * concentrations. Defaults: measurement mode on, auto-cleaning interval left at the stored
 * value (default 7 days, not rewritten). The constructor does not touch the bus.
 *
 * @param {import('../../connection/base').Connection} connection - Plain I²C Connection bound to 0x69.
 */
class SPS30Minimal {
    constructor(connection) {
        this._connection = connection;
    }

    /** Wait `ms` milliseconds (overridable in tests). */
    _delay(ms) {
        return ms > 0 ? new Promise((resolve) => setTimeout(resolve, ms)) : Promise.resolve();
    }

    async _writePointer(pointer, words = []) {
        const b = [(pointer >> 8) & 0xFF, pointer & 0xFF];
        for (const w of words) {
            const p = [(w >> 8) & 0xFF, w & 0xFF];
            b.push(...p, crc8(p));
        }
        await this._connection.write(Buffer.from(b));
    }

    async _command(pointer, words = []) {
        await this._writePointer(pointer, words);
        await this._delay(COMMAND_MS);
    }

    /** Set the pointer and read `count` CRC-checked words; returns their data bytes. */
    async _readBytes(pointer, count) {
        await this._writePointer(pointer);
        const d = Buffer.from(await this._connection.read(3 * count));
        if (d.length !== 3 * count) throw new SPS30Error('SPS30 short read');
        const out = Buffer.alloc(2 * count);
        for (let i = 0; i < count; i++) {
            if (crc8(d.subarray(3 * i, 3 * i + 2)) !== d[3 * i + 2]) throw new SPS30Error('SPS30 CRC mismatch');
            out[2 * i] = d[3 * i];
            out[2 * i + 1] = d[3 * i + 1];
        }
        return out;
    }

    async _readString(pointer) {
        const raw = await this._readBytes(pointer, STRING_WORDS);
        const end = raw.indexOf(0);
        return raw.subarray(0, end >= 0 ? end : raw.length).toString('ascii');
    }

    async _isReady() {
        return (await this._readBytes(PTR_READ_DATA_READY, 1))[1] === 0x01;
    }

    async _waitReady() {
        for (let i = 0; i < POLL_COUNT; i++) {
            if (await this._isReady()) return;
            await this._delay(POLL_MS);
        }
        throw new SPS30Error('SPS30 data-ready timeout (is the measurement started?)');
    }

    async _readValues() {
        await this._waitReady();
        const raw = await this._readBytes(PTR_READ_MEASURED_VALUES, 20);
        const v = {};
        ALL_KEYS.forEach((k, i) => { v[k] = raw.readFloatBE(4 * i); });
        return v;
    }

    /**
     * Read the article code (presence check) and start the measurement (0x0010, 20 ms).
     * @returns {Promise<void>}
     * @throws {SPS30Error} On a CRC mismatch (bus errors reject from the connection).
     */
    async init() {
        await this._readString(PTR_ARTICLE_CODE);
        await this._command(PTR_START_MEASUREMENT, [MEASUREMENT_MODE]);
    }

    /**
     * Wait for the next sample and return the mass concentrations. Polls the data-ready flag
     * (0x0202) every 100 ms for up to 4 s (the 1 s sampling interval plus 3 s), then reads
     * 0x0300 (60 bytes, 20 CRCs).
     * @returns {Promise<{pm1_0: number, pm2_5: number, pm4_0: number, pm10: number}>} Mass concentrations in µg/m³.
     * @throws {SPS30Error} On a CRC mismatch, a short read or a data-ready timeout.
     */
    async read() {
        const v = await this._readValues();
        return { pm1_0: v.pm1_0, pm2_5: v.pm2_5, pm4_0: v.pm4_0, pm10: v.pm10 };
    }
}

/**
 * SPS30 full interface — extends SPS30Minimal with all ten measured values, the data-ready
 * flag, start/stop, the auto-cleaning interval, manual fan cleaning, article code, serial
 * number, reset and raw pointer access.
 *
 * @param {import('../../connection/base').Connection} connection - Plain I²C Connection bound to 0x69.
 */
class SPS30Full extends SPS30Minimal {
    /**
     * Wait for the next sample and return all ten values.
     * @returns {Promise<object>} `pm1_0`, `pm2_5`, `pm4_0`, `pm10` (µg/m³), `nc0_5`, `nc1_0`,
     *   `nc2_5`, `nc4_0`, `nc10` (1/cm³, cumulative from 0.3 µm) and `typical_size_um` (µm).
     * @throws {SPS30Error} On a CRC mismatch, a short read or a data-ready timeout.
     */
    async readAll() {
        return this._readValues();
    }

    /**
     * Wait for the next sample and return the five number-concentration bins.
     * @returns {Promise<{nc0_5: number, nc1_0: number, nc2_5: number, nc4_0: number, nc10: number}>} In 1/cm³.
     * @throws {SPS30Error} On a CRC mismatch, a short read or a data-ready timeout.
     */
    async readNumberConcentration() {
        const v = await this._readValues();
        const out = {};
        for (const k of NUMBER_KEYS) out[k] = v[k];
        return out;
    }

    /**
     * Read the data-ready flag (0x0202).
     * @returns {Promise<boolean>} True if a new measurement is ready.
     */
    async dataReady() {
        return this._isReady();
    }

    /**
     * Start the measurement (0x0010, argument 0x03 0x00); the fan starts.
     * @returns {Promise<void>}
     */
    async start() {
        await this._command(PTR_START_MEASUREMENT, [MEASUREMENT_MODE]);
    }

    /**
     * Stop the measurement (0x0104); the module returns to Idle mode.
     * @returns {Promise<void>}
     */
    async stop() {
        await this._command(PTR_STOP_MEASUREMENT);
    }

    /**
     * Write the auto-cleaning interval (0x8004). Stored permanently in non-volatile memory —
     * call rarely. A read returns the old value until the next start or reset.
     * @param {number} seconds - Interval in seconds (0–4294967295); 0 disables auto cleaning.
     * @returns {Promise<void>}
     * @throws {RangeError} If seconds is out of range.
     */
    async setCleaningInterval(seconds) {
        if (!isInt(seconds, 0, 0xFFFFFFFF)) throw new RangeError('seconds must be 0..4294967295');
        await this._command(PTR_AUTO_CLEANING_INTERVAL, [Math.floor(seconds / 65536), seconds % 65536]);
    }

    /**
     * Read the auto-cleaning interval (0x8004).
     * @returns {Promise<number>} Interval in seconds (0 = disabled; default 604800).
     */
    async getCleaningInterval() {
        return (await this._readBytes(PTR_AUTO_CLEANING_INTERVAL, 2)).readUInt32BE(0);
    }

    /**
     * Start a manual fan cleaning (0x5607) and wait 10 s. Only valid in measurement mode; the
     * values are not updated while the fan runs at maximum speed.
     * @returns {Promise<void>}
     */
    async startFanCleaning() {
        await this._writePointer(PTR_START_FAN_CLEANING);
        await this._delay(FAN_CLEANING_MS);
    }

    /**
     * Read the article code (0xD025).
     * @returns {Promise<string>} Up to 32 ASCII characters.
     */
    async articleCode() {
        return this._readString(PTR_ARTICLE_CODE);
    }

    /**
     * Read the serial number (0xD033).
     * @returns {Promise<string>} Up to 32 ASCII characters.
     */
    async serialNumber() {
        return this._readString(PTR_SERIAL_NUMBER);
    }

    /**
     * Software reset (0xD304); waits 100 ms and leaves the module in Idle mode.
     * @returns {Promise<void>}
     */
    async reset() {
        await this._writePointer(PTR_RESET);
        await this._delay(RESET_MS);
    }

    /**
     * Raw read: set a 16-bit pointer and read one CRC-checked word.
     * @param {number} pointer - 16-bit pointer address.
     * @returns {Promise<Buffer>} The two data bytes (CRC removed).
     * @throws {RangeError} If pointer is not 0–0xFFFF.
     * @throws {SPS30Error} On a CRC mismatch.
     */
    async readWord(pointer) {
        if (!isInt(pointer, 0, 0xFFFF)) throw new RangeError('pointer must be 0..0xFFFF');
        return this._readBytes(pointer, 1);
    }

    /**
     * Raw write: a 16-bit pointer followed by data words, each with its CRC appended by the
     * driver; waits 20 ms.
     * @param {number} pointer - 16-bit pointer address.
     * @param {Buffer|number[]} [data] - Data bytes without CRCs, an even number.
     * @returns {Promise<void>}
     * @throws {RangeError} If pointer is not 0–0xFFFF or data has an odd length.
     */
    async writeCommand(pointer, data = []) {
        if (!isInt(pointer, 0, 0xFFFF)) throw new RangeError('pointer must be 0..0xFFFF');
        const d = Buffer.from(data);
        if (d.length % 2) throw new RangeError('data must hold whole 16-bit words');
        const words = [];
        for (let i = 0; i < d.length; i += 2) words.push((d[i] << 8) | d[i + 1]);
        await this._command(pointer, words);
    }
}

module.exports = { SPS30Minimal, SPS30Full, SPS30Error, crc8 };
