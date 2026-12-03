'use strict';

// Command codes.
const _CMD_RAM = 0x00;
const _CMD_EEPROM = 0x20;
const _CMD_FLAGS = 0xF0;
const _CMD_SLEEP = 0xFF;

// RAM words.
const _RAM_RAW_IR1 = 0x04;
const _RAM_RAW_IR2 = 0x05;
const _RAM_TA = 0x06;
const _RAM_TOBJ1 = 0x07;
const _RAM_TOBJ2 = 0x08;

// EEPROM words.
const _EE_TOMAX = 0x00;
const _EE_TOMIN = 0x01;
const _EE_EMISSIVITY = 0x04;
const _EE_CONFIG1 = 0x05;
const _EE_ADDRESS = 0x0E;
const _EE_ID = 0x1C;
const _EE_PROTECTED = [0x0F, 0x19, 0x1C, 0x1D, 0x1E, 0x1F];

const _CONFIG_DUAL = 0x0040;
const _FIR_CODES = { 128: 4, 256: 5, 512: 6, 1024: 7 };

const _sleep = (ms) => new Promise((r) => setTimeout(r, ms));

/**
 * SMBus PEC: CRC-8, polynomial x^8 + x^2 + x + 1, init 0.
 * @param {number[]} data - Bytes of the transfer.
 * @returns {number} PEC byte.
 */
function crc8(data) {
    let crc = 0;
    for (const byte of data) {
        crc ^= byte;
        for (let i = 0; i < 8; i++) crc = crc & 0x80 ? ((crc << 1) ^ 0x07) & 0xFF : (crc << 1) & 0xFF;
    }
    return crc;
}

function _toCelsius(word) {
    return word * 0.02 - 273.15;
}

/**
 * MLX90614 infra-red thermometer (Melexis) — minimal interface.
 *
 * Reads the object temperature of IR zone 1 (−70…+380 °C, 0.02 °C
 * resolution). Every transfer is an SMBus word with a PEC (CRC-8), which the
 * driver computes and verifies itself; it therefore needs the 7-bit slave
 * address the connection is bound to. Keep the bus at 100 kHz or less.
 *
 * Neither the constructor nor `init()` accesses the bus; the factory EEPROM
 * settings (emissivity 1.0, filters, SMBus mode) are used as they are.
 */
class MLX90614Minimal {
    /**
     * @param {import('../../connection/register_connection').RegisterConnection} connection - I²C register connection (reg_bytes 1).
     * @param {number} [address=0x5A] - 7-bit slave address the connection uses (for the PEC).
     */
    constructor(connection, address = MLX90614Minimal.I2C_ADDRESS) {
        this._conn = connection;
        this._address = address & 0x7F;
    }

    /**
     * Initialise the driver. Makes no bus access.
     * @returns {Promise<void>}
     */
    async init() {}

    async _readWord(command) {
        const data = await this._conn.readReg(command, 3);
        const saW = this._address << 1;
        const pec = crc8([saW, command, saW | 1, data[0], data[1]]);
        if (pec !== data[2]
            && !(command === _CMD_FLAGS && crc8([saW | 1, command, data[0], data[1]]) === data[2])) {
            throw new Error('MLX90614 PEC mismatch');
        }
        return data[0] | (data[1] << 8);
    }

    async _writeWord(command, value) {
        const lsb = value & 0xFF;
        const msb = (value >> 8) & 0xFF;
        const pec = crc8([this._address << 1, command, lsb, msb]);
        await this._conn.writeReg(command, Buffer.from([lsb, msb, pec]));
    }

    async _readTemperature(ram) {
        const word = await this._readWord(_CMD_RAM | ram);
        if (word & 0x8000) throw new Error('MLX90614 temperature error flag set');
        return _toCelsius(word);
    }

    /**
     * Read the object temperature of IR zone 1 (TOBJ1).
     * @returns {Promise<number>} Object temperature in °C.
     * @throws {Error} On a PEC mismatch or when the error flag (bit 15) is set.
     */
    async readObjectTemperature() {
        return this._readTemperature(_RAM_TOBJ1);
    }
}

/**
 * MLX90614 full interface — extends Minimal with ambient and second-zone
 * temperatures, raw IR data, RAM/EEPROM access, emissivity, filters, gain,
 * slave address, PWM range, flags, device ID, sleep and wake.
 *
 * EEPROM changes take effect after the next power cycle.
 */
class MLX90614Full extends MLX90614Minimal {
    /**
     * @param {import('../../connection/register_connection').RegisterConnection} connection - I²C register connection (reg_bytes 1).
     * @param {number} [address=0x5A] - 7-bit slave address the connection uses.
     * @param {import('../../connection/output_pin').OutputPin|null} [wakePin=null] - Output wired to SDA, used by `wake()`.
     */
    constructor(connection, address = MLX90614Minimal.I2C_ADDRESS, wakePin = null) {
        super(connection, address);
        this._wakePin = wakePin;
    }

