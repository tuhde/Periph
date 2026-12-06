'use strict';

const { I2CConnection } = require('../../../src/connection/i2c');
const { EERAM47XXXFull } = require('../../../src/chips/memory/_47xxx');

async function main() {
    const connection = new I2CConnection(1, 0x50, null, null, 2);                // Create SRAM connection, (bus=1, addr=0x50, intPin=null, enPin=null, regBytes=2) → Connection
    const control = new I2CConnection(1, 0x18, null, null, 1);                   // Create control connection, (bus=1, addr=0x18, intPin=null, enPin=null, regBytes=1) → Connection
    const ram = new EERAM47XXXFull(connection, 512, control);                     // Create 47XXX driver, (connection, size=512, controlConnection) → void

    console.log('Size:', ram.size(), 'bytes');                                    // Get array size, () → number
    ram.maxChunk = 16;                                                           // Set max bytes per bus transaction, (maxChunk=30) → void
    console.log('maxChunk:', ram.maxChunk);                                      // Get max bytes per bus transaction, () → number

    await ram.writeByte(0x0010, 0xA5);                                           // Write a single byte, (address 0–size-1, value 0–255) → void
                                                                                 // no write cycle, no polling
    console.log('Byte:', '0x' + (await ram.readByte(0x0010)).toString(16));      // Read a single byte, (address 0–size-1) → number

    await ram.write(0x0100, Buffer.from(Array.from({ length: 40 }, (_, i) => i))); // Sequential write, (address, data) → void
                                                                                 // split into maxChunk-byte transactions
    console.log('Block:', (await ram.read(0x0100, 40)).toString('hex'));         // Sequential read, (address, length) → Buffer
    await ram.fill(0x0100, 40, 0xFF);                                            // Fill a range, (address, length, value=0) → void
    console.log('After fill:', (await ram.read(0x0100, 8)).toString('hex'));

    console.log('STATUS:', '0x' + (await ram.readStatus()).toString(16));        // Read the STATUS register, () → number
    console.log('AM:', await ram.arrayModified());                               // Array modified since last Store/Recall, () → boolean
    console.log('ASE:', await ram.autoStoreEnabled());                           // Auto-Store enabled, () → boolean
    await ram.setAutoStore(true);                                                // Enable/disable Auto-Store, (enable) → void
                                                                                 // non-volatile; waits TWC (1 ms)
    console.log('EVENT:', await ram.event());                                    // Hardware Store seen on HS, () → boolean
    await ram.clearEvent();                                                      // Clear the EVENT flag, () → void
    console.log('BP:', await ram.blockProtect());                                // Get block-protect bits, () → number
    await ram.setBlockProtect(0);                                                // Set block-protect bits, (bp 0–7) → void
                                                                                 // 1 = upper 1/64 ... 7 = whole array

    await ram.store();                                                           // Software Store SRAM -> EEPROM, () → void
                                                                                 // waits TSTORE (8 ms / 25 ms)
    await ram.recall();                                                          // Software Recall EEPROM -> SRAM, () → void
                                                                                 // waits TRECALL (2 ms / 5 ms)
    console.log('Recalled:', (await ram.read(0x0100, 8)).toString('hex'));

    connection.close();
    control.close();
}

main().catch(console.error);
