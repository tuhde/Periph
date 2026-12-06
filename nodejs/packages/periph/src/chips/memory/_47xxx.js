'use strict';

const REG_STATUS = 0x00;
const REG_COMMAND = 0x55;
const CMD_STORE = 0x33;
const CMD_RECALL = 0xDD;
const AM = 0x80;
const BP_MASK = 0x1C;
const ASE = 0x02;
const EVENT = 0x01;
const TWC_MS = 1;

const sleep = (ms) => new Promise((resolve) => setTimeout(resolve, ms));

/**
 * 47L04/47C04/47L16/47C16 4/16 Kbit I2C EERAM — minimal interface.
 *
 * SRAM that is copied to a backup EEPROM automatically on power loss
 * (Auto-Store, needs a VCAP capacitor) and back at power-up. SRAM accesses
 * complete at bus speed — no write cycle, no ACK polling, unlimited
 * endurance. This class only uses the SRAM address and never touches the
 * control registers.
 *
 * Memory layout: 0x000-0x1FF (512 bytes, 47X04) or 0x000-0x7FF (2,048 bytes,
 * 47X16), 2-byte big-endian address. A write to a block-protected address is
 * NACKed by the chip and surfaces as the bus layer's error.
 */
class EERAM47XXXMinimal {
    /**
     * @param {import('../../connection/register_connection').RegisterConnection} connection - I²C or SMBus register connection with regBytes=2 at the SRAM address (0x50, 0x52, 0x54 or 0x56).
     * @param {number} [size=512] - Array size in bytes: 512 (47X04) or 2048 (47X16).
     * @throws {RangeError} If size is not 512 or 2048.
     */
    constructor(connection, size = 512) {
        if (size !== 512 && size !== 2048) throw new RangeError('size must be 512 or 2048');
        this._conn = connection;
        this._size = size;
    }

    _checkAddress(address) {
        if (!Number.isInteger(address) || address < 0 || address >= this._size) {
            throw new RangeError('address outside array');
        }
    }

    /**
     * Read a single byte (random read).
     * @param {number} address - Memory address 0 to size-1.
     * @returns {Promise<number>} Byte value 0-255.
     * @throws {RangeError} If the address is outside the array.
     */
    async readByte(address) {
        this._checkAddress(address);
        return (await this._conn.readReg(address, 1))[0];
    }

    /**
     * Write a single byte (byte write); resolves when the transfer completes.
     * @param {number} address - Memory address 0 to size-1.
     * @param {number} value - Byte value 0-255.
     * @returns {Promise<void>}
     * @throws {RangeError} If the address is outside the array.
     */
    async writeByte(address, value) {
        this._checkAddress(address);
        await this._conn.writeReg(address, value & 0xFF);
    }
}

/**
 * 47XXX full interface — extends minimal with block access and the control registers.
 *
 * Adds chunked sequential read/write/fill, the STATUS register (AM, ASE,
 * BP, EVENT) and the software Store / Recall commands. Ranges that would run
 * past the last address are rejected instead of silently wrapping to 0x000.
 */
class EERAM47XXXFull extends EERAM47XXXMinimal {
    /**
     * @param {import('../../connection/register_connection').RegisterConnection} connection - Register connection with regBytes=2 at the SRAM address (0x50-0x56).
     * @param {number} size - Array size in bytes: 512 or 2048.
     * @param {import('../../connection/register_connection').RegisterConnection} controlConnection - Register connection with regBytes=1 at the control address (0x18, 0x1A, 0x1C or 0x1E; SRAM address - 0x38).
     */
    constructor(connection, size, controlConnection) {
        super(connection, size);
        if (!controlConnection) throw new TypeError('controlConnection is required');
        this._ctrl = controlConnection;
        this._maxChunk = 30;
    }

    /**
     * Maximum data bytes per bus transaction (default 30; Arduino Wire limits transfers to 32 bytes including the 2 address bytes).
     * @type {number}
     */
    get maxChunk() { return this._maxChunk; }

    set maxChunk(value) {
        if (!Number.isInteger(value) || value < 1) throw new RangeError('maxChunk must be >= 1');
        this._maxChunk = value;
    }

    _checkRange(address, length) {
        if (!Number.isInteger(address) || !Number.isInteger(length) ||
            length < 0 || address < 0 || address + length > this._size) {
            throw new RangeError('range outside array');
        }
    }

    /**
     * Array size in bytes.
     * @returns {number} 512 or 2048.
     */
    size() { return this._size; }

    /**
     * Sequential read, split into transactions of at most maxChunk bytes.
     * @param {number} address - Starting address.
     * @param {number} length - Number of bytes to read.
     * @returns {Promise<Buffer>} `length` bytes.
     * @throws {RangeError} If address..address+length is not inside the array.
     */
    async read(address, length) {
        this._checkRange(address, length);
        const parts = [];
        while (length > 0) {
            const n = Math.min(length, this._maxChunk);
            parts.push(await this._conn.readReg(address, n));
            address += n;
            length -= n;
        }
        return Buffer.concat(parts);
    }

