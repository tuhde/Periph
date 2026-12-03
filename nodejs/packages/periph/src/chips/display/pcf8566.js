'use strict';

// Command opcodes (bits 6:0; bit 7 = continuation bit C).
const _CMD_MODE_SET      = 0x40;
const _CMD_LOAD_PTR      = 0x00;
const _CMD_DEVICE_SELECT = 0x60;
const _CMD_BLINK         = 0x70;
const _CMD_BANK_SELECT   = 0x78;
const _CONTINUE          = 0x80;

// Mode set bits.
const _MODE_LP = 0x10;
const _MODE_E  = 0x08;
const _MODE_B  = 0x04;

// M1:M0 and display RAM columns per data byte, indexed by backplanes (1–4).
const _MODE_CODES       = [null, 0x01, 0x02, 0x03, 0x00];
const _COLUMNS_PER_BYTE = [null, 8, 4, 3, 2];

const _COLUMNS = 24;

function _clearBytes(backplanes) {
    return Math.ceil(_COLUMNS / _COLUMNS_PER_BYTE[backplanes]);
}

/**
 * PCF8566 24 × 4 universal LCD segment driver (NXP) — minimal interface.
 *
 * Drives an LCD with up to four backplanes and 24 segments (up to twelve
 * 7-segment digits). The chip is write-only over I²C (0x3E with SA0 = VSS,
 * 0x3F with SA0 = VDD); every transaction is `[command byte]… [data byte]…`,
 * where bit 7 of a command byte (C) marks whether another command follows.
 *
 * `init()` runs the initialization sequence in one transaction: 1:4
 * multiplex, 1/3 bias, display enabled, normal power and the RAM cleared.
 * Wait at least 1 ms after power-on before calling it.
 */
class PCF8566Minimal {
    /**
     * @param {import('../../connection/base').Connection} connection - Plain I²C connection (0x3E or 0x3F).
     */
    constructor(connection) {
        this._conn = connection;
        this._backplanes = 4;
    }

    /**
     * Initialise the chip: mode set (0xC8, continued) and load data pointer 0
     * followed by 12 zero bytes that clear all 24 columns.
     * @returns {Promise<void>}
     */
    async init() {
        this._backplanes = 4;
        const mode = _CMD_MODE_SET | _MODE_E | _MODE_CODES[4];
        await this._conn.write(Buffer.concat([
            Buffer.from([_CONTINUE | mode, _CMD_LOAD_PTR]),
            Buffer.alloc(_clearBytes(4)),
        ]));
    }

    /**
     * Zero the display RAM (all segments off) with enough zero bytes to
     * cover all 24 columns in the current drive mode.
     * @returns {Promise<void>}
     */
    async clear() {
        await this._conn.write(Buffer.concat([
            Buffer.from([_CMD_LOAD_PTR]),
            Buffer.alloc(_clearBytes(this._backplanes)),
        ]));
    }

    /**
     * Load the data pointer and write raw display data bytes. One byte covers
     * 2 columns in 1:4 mode (8 / 4 / 3 in static / 1:2 / 1:3 mode). An empty
     * `data` sends nothing.
     * @param {number} address - RAM column address, 0–23.
     * @param {Buffer|number[]} data - Display data bytes.
     * @returns {Promise<void>}
     * @throws {RangeError} If address is outside 0–23.
     */
    async writeRaw(address, data) {
        if (!Number.isInteger(address) || address < 0 || address >= _COLUMNS) {
            throw new RangeError('address must be 0..23');
        }
        if (!data || data.length === 0) return;
        await this._conn.write(Buffer.concat([Buffer.from([_CMD_LOAD_PTR | address]), Buffer.from(data)]));
    }

    /**
     * Write one 7-segment byte at RAM column `position × 2` (1:4 mode).
     * @param {number} position - Digit position, 0–11.
     * @param {number} segments - Segment byte (bits a c b DP f e g d); see SEVEN_SEG and SEG_DP.
     * @returns {Promise<void>}
     * @throws {RangeError} If position is outside 0–11.
     */
    async setDigit7seg(position, segments) {
        if (!Number.isInteger(position) || position < 0 || position >= _COLUMNS / 2) {
            throw new RangeError('position must be 0..11');
        }
        await this.writeRaw(position * 2, [segments & 0xFF]);
    }
}

/**
 * PCF8566 full interface — extends Minimal with display enable, drive mode
 * and bias, power-saving mode, blinking, RAM bank selection and device select
 * for cascaded drivers. Every mode-set command is rebuilt from the driver's
 * copy of E, LP, bias and drive mode, so changing one field keeps the others.
 */
class PCF8566Full extends PCF8566Minimal {
    /**
     * @param {import('../../connection/base').Connection} connection - Plain I²C connection (0x3E or 0x3F).
     */
    constructor(connection) {
        super(connection);
        this._enabled = true;
        this._powerSaving = false;
        this._bias = PCF8566Full.BIAS_1_3;
    }

    /**
     * Initialise the chip (see PCF8566Minimal#init) and reset the driver state.
     * @returns {Promise<void>}
     */
    async init() {
        this._enabled = true;
        this._powerSaving = false;
        this._bias = PCF8566Full.BIAS_1_3;
        await super.init();
    }