    /**
     * Read the ambient (die) temperature (TA).
     * @returns {Promise<number>} Ambient temperature in °C.
     */
    async readAmbientTemperature() {
        return this._readTemperature(_RAM_TA);
    }

    /**
     * Read the object temperature of IR zone 2 (TOBJ2, dual-zone parts).
     * @returns {Promise<number>} Object temperature in °C.
     * @throws {Error} If the part is single-zone (CONFIG1 bit 6 clear).
     */
    async readObject2Temperature() {
        if (!((await this.getConfig()) & _CONFIG_DUAL)) throw new Error('MLX90614 is a single-zone part');
        return this._readTemperature(_RAM_TOBJ2);
    }

    /**
     * Read the raw data of an IR channel (sign-magnitude decoded).
     * @param {number} channel - 1 or 2.
     * @returns {Promise<number>} Signed raw value.
     * @throws {RangeError} If channel is not 1 or 2.
     */
    async readRawIr(channel) {
        if (channel !== 1 && channel !== 2) throw new RangeError('channel must be 1 or 2');
        const word = await this._readWord(_CMD_RAM | (channel === 1 ? _RAM_RAW_IR1 : _RAM_RAW_IR2));
        return word & 0x8000 ? -(word & 0x7FFF) : word;
    }

    /**
     * Read one 16-bit RAM word.
     * @param {number} address - RAM address 0x00–0x1F.
     * @returns {Promise<number>} Word value.
     */
    async readRam(address) {
        if (!Number.isInteger(address) || address < 0 || address > 0x1F) throw new RangeError('address must be 0x00..0x1F');
        return this._readWord(_CMD_RAM | address);
    }

    /**
     * Read one 16-bit EEPROM word.
     * @param {number} address - EEPROM address 0x00–0x1F.
     * @returns {Promise<number>} Word value.
     */
    async readEeprom(address) {
        if (!Number.isInteger(address) || address < 0 || address > 0x1F) throw new RangeError('address must be 0x00..0x1F');
        return this._readWord(_CMD_EEPROM | address);
    }

    /**
     * Write one EEPROM word: erase, wait 10 ms, verify, write, wait 10 ms,
     * verify. Effective after the next power cycle.
     * @param {number} address - 0x00–0x1F except 0x0F, 0x19 and 0x1C–0x1F.
     * @param {number} value - 0–65535.
     * @returns {Promise<void>}
     * @throws {RangeError} If the cell is protected or an argument is out of range.
     * @throws {Error} If a read-back does not match.
     */
    async writeEeprom(address, value) {
        if (!Number.isInteger(address) || address < 0 || address > 0x1F || _EE_PROTECTED.includes(address)) {
            throw new RangeError('EEPROM address not writable');
        }
        if (!Number.isInteger(value) || value < 0 || value > 0xFFFF) throw new RangeError('value must be 0..65535');
        const command = _CMD_EEPROM | address;
        await this._writeWord(command, 0x0000);
        await _sleep(MLX90614Full.EEPROM_WAIT_MS);
        if ((await this._readWord(command)) !== 0x0000) throw new Error('MLX90614 EEPROM erase failed');
        await this._writeWord(command, value);
        await _sleep(MLX90614Full.EEPROM_WAIT_MS);
        if ((await this._readWord(command)) !== value) throw new Error('MLX90614 EEPROM write failed');
    }

    /**
     * Read the emissivity (EEPROM 0x04 / 65535).
     * @returns {Promise<number>} Emissivity 0.0–1.0.
     */
    async getEmissivity() {
        return (await this.readEeprom(_EE_EMISSIVITY)) / 65535;
    }

    /**
     * Write the emissivity (round(65535 × ε)).
     * @param {number} epsilon - 0.1–1.0.
     * @returns {Promise<void>}
     */
    async setEmissivity(epsilon) {
        if (!(epsilon >= 0.1 && epsilon <= 1.0)) throw new RangeError('epsilon must be 0.1..1.0');
        await this.writeEeprom(_EE_EMISSIVITY, Math.round(65535 * epsilon));
    }

    /**
     * Read CONFIG1 (EEPROM 0x05).
     * @returns {Promise<number>} CONFIG1 word.
     */
    async getConfig() {
        return this.readEeprom(_EE_CONFIG1);
    }

