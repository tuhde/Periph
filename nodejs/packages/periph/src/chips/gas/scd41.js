'use strict';

/*
 * SCD41 photoacoustic CO₂, temperature and humidity sensor (Sensirion).
 *
 * Command protocol on I²C (fixed address 0x62): a 16-bit command is written MSB first,
 * optionally followed by a 16-bit argument and its CRC-8; a response is read in a separate
 * transaction after the command execution time as 16-bit words, each followed by a CRC-8
 * (polynomial 0x31, init 0xFF). There is no register file, so the driver uses a plain
 * Connection. Keep the bus at 100 kHz or below.
 *
 * Settings commands are only accepted in idle mode; the Full driver stops (500 ms, the pending
 * sample is lost) and restarts a running measurement around every idle-only command. Settings
 * live in RAM until persistSettings() stores them in the EEPROM.
 *
 * Unlike the SCD40, the SCD41 also supports on-demand single-shot measurements (CO₂ +
 * temperature/humidity in 5 s, or temperature/humidity only in 50 ms).
 */

const CMD_START_PERIODIC = 0x21B1;
const CMD_READ_MEASUREMENT = 0xEC05;
const CMD_STOP_PERIODIC = 0x3F86;
const CMD_SET_TEMPERATURE_OFFSET = 0x241D;
const CMD_GET_TEMPERATURE_OFFSET = 0x2318;
const CMD_SET_ALTITUDE = 0x2427;
const CMD_GET_ALTITUDE = 0x2322;
const CMD_SET_AMBIENT_PRESSURE = 0xE000;
const CMD_FORCED_RECALIBRATION = 0x362F;
const CMD_SET_ASC = 0x2416;
const CMD_GET_ASC = 0x2313;
const CMD_START_LOW_POWER_PERIODIC = 0x21AC;
const CMD_DATA_READY = 0xE4B8;
const CMD_PERSIST_SETTINGS = 0x3615;
const CMD_SERIAL_NUMBER = 0x3682;
const CMD_SELF_TEST = 0x3639;
const CMD_FACTORY_RESET = 0x3632;
const CMD_REINIT = 0x3646;
const CMD_MEASURE_SINGLE_SHOT = 0x219D;
const CMD_MEASURE_SINGLE_SHOT_RHT_ONLY = 0x2196;

const MODE_IDLE = 0;
const MODE_PERIODIC = 1;
const MODE_LOW_POWER = 2;

const CMD_MS = 1;
const STOP_MS = 500;
const FRC_MS = 400;
const PERSIST_MS = 800;
const SELF_TEST_MS = 10000;
const FACTORY_RESET_MS = 1200;
const REINIT_MS = 20;
const SINGLE_SHOT_MS = 5000;
const SINGLE_SHOT_RHT_MS = 50;
const POLL_MS = 100;
const TIMEOUT_MS = 6000;
const TIMEOUT_LOW_POWER_MS = 35000;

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

/** SCD41 error: CRC mismatch, short read, no new measurement within the timeout, or failed FRC. */
class SCD41Error extends Error {
    constructor(message) {
        super(message);
        this.name = 'SCD41Error';
    }
}

const isInt = (v, lo, hi) => Number.isInteger(v) && v >= lo && v <= hi;

/**
 * SCD41 CO₂ sensor — minimal interface.
 *
 * `init()` stops a measurement left running (500 ms), reads the serial number (presence check)
 * and starts the standard periodic measurement (a sample every 5 s); `read()` waits for the
 * next sample. Chip defaults (not rewritten): temperature offset 4 °C, altitude 0 m, ASC on.
 * The constructor does not touch the bus.
 *
 * @param {import('../../connection/base').Connection} connection - Plain I²C Connection bound to 0x62.
 */
class SCD41Minimal {
    constructor(connection) {
        this._connection = connection;
        this._mode = MODE_IDLE;
    }

    /** Wait `ms` milliseconds (overridable in tests). */
    _delay(ms) {
        return ms > 0 ? new Promise((resolve) => setTimeout(resolve, ms)) : Promise.resolve();
    }

