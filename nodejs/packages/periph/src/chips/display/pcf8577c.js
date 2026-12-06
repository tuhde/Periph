'use strict';

const _MODE = 0x80;

/** Four little-endian bytes of a 32-bit segment mask (bit 0 = S1). */
function _maskBytes(bits) {
    return Buffer.from([bits & 0xFF, (bits >>> 8) & 0xFF, (bits >>> 16) & 0xFF, (bits >>> 24) & 0xFF]);
}

/**
 * PCF8577C 32/64-segment LCD direct/duplex driver (NXP) — minimal interface.
 *
 * Drives up to 32 segments in direct drive (one backplane). The chip is
 * write-only over I²C (fixed address 0x3A); every transaction is
 * `[control byte] [segment byte]…`, where the control byte is
 * `MODE BANK V5 V4 V3 V2 V1 V0` (direct/duplex, displayed bank, segment byte
 * vector).
 *
 * `init()` blanks the display in one transaction (control byte 0x00 and four
 * zero bytes: direct drive, bank A, subaddress 0). Wait at least 1 ms after
 * power-on before calling it. The constructor makes no bus access.
 */
class PCF8577CMinimal {
    /**
     * @param {import('../../connection/base').Connection} connection - Plain I²C connection (0x3A).
     */
    constructor(connection) {
        this._conn = connection;
        this._mode = 0;
        this._bank = 0;
        this._sub = 0;
        // Shadow of the even (bank A / BP1) and odd (bank B / BP2) registers.
        this._masks = [0, 0];
    }

    _control(register) {
        return this._mode | (this._bank << 6) | (this._sub << 3) | (register & 0x07);
    }

    async _writeDirect(bank, bits) {
        this._masks[bank] = bits;
        await this._conn.write(Buffer.concat([Buffer.from([this._control(bank)]), _maskBytes(bits)]));
    }

    _current() {
        return this._masks[this._bank];
    }

    /**
     * Initialise the chip: direct drive, bank A, all 32 segments off.
     * @returns {Promise<void>}
     */
    async init() {
        this._mode = 0;
        this._bank = 0;
        this._sub = 0;
        await this._writeDirect(0, 0);
        this._masks[1] = 0;
    }

    /**
     * Switch all segments off (one transaction).
     * @returns {Promise<void>}
     */
    async clear() {
        await this.writeSegments(0);
    }

    /**
     * Switch one segment on or off; the others keep their state. Updates the
     * shadow copy and writes all four segment bytes.
     * @param {number} segment - Segment number, 1–32 (S1–S32).
     * @param {boolean} [on=true] - true to switch the segment on.
     * @returns {Promise<void>}
     * @throws {RangeError} If segment is outside 1–32.
     */
    async setSegment(segment, on = true) {
        if (!Number.isInteger(segment) || segment < 1 || segment > 32) throw new RangeError('segment must be 1..32');
        const bit = (1 << (segment - 1)) >>> 0;
        const bits = this._current();
        await this.writeSegments(on ? (bits | bit) >>> 0 : (bits & ~bit) >>> 0);
    }

    /**
     * Write all 32 segments in one transaction.
     * @param {number} bits - 32-bit mask; bit 0 = S1 … bit 31 = S32, 1 = on.
     * @returns {Promise<void>}
     */
    async writeSegments(bits) {
        await this._writeDirect(this._bank, bits >>> 0);
    }

    /**
     * Write raw segment bytes into bank A, starting at register 0 (S1–S8,
     * S9–S16, S17–S24, S25–S32; bit 0 = lowest segment of the byte).
     * @param {Buffer|number[]} data - One to four bytes.
     * @returns {Promise<void>}
     * @throws {RangeError} If data is empty or longer than four bytes.
     */
    async writeRaw(data) {
        const bytes = Buffer.from(data);
        if (bytes.length < 1 || bytes.length > 4) throw new RangeError('data must be 1..4 bytes');
        for (let i = 0; i < bytes.length; i++) {
            this._masks[0] = ((this._masks[0] & ~(0xFF << (8 * i))) | (bytes[i] << (8 * i))) >>> 0;
        }
        await this._conn.write(Buffer.concat([Buffer.from([this._control(0)]), bytes]));
    }
}

/**
 * PCF8577C full interface — extends Minimal with duplex drive (64 segments),
 * the two display memories, cascade subaddressing, raw writes with an
 * explicit segment byte vector and the output-expander use.
 *
 * The driver keeps a shadow of both memories (direct drive: bank A / B,
 * duplex: BP1 / BP2 — the register layout is identical), so single-segment
 * updates never read the chip. Switching MODE does not rewrite the data.
 */
class PCF8577CFull extends PCF8577CMinimal {
    _current() {
        return this._mode ? this._masks[0] : this._masks[this._bank];
    }

    /**
     * Write all 32 segments in one transaction. In duplex mode this loads
     * backplane 1 and keeps backplane 2.
     * @param {number} bits - 32-bit mask; bit 0 = S1 … bit 31 = S32, 1 = on.
     * @returns {Promise<void>}
     */
    async writeSegments(bits) {
        if (this._mode) await this.writeDuplex(bits, this._masks[1]);
        else await this._writeDirect(this._bank, bits >>> 0);
    }

    /**
     * Select direct (32 segments) or duplex (64 segments) drive. Sends the
     * control byte alone; the segment registers are unchanged.
     * @param {boolean} duplex - true for duplex drive (BP1 + BP2).
     * @returns {Promise<void>}
     */
    async setMode(duplex) {
        this._mode = duplex ? _MODE : 0;
        await this._conn.write(Buffer.from([this._control(0)]));
    }

