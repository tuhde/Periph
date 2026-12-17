'use strict';

const { asTimeout } = require('../../errors');

/**
 * MLX90632 — far-infrared (FIR) thermometer (Melexis).
 *
 * Miniature factory-calibrated contactless thermometer: object temperature
 * (−20…+85 °C standard, ±0.2 °C in 35–42 °C on the medical version) and the
 * sensor (ambient) temperature over I²C (up to 1 MHz). Raw 16-bit RAM words
 * are converted with the factory calibration constants from the EEPROM: the
 * ambient temperature from a second-order polynomial, the object temperature
 * from a Stefan–Boltzmann equation solved iteratively (three passes).
 *
 * Register addresses are 16 bits (MSB first) and every register is a 16-bit
 * big-endian word: create the connection with `regBytes = 2`. 32-bit
 * calibration constants are stored low word first.
 *
 * @module mlx90632
 */

const EE_ID0 = 0x2405;
const EE_PRODUCT_CODE = 0x2409;
const EE_P_R = 0x240C;
const EE_KA = 0x242F;
const EE_HA = 0x2481;
const EE_MEAS_1 = 0x24E1;
const EE_MEAS_2 = 0x24E2;
const EE_FIRST = 0x2400;
const EE_LAST = 0x24FF;

const REG_CONTROL = 0x3001;
const REG_I2C_CMD = 0x3005;
const REG_STATUS = 0x3FFF;
const RAM_BASE = 0x4000; // RAM_1; RAM_n at RAM_BASE + n - 1

const CMD_RESET = 0x0006;
const CMD_EE_UNLOCK = 0x554C;
const STAT_NEW_DATA = 0x0001;
const STAT_BROWN_OUT = 0x0100;
const STAT_EEPROM_BUSY = 0x0200;
const CTRL_MODE = 0x0006;
const CTRL_SOC = 0x0008;
const CTRL_MEAS = 0x01F0;
const MEAS_EXTENDED = 0x11;
const REFRESH_MASK = 0x0700;

const MODES = { halt: 0, sleep_step: 1, step: 2, continuous: 3 };

const NEW_DATA_TIMEOUT_MS = 7000;
const EEPROM_TIMEOUT_MS = 500;
const POLL_MS = 2;
const ITERATIONS = 3;

const s16 = (v) => (v & 0x8000 ? v - 0x10000 : v);

/** Error raised on a timeout waiting for the EEPROM or a new measurement. */
class MLX90632Error extends Error {}

/**
 * MLX90632 minimal interface — object and ambient temperature with one call.
 *
 * Defaults baked into Minimal: continuous medical/standard measurement (chip
 * default, not rewritten), the EEPROM refresh rate, emissivity 1.0,
 * calibration constants read once in `init()`.
 */
class MLX90632Minimal {
    /**
     * @param {import('../../connection/register_connection').RegisterConnection} connection - I²C register connection (regBytes 2), 0x3A or 0x3B.
     */
    constructor(connection) {
        this._conn = connection;
        this._emissivity = 1.0;
        this._extended = false;
    }

    /**
     * Wait for the EEPROM, read the calibration constants and set `brown_out`.
     * @returns {Promise<void>}
     * @throws {MLX90632Error} If the EEPROM stays busy for 500 ms.
     */
    async init() {
        await this._initDevice();
    }

    async _delay(ms) {
        await new Promise((resolve) => setTimeout(resolve, ms));
    }

    async _readWords(address, count) {
        const data = await this._conn.readReg(address, 2 * count);
        const words = [];
        for (let i = 0; i < count; i++) words.push((data[2 * i] << 8) | data[2 * i + 1]);
        return words;
    }

    async _readWord(address) {
        return (await this._readWords(address, 1))[0];
    }

    async _writeWord(address, value) {
        await this._conn.writeReg(address, Buffer.from([(value >> 8) & 0xFF, value & 0xFF]));
    }

    async _waitEeprom() {
        for (let waited = 0; ; waited++) {
            if (!((await this._readWord(REG_STATUS)) & STAT_EEPROM_BUSY)) return;
            if (waited >= EEPROM_TIMEOUT_MS) throw asTimeout(new MLX90632Error('MLX90632 EEPROM busy timeout'));
            await this._delay(1);
        }
    }