    /** Monotonic milliseconds (overridable in tests). */
    _now() {
        return Date.now();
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

    async _readResponse(count) {
        const d = Buffer.from(await this._connection.read(3 * count));
        if (d.length !== 3 * count) throw new SCD41Error('SCD41 short read');
        const words = [];
        for (let i = 0; i < count; i++) {
            if (crc8(d.subarray(3 * i, 3 * i + 2)) !== d[3 * i + 2]) throw new SCD41Error('SCD41 CRC mismatch');
            words.push((d[3 * i] << 8) | d[3 * i + 1]);
        }
        return words;
    }

    async _readWords(command, count, delayMs = CMD_MS) {
        await this._command(command);
        await this._delay(delayMs);
        return this._readResponse(count);
    }

    async _start(mode) {
        await this._command(mode === MODE_LOW_POWER ? CMD_START_LOW_POWER_PERIODIC : CMD_START_PERIODIC);
        this._mode = mode;
    }

    async _stop() {
        await this._command(CMD_STOP_PERIODIC);
        await this._delay(STOP_MS);
        this._mode = MODE_IDLE;
    }

    async _dataReady() {
        return ((await this._readWords(CMD_DATA_READY, 1))[0] & 0x07FF) !== 0;
    }

    async _readMeasurement() {
        const w = await this._readWords(CMD_READ_MEASUREMENT, 3);
        return [w[0], -45 + (175 * w[1]) / 65536, (100 * w[2]) / 65536];
    }

    /**
     * Stop a running measurement (500 ms), read the serial number and start the standard
     * periodic measurement.
     * @returns {Promise<void>}
     * @throws {SCD41Error} On a CRC mismatch (bus errors reject from the connection).
     */
    async init() {
        this._mode = MODE_IDLE;
        await this._command(CMD_STOP_PERIODIC);
        await this._delay(STOP_MS);
        await this._readWords(CMD_SERIAL_NUMBER, 3);
        await this._start(MODE_PERIODIC);
    }

    /**
     * Wait for the next sample and return CO₂, temperature and humidity.
     *
     * Polls the data-ready status every 100 ms for up to 6 s (35 s in low-power periodic
     * mode), reads the 9-byte measurement and verifies all three CRCs.
     * @returns {Promise<{co2_ppm: number, temperature_c: number, humidity_rh: number}>} CO₂ in
     *   ppm, °C, %RH.
     * @throws {SCD41Error} On a timeout or a CRC mismatch (no partial values).
     */
    async read() {
        const start = this._now();
        const timeout = this._mode === MODE_LOW_POWER ? TIMEOUT_LOW_POWER_MS : TIMEOUT_MS;
        while (!(await this._dataReady())) {
            if (this._now() - start >= timeout) throw new SCD41Error(`SCD41 no new measurement within ${timeout} ms`);
            await this._delay(POLL_MS);
        }
        const [co2, t, rh] = await this._readMeasurement();
        return { co2_ppm: co2, temperature_c: t, humidity_rh: rh };
    }
}

/**
 * SCD41 full interface — extends SCD41Minimal with single values, the data-ready status,
 * standard and low-power periodic modes, single-shot measurements, temperature offset, altitude
 * and ambient pressure compensation, automatic self-calibration, forced recalibration, EEPROM
 * persistence, serial number, self test, factory reset, reinit and raw command access.
 *
 * Idle-only commands (every setter and getter except setAmbientPressure(), plus FRC, persist,
 * serial number, self test, factory reset, reinit and the single-shot measurements) stop a
 * running measurement first
 * (500 ms, the pending sample is lost) and restart it in the same mode afterwards.
 *
 * @param {import('../../connection/base').Connection} connection - Plain I²C Connection bound to 0x62.
 */
class SCD41Full extends SCD41Minimal {
    async _idle(fn) {
        const mode = this._mode;
        if (mode !== MODE_IDLE) await this._stop();
        try {
            return await fn();
        } finally {
            if (mode !== MODE_IDLE) await this._start(mode);
        }
    }

    _writeIdle(command, value, delayMs = CMD_MS) {
        return this._idle(async () => {
            await this._command(command, value);
            await this._delay(delayMs);
        });
    }

    _readIdle(command, count = 1, delayMs = CMD_MS) {
        return this._idle(() => this._readWords(command, count, delayMs));
    }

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
     * Data-ready status (0xE4B8): ready when the 11 low bits are not all 0.
     * @returns {Promise<boolean>} True when a new measurement can be read.
     */
    dataReady() {
        return this._dataReady();
    }

    /**
     * Read the measurement without waiting (0xEC05); call after dataReady(). Each sample can be
     * read only once.
     * @returns {Promise<number[]>} `[co2_ppm, temperature_c, humidity_rh]`.
     * @throws {SCD41Error} On a CRC mismatch.
     */
    readMeasurement() {
        return this._readMeasurement();
    }