    async _sendMode() {
        let mode = _CMD_MODE_SET | _MODE_CODES[this._backplanes];
        if (this._powerSaving) mode |= _MODE_LP;
        if (this._enabled) mode |= _MODE_E;
        if (this._bias === PCF8566Full.BIAS_1_2) mode |= _MODE_B;
        await this._conn.write(Buffer.from([mode]));
    }

    /**
     * Enable the display (mode set with E = 1).
     * @returns {Promise<void>}
     */
    async enable() {
        this._enabled = true;
        await this._sendMode();
    }

    /**
     * Blank the display (E = 0); the RAM contents are kept.
     * @returns {Promise<void>}
     */
    async disable() {
        this._enabled = false;
        await this._sendMode();
    }

    /**
     * Set the drive mode and bias; display enable and power-saving are kept.
     * @param {number} backplanes - 1 (static), 2 (1:2), 3 (1:3) or 4 (1:4 multiplex).
     * @param {number} [bias=0] - 0 = 1/3 bias, 1 = 1/2 bias.
     * @returns {Promise<void>}
     * @throws {RangeError} If backplanes or bias is out of range.
     */
    async setMode(backplanes, bias = 0) {
        if (![1, 2, 3, 4].includes(backplanes)) throw new RangeError('backplanes must be 1..4');
        if (bias !== 0 && bias !== 1) throw new RangeError('bias must be 0 or 1');
        this._backplanes = backplanes;
        this._bias = bias;
        await this._sendMode();
    }

    /**
     * Switch power-saving mode (LP bit) on or off.
     * @param {boolean} on - true for power-saving mode, false for normal mode.
     * @returns {Promise<void>}
     */
    async setPowerSaving(on) {
        this._powerSaving = !!on;
        await this._sendMode();
    }

    /**
     * Set blinking.
     * @param {number} frequency - 0 = off, 1 ≈ 2 Hz, 2 ≈ 1 Hz, 3 ≈ 0.5 Hz (at 200 kHz).
     * @param {boolean} [alternateBank=false] - Alternate-RAM-bank blinking (static and 1:2 only).
     * @returns {Promise<void>}
     * @throws {RangeError} If frequency is outside 0–3.
     */
    async setBlink(frequency, alternateBank = false) {
        if (![0, 1, 2, 3].includes(frequency)) throw new RangeError('frequency must be 0..3');
        await this._conn.write(Buffer.from([_CMD_BLINK | (alternateBank ? 0x04 : 0) | frequency]));
    }

    /**
     * Select the RAM bank written to and the bank displayed (static and 1:2 only).
     * @param {number} inputBank - 0 or 1: bank that stores arriving display data.
     * @param {number} outputBank - 0 or 1: bank that is displayed.
     * @returns {Promise<void>}
     * @throws {RangeError} If a bank is not 0 or 1.
     */
    async setBank(inputBank, outputBank) {
        if (![0, 1].includes(inputBank) || ![0, 1].includes(outputBank)) {
            throw new RangeError('bank must be 0 or 1');
        }
        await this._conn.write(Buffer.from([_CMD_BANK_SELECT | (inputBank << 1) | outputBank]));
    }

    /**
     * Set the subaddress counter (cascaded drivers).
     * @param {number} subaddress - 0–7; must match the A0–A2 pins of the target device.
     * @returns {Promise<void>}
     * @throws {RangeError} If subaddress is outside 0–7.
     */
    async deviceSelect(subaddress) {
        if (!Number.isInteger(subaddress) || subaddress < 0 || subaddress > 7) {
            throw new RangeError('subaddress must be 0..7');
        }
        await this._conn.write(Buffer.from([_CMD_DEVICE_SELECT | subaddress]));
    }

    /**
     * Return the RAM columns one data byte covers in the current mode.
     * @returns {number} 8 (static), 4 (1:2), 3 (1:3) or 2 (1:4).
     */
    columnsPerByte() {
        return _COLUMNS_PER_BYTE[this._backplanes];
    }
}

PCF8566Minimal.I2C_ADDRESS = 0x3E;
/** 7-segment digit bytes 0–9 for the default 1:4 wiring (bits a c b DP f e g d). */
PCF8566Minimal.SEVEN_SEG = Object.freeze([0xED, 0x60, 0xA7, 0xE3, 0x6A, 0xCB, 0xCF, 0xE0, 0xEF, 0xEB]);
/** Decimal point bit; OR it into a SEVEN_SEG byte. */
PCF8566Minimal.SEG_DP = 0x10;
/** Blank digit. */
PCF8566Minimal.SEG_BLANK = 0x00;

PCF8566Full.BLINK_OFF    = 0;
PCF8566Full.BLINK_2_HZ   = 1;
PCF8566Full.BLINK_1_HZ   = 2;
PCF8566Full.BLINK_0_5_HZ = 3;
PCF8566Full.BIAS_1_3 = 0;
PCF8566Full.BIAS_1_2 = 1;

module.exports = { PCF8566Minimal, PCF8566Full };