    async _initDevice() {
        await this._waitEeprom();
        const cal = [];
        for (let a = EE_P_R; a <= EE_KA; a += 8) {
            cal.push(...(await this._readWords(a, Math.min(8, EE_KA - a + 1))));
        }
        const s32 = (o, shift) => ((cal[o + 1] << 16) | cal[o]) / 2 ** shift;
        const c16 = (o, shift) => s16(cal[o]) / 2 ** shift;
        this._pR = s32(0x00, 8);
        this._pG = s32(0x02, 20);
        this._pT = s32(0x04, 44);
        this._pO = s32(0x06, 8);
        this._ea = s32(0x18, 16);
        this._eb = s32(0x1A, 8);
        this._fa = s32(0x1C, 46);
        this._fb = s32(0x1E, 36);
        this._ga = s32(0x20, 36);
        this._gb = c16(0x22, 10);
        this._ka = c16(0x23, 10);
        const [ha, hb] = await this._readWords(EE_HA, 2);
        this._ha = s16(ha) / 16384;
        this._hb = s16(hb) / 1024;
        const status = await this._readWord(REG_STATUS);
        await this._writeWord(REG_STATUS, (status | STAT_BROWN_OUT) & ~STAT_NEW_DATA & 0xFFFF);
        const control = await this._readWord(REG_CONTROL);
        this._extended = ((control & CTRL_MEAS) >> 4) === MEAS_EXTENDED;
    }

    async _waitNewData() {
        for (let waited = 0; ; waited += POLL_MS) {
            if ((await this._readWord(REG_STATUS)) & STAT_NEW_DATA) return;
            if (waited >= NEW_DATA_TIMEOUT_MS) throw asTimeout(new MLX90632Error('MLX90632 new-data timeout'));
            await this._delay(POLL_MS);
        }
    }

    async _ram() {
        const words = this._extended
            ? await this._readWords(RAM_BASE + 51, 9) // RAM_52..RAM_60
            : await this._readWords(RAM_BASE + 3, 6); // RAM_4..RAM_9
        return words.map(s16);
    }

    async _clearNewData() {
        const status = await this._readWord(REG_STATUS);
        await this._writeWord(REG_STATUS, status & ~STAT_NEW_DATA & 0xFFFF);
    }

    async _acquire() {
        await this._waitNewData();
        const position = ((await this._readWord(REG_STATUS)) >> 2) & 0x1F;
        const ram = await this._ram();
        await this._clearNewData();
        return [position, ram];
    }

    _compute(position, r) {
        const ambRaw = r[2];
        const refRaw = r[5];
        let s;
        let fa;
        if (this._extended) {
            s = (r[0] - r[1] - r[3] + r[4]) / 2 + r[6] + r[7];
            fa = this._fa / 2;
        } else {
            s = position === 2 ? (r[3] + r[4]) / 2 : (r[0] + r[1]) / 2;
            fa = this._fa;
        }
        const vrTa = refRaw + this._gb * (ambRaw / 12);
        const amb = ((ambRaw / 12) / vrTa) * 2 ** 19;
        const d = amb - this._pR;
        const ambientC = this._pO + d / this._pG + this._pT * d * d;
        const vrTo = refRaw + this._ka * (ambRaw / 12);
        const sto = ((s / 12) / vrTo) * 2 ** 19;
        const taDut = (amb - this._eb) / this._ea + 25;
        const taK4 = (taDut + 273.15) ** 4;
        let to = 25;
        for (let i = 0; i < ITERATIONS; i++) {
            const alpha = this._emissivity * fa * this._ha * (1 + this._ga * (to - 25) + this._fb * (taDut - 25));
            to = (sto / alpha + taK4) ** 0.25 - 273.15 - this._hb;
        }
        return { objectC: to, ambientC };
    }

    /**
     * Read the object and ambient temperature: waits for `new_data`, reads
     * `cycle_position` and the RAM words, clears `new_data` and converts.
     * @returns {Promise<{objectC: number, ambientC: number}>} Temperatures in °C.
     * @throws {MLX90632Error} If no new data arrives within 7 s.
     */
    async read() {
        const [position, ram] = await this._acquire();
        return this._compute(position, ram);
    }
}