    /**
     * Start the standard periodic measurement (0x21B1, a sample every 5 s); a running
     * measurement is stopped first (500 ms).
     * @returns {Promise<void>}
     */
    async startPeriodic() {
        if (this._mode !== MODE_IDLE) await this._stop();
        await this._start(MODE_PERIODIC);
    }

    /**
     * Start the low-power periodic measurement (0x21AC, about every 30 s); a running
     * measurement is stopped first (500 ms).
     * @returns {Promise<void>}
     */
    async startLowPowerPeriodic() {
        if (this._mode !== MODE_IDLE) await this._stop();
        await this._start(MODE_LOW_POWER);
    }

    /**
     * Stop the periodic measurement (0x3F86) and wait 500 ms.
     * @returns {Promise<void>}
     */
    stopPeriodic() {
        return this._stop();
    }

    /**
     * Single-shot CO₂, temperature and humidity measurement (0x219D, idle only). A running
     * periodic measurement is stopped first (500 ms) and restarted afterwards. Waits 5 s, then
     * reads the measurement. Discard the first two single-shot readings after a power-up.
     * @returns {Promise<number[]>} `[co2_ppm, temperature_c, humidity_rh]`.
     * @throws {SCD41Error} On a CRC mismatch.
     */
    measureSingleShot() {
        return this._idle(async () => {
            await this._command(CMD_MEASURE_SINGLE_SHOT);
            await this._delay(SINGLE_SHOT_MS);
            return this._readMeasurement();
        });
    }

    /**
     * Single-shot temperature and humidity measurement (0x2196, idle only). A running periodic
     * measurement is stopped first (500 ms) and restarted afterwards. Waits 50 ms, then reads
     * the measurement (the CO₂ word is 0 and is dropped).
     * @returns {Promise<number[]>} `[temperature_c, humidity_rh]`.
     * @throws {SCD41Error} On a CRC mismatch.
     */
    async measureSingleShotRhtOnly() {
        const [, t, rh] = await this._idle(async () => {
            await this._command(CMD_MEASURE_SINGLE_SHOT_RHT_ONLY);
            await this._delay(SINGLE_SHOT_RHT_MS);
            return this._readMeasurement();
        });
        return [t, rh];
    }

    /**
     * Set the temperature offset (0x241D, idle only); only temperature and humidity are
     * affected. Sent as round(kelvin × 65536 / 175); the chip default is 4 K.
     * @param {number} kelvin - Offset in K, 0 to about 175.
     * @returns {Promise<void>}
     * @throws {RangeError} If the offset does not fit the 16-bit word.
     */
    async setTemperatureOffset(kelvin) {
        const value = kelvin >= 0 ? Math.floor((kelvin * 65536) / 175 + 0.5) : -1;
        if (!isInt(value, 0, 0xFFFF)) throw new RangeError('kelvin must be 0..174.99');
        await this._writeIdle(CMD_SET_TEMPERATURE_OFFSET, value);
    }

    /**
     * Read the temperature offset (0x2318, idle only).
     * @returns {Promise<number>} Offset in K.
     */
    async getTemperatureOffset() {
        return (175 * (await this._readIdle(CMD_GET_TEMPERATURE_OFFSET))[0]) / 65536;
    }

    /**
     * Set the sensor altitude (0x2427, idle only).
     * @param {number} metres - Altitude above sea level, 0–65535 m.
     * @returns {Promise<void>}
     * @throws {RangeError} If metres is out of range.
     */
    async setAltitude(metres) {
        if (!isInt(metres, 0, 0xFFFF)) throw new RangeError('metres must be 0..65535');
        await this._writeIdle(CMD_SET_ALTITUDE, metres);
    }

    /**
     * Read the sensor altitude (0x2322, idle only).
     * @returns {Promise<number>} Altitude in m.
     */
    async getAltitude() {
        return (await this._readIdle(CMD_GET_ALTITUDE))[0];
    }