    /**
     * Write both backplane masks of a duplex display. In duplex mode this is
     * one eight-byte transaction `[bp1_0, bp2_0, bp1_1, bp2_1, …]`; in direct
     * drive the data go to bank A (bp1) and bank B (bp2) in two transactions.
     * @param {number} bp1 - 32-bit mask for backplane 1 (bit 0 = S1).
     * @param {number} bp2 - 32-bit mask for backplane 2 (bit 0 = S1).
     * @returns {Promise<void>}
     */
    async writeDuplex(bp1, bp2) {
        bp1 >>>= 0;
        bp2 >>>= 0;
        if (!this._mode) {
            await this._writeDirect(0, bp1);
            await this._writeDirect(1, bp2);
            return;
        }
        this._masks = [bp1, bp2];
        const data = [this._control(0)];
        for (let i = 0; i < 4; i++) data.push((bp1 >>> (8 * i)) & 0xFF, (bp2 >>> (8 * i)) & 0xFF);
        await this._conn.write(Buffer.from(data));
    }

    /**
     * Switch one segment of one backplane on or off.
     * @param {number} segment - Segment number, 1–32.
     * @param {number} backplane - 1 or 2.
     * @param {boolean} [on=true] - true to switch the segment on.
     * @returns {Promise<void>}
     * @throws {RangeError} If segment is outside 1–32 or backplane is not 1 or 2.
     */
    async setSegmentDuplex(segment, backplane, on = true) {
        if (!Number.isInteger(segment) || segment < 1 || segment > 32) throw new RangeError('segment must be 1..32');
        if (backplane !== 1 && backplane !== 2) throw new RangeError('backplane must be 1 or 2');
        const bit = (1 << (segment - 1)) >>> 0;
        const masks = [...this._masks];
        const m = masks[backplane - 1];
        masks[backplane - 1] = on ? (m | bit) >>> 0 : (m & ~bit) >>> 0;
        await this.writeDuplex(masks[0], masks[1]);
    }

    /**
     * Load one display memory without changing which one is displayed.
     * Direct drive: bank 0 (even registers) or 1 (odd registers); in duplex
     * mode bank 0 is backplane 1 and bank 1 is backplane 2.
     * @param {number} bank - 0 (bank A) or 1 (bank B).
     * @param {number} bits - 32-bit mask; bit 0 = S1.
     * @returns {Promise<void>}
     * @throws {RangeError} If bank is not 0 or 1.
     */
    async writeBank(bank, bits) {
        if (bank !== 0 && bank !== 1) throw new RangeError('bank must be 0 or 1');
        bits >>>= 0;
        if (this._mode) {
            const masks = [...this._masks];
            masks[bank] = bits;
            await this.writeDuplex(masks[0], masks[1]);
        } else {
            await this._writeDirect(bank, bits);
        }
    }

    /**
     * Display bank A or B (direct drive). Sends the control byte alone, so
     * the segment data stay untouched.
     * @param {number} bank - 0 (bank A, even registers) or 1 (bank B, odd registers).
     * @returns {Promise<void>}
     * @throws {RangeError} If bank is not 0 or 1.
     */
    async showBank(bank) {
        if (bank !== 0 && bank !== 1) throw new RangeError('bank must be 0 or 1');
        this._bank = bank;
        await this._conn.write(Buffer.from([this._control(0)]));
    }

    /**
     * Select the cascaded device for the following writes (SBV bits V5:V3 of
     * every following control byte). Makes no bus access; the shadow copy is
     * shared by all subaddresses.
     * @param {number} subaddress - 0–7.
     * @returns {Promise<void>}
     * @throws {RangeError} If subaddress is outside 0–7.
     */
    async setSubaddress(subaddress) {
        if (!Number.isInteger(subaddress) || subaddress < 0 || subaddress > 7) throw new RangeError('subaddress must be 0..7');
        this._sub = subaddress;
    }

    /**
     * Write raw segment bytes starting at an explicit segment byte vector.
     * The control byte carries the current MODE and BANK bits and `sbv`
     * (V5:V0: subaddress << 3 | register); the vector auto-increments per
     * byte and rolls over across cascaded devices. The shadow copy is not
     * updated.
     * @param {number} sbv - Segment byte vector, 0–63.
     * @param {Buffer|number[]} data - Segment bytes (empty sends the control byte only).
     * @returns {Promise<void>}
     * @throws {RangeError} If sbv is outside 0–63.
     */
    async writeRawAt(sbv, data) {
        if (!Number.isInteger(sbv) || sbv < 0 || sbv > 63) throw new RangeError('sbv must be 0..63');
        await this._conn.write(Buffer.concat([Buffer.from([this._mode | (this._bank << 6) | sbv]), Buffer.from(data)]));
    }

    /**
     * Use the segment outputs as an I²C output expander. Identical to
     * writeSegments(); a 1 drives the output active in the LCD sense (LCD
     * bias levels apply, not logic levels).
     * @param {number} bits - 32-bit mask; bit 0 = S1.
     * @returns {Promise<void>}
     */
    async outputExpander(bits) {
        await this.writeSegments(bits);
    }
}

PCF8577CMinimal.I2C_ADDRESS = 0x3A;
/** Number of segments of one device. */
PCF8577CMinimal.SEGMENTS = 32;

module.exports = { PCF8577CMinimal, PCF8577CFull };