/**
 * MLX90632 full interface — extends Minimal with single temperatures, raw
 * RAM, status flags, emissivity, operating mode, step measurements,
 * measurement type, refresh rate (EEPROM), IDs, reset and raw registers.
 */
class MLX90632Full extends MLX90632Minimal {
    /**
     * Read the object temperature (reads the full RAM set).
     * @returns {Promise<number>} Object temperature in °C.
     */
    async readObject() {
        return (await this.read()).objectC;
    }

    /**
     * Read the sensor (ambient) temperature (reads the full RAM set).
     * @returns {Promise<number>} Ambient temperature in °C.
     */
    async readAmbient() {
        return (await this.read()).ambientC;
    }

    /**
     * Read the current RAM words without waiting for new data.
     * @returns {Promise<number[]>} RAM_4–RAM_9 (medical/standard) or RAM_52–RAM_60 (extended range), signed.
     */
    async readRaw() {
        return this._ram();
    }

    /**
     * Report `REG_STATUS.new_data`.
     * @returns {Promise<boolean>} True when new data is ready.
     */
    async newData() {
        return Boolean((await this._readWord(REG_STATUS)) & STAT_NEW_DATA);
    }

    /**
     * Clear `REG_STATUS.new_data` (read-modify-write).
     * @returns {Promise<void>}
     */
    async clearNewData() {
        await this._clearNewData();
    }

    /**
     * Read `REG_STATUS[6:2]`, the table position of the latest measurement.
     * @returns {Promise<number>} Cycle position (1 or 2 for the medical/standard table).
     */
    async cyclePosition() {
        return ((await this._readWord(REG_STATUS)) >> 2) & 0x1F;
    }

    /**
     * Set the driver-side emissivity used in the object formula (not stored in the chip).
     * @param {number} epsilon - Emissivity, 0.1–1.0.
     * @throws {RangeError} If out of range.
     */
    setEmissivity(epsilon) {
        if (!(epsilon >= 0.1 && epsilon <= 1.0)) throw new RangeError('emissivity must be 0.1-1.0');
        this._emissivity = epsilon;
    }

    /**
     * Emissivity used in the object formula.
     * @returns {number} Emissivity, 0.1–1.0.
     */
    getEmissivity() {
        return this._emissivity;
    }

    /**
     * Set the operating mode (`REG_CONTROL.mode`).
     * @param {'halt'|'sleep_step'|'step'|'continuous'} mode - Operating mode.
     * @returns {Promise<void>}
     * @throws {RangeError} If the mode is unknown.
     */
    async setMode(mode) {
        if (!(mode in MODES)) throw new RangeError("mode must be 'halt', 'sleep_step', 'step' or 'continuous'");
        const control = await this._readWord(REG_CONTROL);
        await this._writeWord(REG_CONTROL, (control & ~CTRL_MODE & 0xFFFF) | (MODES[mode] << 1));
    }

    /**
     * Run a measurement in a step mode: two `soc` triggers, each awaited through `new_data`.
     * @returns {Promise<{objectC: number, ambientC: number}>} Temperatures in °C.
     * @throws {MLX90632Error} If no new data arrives within 7 s.
     */
    async measureOnce() {
        let result;
        for (let i = 0; i < 2; i++) {
            await this._clearNewData();
            const control = await this._readWord(REG_CONTROL);
            await this._writeWord(REG_CONTROL, control | CTRL_SOC);
            result = await this._acquire();
        }
        return this._compute(...result);
    }

    /**
     * Switch between the medical/standard and the extended-range measurement:
     * addressed reset, halt with the new `meas_select`, then the previous mode
     * is restored. Extended range exists only on the medical version; lasts
     * until the next reset.
     * @param {boolean} extended - True for the extended range.
     * @returns {Promise<void>}
     */
    async setMeasurementType(extended) {
        const mode = (await this._readWord(REG_CONTROL)) & CTRL_MODE;
        await this._writeWord(REG_I2C_CMD, CMD_RESET);
        await this._delay(1);
        await this._initDevice();
        const meas = extended ? MEAS_EXTENDED : 0;
        let control = (await this._readWord(REG_CONTROL)) & ~(CTRL_MODE | CTRL_MEAS) & 0xFFFF;
        await this._writeWord(REG_CONTROL, control | (meas << 4));
        control = await this._readWord(REG_CONTROL);
        await this._writeWord(REG_CONTROL, (control & ~CTRL_MODE & 0xFFFF) | mode);
        this._extended = Boolean(extended);
    }