    /**
     * Sequential write, split into transactions of at most maxChunk bytes; no delay between chunks.
     * @param {number} address - Starting address.
     * @param {Buffer|number[]} data - Bytes to write.
     * @returns {Promise<void>}
     * @throws {RangeError} If address..address+data.length is not inside the array.
     */
    async write(address, data) {
        const buf = Buffer.from(data);
        this._checkRange(address, buf.length);
        for (let off = 0; off < buf.length; off += this._maxChunk) {
            await this._conn.writeReg(address + off, buf.subarray(off, off + this._maxChunk));
        }
    }

    /**
     * Write `value` over a range, in maxChunk-sized transactions.
     * @param {number} address - Starting address.
     * @param {number} length - Number of bytes to fill.
     * @param {number} [value=0] - Byte value 0-255.
     * @returns {Promise<void>}
     * @throws {RangeError} If address..address+length is not inside the array.
     */
    async fill(address, length, value = 0) {
        this._checkRange(address, length);
        while (length > 0) {
            const n = Math.min(length, this._maxChunk);
            await this._conn.writeReg(address, Buffer.alloc(n, value & 0xFF));
            address += n;
            length -= n;
        }
    }

    /**
     * Read the STATUS register.
     * @returns {Promise<number>} STATUS byte (bit 7 AM, bits 4:2 BP, bit 1 ASE, bit 0 EVENT).
     */
    async readStatus() {
        return (await this._ctrl.readReg(REG_STATUS, 1))[0];
    }

    async _writeStatus(value) {
        await this._ctrl.writeReg(REG_STATUS, value & 0xFF);
        await sleep(TWC_MS);
    }

    /**
     * Whether the SRAM was written since the last Store/Recall (AM bit).
     * @returns {Promise<boolean>}
     */
    async arrayModified() { return ((await this.readStatus()) & AM) !== 0; }

    /**
     * Whether Auto-Store on power-down is enabled (ASE bit).
     * @returns {Promise<boolean>}
     */
    async autoStoreEnabled() { return ((await this.readStatus()) & ASE) !== 0; }

    /**
     * Enable or disable Auto-Store (read-modify-write of STATUS, waits TWC 1 ms).
     * @param {boolean} enable - True to enable.
     * @returns {Promise<void>}
     */
    async setAutoStore(enable) {
        let s = (await this.readStatus()) & (BP_MASK | ASE | EVENT);
        s = enable ? (s | ASE) : (s & ~ASE);
        await this._writeStatus(s);
    }

    /**
     * Whether a Hardware Store pulse was detected on HS (EVENT bit).
     * @returns {Promise<boolean>}
     */
    async event() { return ((await this.readStatus()) & EVENT) !== 0; }

    /**
     * Clear the EVENT flag (read-modify-write of STATUS, waits TWC).
     * @returns {Promise<void>}
     */
    async clearEvent() {
        await this._writeStatus((await this.readStatus()) & (BP_MASK | ASE));
    }

    /**
     * Block-protect setting BP2:BP0.
     * @returns {Promise<number>} 0 (none) to 7 (whole array); 1 = upper 1/64 ... 6 = upper 1/2.
     */
    async blockProtect() { return ((await this.readStatus()) & BP_MASK) >> 2; }

    /**
     * Write the block-protect bits BP2:BP0 (waits TWC).
     * @param {number} bp - 0 (none) to 7 (whole array).
     * @returns {Promise<void>}
     * @throws {RangeError} If bp is outside 0-7.
     */
    async setBlockProtect(bp) {
        if (!Number.isInteger(bp) || bp < 0 || bp > 7) throw new RangeError('bp must be 0-7');
        const s = (await this.readStatus()) & (ASE | EVENT);
        await this._writeStatus(s | (bp << 2));
    }

    /**
     * Software Store (SRAM -> EEPROM); waits TSTORE (8 ms for 512 bytes, 25 ms for 2048 bytes).
     * @returns {Promise<void>}
     */
    async store() {
        await this._ctrl.writeReg(REG_COMMAND, CMD_STORE);
        await sleep(this._size === 512 ? 8 : 25);
    }

    /**
     * Software Recall (EEPROM -> SRAM); waits TRECALL (2 ms for 512 bytes, 5 ms for 2048 bytes).
     * @returns {Promise<void>}
     */
    async recall() {
        await this._ctrl.writeReg(REG_COMMAND, CMD_RECALL);
        await sleep(this._size === 512 ? 2 : 5);
    }
}

module.exports = { EERAM47XXXMinimal, EERAM47XXXFull };
