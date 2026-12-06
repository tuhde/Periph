'use strict';

const { I2CConnection } = require('../../../src/connection/i2c');
const { EERAM47XXXFull } = require('../../../src/chips/memory/_47xxx');

async function main() {
    const connection = new I2CConnection(1, 0x50, null, null, 2);                // Create SRAM connection, (bus=1, addr=0x50, intPin=null, enPin=null, regBytes=2) → Connection
    const control = new I2CConnection(1, 0x18, null, null, 1);                   // Create control connection, (bus=1, addr=0x18, intPin=null, enPin=null, regBytes=1) → Connection
    const ram = new EERAM47XXXFull(connection, 2048, control);                     // Create 47XXX driver, (connection, size=512, controlConnection) → void

    // --- Power-fail-safe boot counter ---
    // A 4-byte big-endian counter at 0x000. With Auto-Store enabled and a VCAP
    // capacitor fitted it survives every power cut.
    const counter = ((await ram.read(0x0000, 4)).readUInt32BE(0) + 1) >>> 0;     // Sequential read, (address, length) → Buffer
    const cbuf = Buffer.alloc(4);
    cbuf.writeUInt32BE(counter, 0);
    await ram.write(0x0000, cbuf);                                               // Sequential write, (address, data) → void
    console.log('Boot count:', counter);

    // --- STATUS ---
    await ram.setAutoStore(true);                                                // Enable/disable Auto-Store, (enable) → void
    console.log('AM=' + await ram.arrayModified() +                              // Array modified, () → boolean
        ' ASE=' + await ram.autoStoreEnabled() +                                 // Auto-Store enabled, () → boolean
        ' BP=' + await ram.blockProtect() +                                      // Get block-protect bits, () → number
        ' EVENT=' + await ram.event());                                          // Hardware Store seen on HS, () → boolean

    // --- Logger: 100 records of 16 bytes, back-to-back with no delays ---
    // SRAM has no write cycle, so the records go in at full bus speed.
    const LOG_BASE = 0x0010, RECORD = 16, COUNT = 100;
    const t0 = process.hrtime.bigint();
    for (let i = 0; i < COUNT; i++) {
        const rec = Buffer.alloc(RECORD);
        rec.writeUInt32BE(i, 0);
        rec.writeUInt32BE(counter, 4);
        await ram.write(LOG_BASE + i * RECORD, rec);                             // Sequential write, (address, data) → void
    }
    const dt = Number(process.hrtime.bigint() - t0) / 1e9;
    console.log(`Logged ${COUNT * RECORD} bytes in ${dt.toFixed(3)} s = ${Math.round(COUNT * RECORD / dt)} B/s`);

    // --- Store, scramble, Recall ---
    await ram.write(0x0000, cbuf);                                               // Sequential write, (address, data) → void
    await ram.store();                                                           // Software Store SRAM -> EEPROM, () → void
    await ram.write(0x0000, [0xFF, 0xFF, 0xFF, 0xFF]);                           // Sequential write, (address, data) → void
    await ram.recall();                                                          // Software Recall EEPROM -> SRAM, () → void
    console.log('Counter survived recall:', (await ram.read(0x0000, 4)).readUInt32BE(0) === counter);

    // --- Block protect: upper 1/64 (0x7E0-0x7FF on a 2048-byte part) ---
    const last = ram.size() - 1;                                                 // Get array size, () → number
    await ram.writeByte(last, 0x55);                                             // Write a single byte, (address, value) → void
    await ram.setBlockProtect(1);                                                // Set block-protect bits, (bp 0–7) → void
    try {
        await ram.writeByte(last, 0xAA);                                         // Write a single byte, (address, value) → void
        console.log('Protected write was accepted (unexpected)');
    } catch (e) {
        console.log('Protected write NACKed as expected');
    }
    console.log('Byte unchanged:', (await ram.readByte(last)) === 0x55);         // Read a single byte, (address) → number
    await ram.setBlockProtect(0);                                                // Set block-protect bits, (bp 0–7) → void
    await ram.clearEvent();                                                      // Clear the EVENT flag, () → void
    await ram.fill(LOG_BASE, COUNT * RECORD, 0);                                 // Fill a range, (address, length, value=0) → void

    connection.close();
    control.close();
}

main().catch(console.error);