    /**
     * Set the FIR and IIR filters; only CONFIG1 bits 10:8 and 2:0 change.
     * @param {number} fir - 128, 256, 512 or 1024.
     * @param {number} iir - IIR code 0–7.
     * @returns {Promise<void>}
     */
    async setFilters(fir, iir) {
        if (!(fir in _FIR_CODES)) throw new RangeError('fir must be 128, 256, 512 or 1024');
        if (!Number.isInteger(iir) || iir < 0 || iir > 7) throw new RangeError('iir must be 0..7');
        const config = await this.getConfig();
        await this.writeEeprom(_EE_CONFIG1, (config & ~0x0707 & 0xFFFF) | (_FIR_CODES[fir] << 8) | iir);
    }

    /**
     * Set the amplifier gain; only CONFIG1 bits 13:11 change.
     * @param {number} code - Gain code 0–7.
     * @returns {Promise<void>}
     */
    async setGain(code) {
        if (!Number.isInteger(code) || code < 0 || code > 7) throw new RangeError('code must be 0..7');
        const config = await this.getConfig();
        await this.writeEeprom(_EE_CONFIG1, (config & ~0x3800 & 0xFFFF) | (code << 11));
    }

    /**
     * Read the SMBus slave address (EEPROM 0x0E bits 6:0).
     * @returns {Promise<number>} 7-bit address.
     */
    async getAddress() {
        return (await this.readEeprom(_EE_ADDRESS)) & 0x7F;
    }

    /**
     * Write a new slave address; the MSB of the word is kept. Used after the
     * next power cycle; this driver keeps the current address.
     * @param {number} address - 0x01–0x7F.
     * @returns {Promise<void>}
     */
    async setAddress(address) {
        if (!Number.isInteger(address) || address < 0x01 || address > 0x7F) throw new RangeError('address must be 0x01..0x7F');
        const word = await this.readEeprom(_EE_ADDRESS);
        await this.writeEeprom(_EE_ADDRESS, (word & 0xFF00) | address);
    }

    /**
     * Read the object temperature range TOMIN/TOMAX (PWM scaling).
     * @returns {Promise<number[]>} [toMinC, toMaxC] in °C.
     */
    async getRange() {
        const lo = await this.readEeprom(_EE_TOMIN);
        const hi = await this.readEeprom(_EE_TOMAX);
        return [lo / 100 - 273.15, hi / 100 - 273.15];
    }

    /**
     * Write the object temperature range (100 × (T + 273.15)).
     * @param {number} toMinC - Lower limit in °C.
     * @param {number} toMaxC - Upper limit in °C.
     * @returns {Promise<void>}
     */
    async setRange(toMinC, toMaxC) {
        const lo = Math.round((toMinC + 273.15) * 100);
        const hi = Math.round((toMaxC + 273.15) * 100);
        if (!(lo >= 0 && lo <= hi && hi <= 0xFFFF)) throw new RangeError('invalid temperature range');
        await this.writeEeprom(_EE_TOMIN, lo);
        await this.writeEeprom(_EE_TOMAX, hi);
    }

    /**
     * Read the flags word (command 0xF0): EEBUSY bit 7, EE_DEAD bit 5, INIT bit 4.
     * @returns {Promise<number>} Flags.
     */
    async readFlags() {
        return this._readWord(_CMD_FLAGS);
    }

    /**
     * Read the 64-bit device ID (EEPROM 0x1C–0x1F, ID_0 lowest).
     * @returns {Promise<bigint>} ID.
     */
    async readId() {
        let value = 0n;
        for (let i = 0; i < 4; i++) value |= BigInt(await this.readEeprom(_EE_ID + i)) << BigInt(16 * i);
        return value;
    }

    /**
     * Enter sleep mode (command 0xFF + PEC). Only `wake()` or a power cycle
     * brings the chip back.
     * @returns {Promise<void>}
     */
    async sleep() {
        await this._conn.write(Buffer.from([_CMD_SLEEP, crc8([this._address << 1, _CMD_SLEEP])]));
    }

    /**
     * Leave sleep mode: pull SDA low for 40 ms through the wake pin, then
     * wait 250 ms for valid data.
     * @returns {Promise<void>}
     * @throws {Error} If no wake pin was given.
     */
    async wake() {
        if (!this._wakePin) throw new Error('MLX90614 wake needs a wake pin (or a power cycle)');
        await this._wakePin.set(false);
        await _sleep(MLX90614Full.WAKE_LOW_MS);
        await this._wakePin.set(true);
        await _sleep(MLX90614Full.WAKE_VALID_MS);
    }
}

MLX90614Minimal.I2C_ADDRESS = 0x5A;
MLX90614Full.FLAG_EEBUSY = 0x80;
MLX90614Full.FLAG_EE_DEAD = 0x20;
MLX90614Full.FLAG_INIT = 0x10;
MLX90614Full.EEPROM_WAIT_MS = 10;
MLX90614Full.WAKE_LOW_MS = 40;
MLX90614Full.WAKE_VALID_MS = 250;

module.exports = { MLX90614Minimal, MLX90614Full, crc8 };