    async _writeEeprom(address, value) {
        for (const v of [0x0000, value]) {
            await this._writeWord(REG_I2C_CMD, CMD_EE_UNLOCK);
            await this._writeWord(address, v);
            await this._waitEeprom();
        }
    }

    /**
     * Write the medical/standard refresh rate to `EE_MEAS_1`/`EE_MEAS_2` (EEPROM).
     * Words already holding the rate are not rewritten; the device is halted
     * during the erase/write and its mode restored.
     * @param {number} hertz - 0.5, 1, 2, 4, 8, 16, 32 or 64.
     * @param {boolean} [allowEepromWrite=false] - Must be true; guards against accidental EEPROM writes.
     * @returns {Promise<void>}
     * @throws {RangeError} If the rate is not supported.
     * @throws {Error} If `allowEepromWrite` is not true.
     */
    async setRefreshRate(hertz, allowEepromWrite = false) {
        let code = -1;
        for (let c = 0; c < 8; c++) if (Math.abs(0.5 * (1 << c) - hertz) < 1e-6) code = c;
        if (code < 0) throw new RangeError('refresh rate must be 0.5, 1, 2, 4, 8, 16, 32 or 64 Hz');
        if (allowEepromWrite !== true) throw new Error('setRefreshRate writes the EEPROM; pass allowEepromWrite = true');
        const control = await this._readWord(REG_CONTROL);
        await this._writeWord(REG_CONTROL, control & ~CTRL_MODE & 0xFFFF);
        try {
            for (const address of [EE_MEAS_1, EE_MEAS_2]) {
                const old = await this._readWord(address);
                const nv = (old & ~REFRESH_MASK & 0xFFFF) | (code << 8);
                if (nv !== old) await this._writeEeprom(address, nv);
            }
        } finally {
            await this._writeWord(REG_CONTROL, control);
        }
    }

    /**
     * Read the medical/standard refresh rate from `EE_MEAS_1`.
     * @returns {Promise<number>} Refresh rate in Hz (0.5–64).
     */
    async getRefreshRate() {
        return 0.5 * (1 << (((await this._readWord(EE_MEAS_1)) & REFRESH_MASK) >> 8));
    }

    /**
     * Read `EE_PRODUCT_CODE` (sensor version and field of view).
     * @returns {Promise<number>} Product code (16 bit).
     */
    async productCode() {
        return this._readWord(EE_PRODUCT_CODE);
    }

    /**
     * Read the unique chip ID.
     * @returns {Promise<number[]>} `[id0, id1, id2]`, three 16-bit words.
     */
    async chipId() {
        return this._readWords(EE_ID0, 3);
    }

    /**
     * Addressed reset (`0x3005` ← `0x0006`), wait, then re-initialise; mode
     * and measurement type return to their EEPROM defaults.
     * @returns {Promise<void>}
     */
    async softReset() {
        await this._writeWord(REG_I2C_CMD, CMD_RESET);
        await this._delay(1);
        await this._initDevice();
    }

    /**
     * Read a raw 16-bit word (diagnostics).
     * @param {number} address - 16-bit register address.
     * @returns {Promise<number>} Register value (unsigned 16 bit).
     */
    async readRegister(address) {
        return this._readWord(address);
    }

    /**
     * Write a raw 16-bit word (diagnostics); the EEPROM region 0x2400–0x24FF is refused.
     * @param {number} address - 16-bit register address.
     * @param {number} value - 16-bit value.
     * @returns {Promise<void>}
     * @throws {RangeError} If the address is in the EEPROM region or the value is not 16 bit.
     */
    async writeRegister(address, value) {
        if (address >= EE_FIRST && address <= EE_LAST) throw new RangeError('writeRegister refuses the EEPROM region 0x2400-0x24FF');
        if (!(value >= 0 && value <= 0xFFFF)) throw new RangeError('value must be 0-0xFFFF');
        await this._writeWord(address, value);
    }
}

MLX90632Minimal.I2C_ADDRESS = 0x3A;

module.exports = { MLX90632Minimal, MLX90632Full, MLX90632Error };