    /**
     * Set the ambient pressure (0xE000, allowed during measurement); overrides the altitude
     * compensation until the next power cycle or reinit(). Sent as round(pressurePa / 100) hPa.
     * @param {number} pressurePa - Ambient pressure in Pa, 0–6553549.
     * @returns {Promise<void>}
     * @throws {RangeError} If the rounded hPa value does not fit 16 bits.
     */
    async setAmbientPressure(pressurePa) {
        const value = Number.isFinite(pressurePa) && pressurePa >= 0 ? Math.floor((Math.trunc(pressurePa) + 50) / 100) : -1;
        if (!isInt(value, 0, 0xFFFF)) throw new RangeError('pressurePa must be 0..6553549');
        await this._command(CMD_SET_AMBIENT_PRESSURE, value);
        await this._delay(CMD_MS);
    }

    /**
     * Enable or disable automatic self-calibration (0x2416, idle only).
     * @param {boolean} enabled - True to enable (chip default; needs fresh air once a week).
     * @returns {Promise<void>}
     */
    async setAutoCalibration(enabled) {
        await this._writeIdle(CMD_SET_ASC, enabled ? 1 : 0);
    }

    /**
     * Read the automatic self-calibration state (0x2313, idle only).
     * @returns {Promise<boolean>} True when ASC is enabled.
     */
    async getAutoCalibration() {
        return (await this._readIdle(CMD_GET_ASC))[0] !== 0;
    }

    /**
     * Perform a forced recalibration (0x362F, idle only, 400 ms) after > 3 minutes in the
     * target mode at a homogeneous, known concentration.
     * @param {number} ppm - Reference CO₂ concentration in ppm, 0–65535.
     * @returns {Promise<number>} FRC correction in ppm (response word − 0x8000).
     * @throws {RangeError} If ppm is out of range.
     * @throws {SCD41Error} If the chip reports a failed recalibration (0xFFFF).
     */
    async forceRecalibration(ppm) {
        if (!isInt(ppm, 0, 0xFFFF)) throw new RangeError('ppm must be 0..65535');
        const word = await this._idle(async () => {
            await this._command(CMD_FORCED_RECALIBRATION, ppm);
            await this._delay(FRC_MS);
            return (await this._readResponse(1))[0];
        });
        if (word === 0xFFFF) throw new SCD41Error('SCD41 forced recalibration failed');
        return word - 0x8000;
    }

    /**
     * Store offset, altitude and ASC in the EEPROM (0x3615, idle only, 800 ms); the EEPROM
     * endures at least 2000 write cycles.
     * @returns {Promise<void>}
     */
    persistSettings() {
        return this._writeIdle(CMD_PERSIST_SETTINGS, undefined, PERSIST_MS);
    }

    /**
     * Read the 48-bit serial number (0x3682, idle only).
     * @returns {Promise<number>} `word0 << 32 | word1 << 16 | word2` (exact in a Number).
     */
    async serialNumber() {
        const w = await this._readIdle(CMD_SERIAL_NUMBER, 3);
        return w[0] * 2 ** 32 + w[1] * 2 ** 16 + w[2];
    }

    /**
     * Run the self test (0x3639, idle only, blocks 10 s).
     * @returns {Promise<boolean>} True when no malfunction was detected.
     */
    async selfTest() {
        return (await this._readIdle(CMD_SELF_TEST, 1, SELF_TEST_MS))[0] === 0;
    }

    /**
     * Reset the EEPROM settings and the FRC/ASC history (0x3632, idle only, 1.2 s).
     * @returns {Promise<void>}
     */
    factoryReset() {
        return this._writeIdle(CMD_FACTORY_RESET, undefined, FACTORY_RESET_MS);
    }

    /**
     * Reload the settings from the EEPROM (0x3646, idle only, 20 ms).
     * @returns {Promise<void>}
     */
    reinit() {
        return this._writeIdle(CMD_REINIT, undefined, REINIT_MS);
    }

    /**
     * Raw read: write a 16-bit command, wait 1 ms and read one CRC-checked word. No idle
     * handling.
     * @param {number} command - 16-bit command code.
     * @returns {Promise<number>} The response word.
     * @throws {RangeError} If command is not 0–0xFFFF.
     * @throws {SCD41Error} On a CRC mismatch.
     */
    async readWord(command) {
        if (!isInt(command, 0, 0xFFFF)) throw new RangeError('command must be 0..0xFFFF');
        return (await this._readWords(command, 1))[0];
    }

    /**
     * Raw write: a 16-bit command with a 16-bit argument and its CRC. No idle handling.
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
        await this._delay(CMD_MS);
    }
}

module.exports = { SCD41Minimal, SCD41Full, SCD41Error, crc8 };
