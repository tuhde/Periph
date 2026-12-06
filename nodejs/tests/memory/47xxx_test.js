'use strict';

const { I2CConnection } = require('../../packages/periph/src/connection/i2c');
const { EERAM47XXXFull } = require('../../packages/periph/src/chips/memory/_47xxx');

const I2C_BUS  = parseInt(process.env.I2C_BUS  || '1',  10);
const I2C_ADDR = parseInt(process.env.I2C_ADDR || '0x50', 16);

let passed = 0;
let failed = 0;

function checkEq(label, got, expected) {
    if (got === expected) { console.log('PASS', label); passed++; }
    else { console.log('FAIL', label + ': got', got, 'expected', expected); failed++; }
}

function checkEqBuf(label, got, expected) {
    if (Buffer.compare(got, expected) === 0) { console.log('PASS', label); passed++; }
    else { console.log('FAIL', label + ': got', got.toString('hex'), 'expected', expected.toString('hex')); failed++; }
}

function checkTrue(label, condition) {
    if (condition) { console.log('PASS', label); passed++; }
    else { console.log('FAIL', label); failed++; }
}

async function main() {
    const connection = new I2CConnection(I2C_BUS, I2C_ADDR, null, null, 2);
    const control = new I2CConnection(I2C_BUS, I2C_ADDR - 0x38, null, null, 1);
    const ram = new EERAM47XXXFull(connection, 512, control);

    checkEq('size', ram.size(), 512);

    await ram.writeByte(0x0010, 0x5A);
    checkEq('writeByte/readByte round-trip', await ram.readByte(0x0010), 0x5A);

    const DATA = Buffer.from(Array.from({ length: 100 }, (_, i) => i));
    await ram.write(0x0100, DATA);
    checkEqBuf('chunked write/read round-trip', await ram.read(0x0100, DATA.length), DATA);

    await ram.fill(0x0100, 100, 0xC3);
    checkEqBuf('fill', await ram.read(0x0100, 100), Buffer.alloc(100, 0xC3));

    await ram.write(0x01FE, [0x12, 0x34]);
    checkEqBuf('last bytes round-trip', await ram.read(0x01FE, 2), Buffer.from([0x12, 0x34]));

    let threw = false;
    try { await ram.read(0x01FF, 2); } catch (e) { threw = e instanceof RangeError; }
    checkTrue('wrap rejected', threw);

    await ram.setAutoStore(true);
    checkTrue('autoStoreEnabled', await ram.autoStoreEnabled());
    await ram.writeByte(0x0020, 0x01);
    checkTrue('arrayModified after write', await ram.arrayModified());
    await ram.setBlockProtect(0);
    checkEq('blockProtect 0', await ram.blockProtect(), 0);
    await ram.clearEvent();
    checkTrue('event cleared', !(await ram.event()));

    // Store, scramble, Recall: the stored value must return.
    await ram.write(0x0000, [0xDE, 0xAD, 0xBE, 0xEF]);
    await ram.store();
    checkTrue('arrayModified cleared by store', !(await ram.arrayModified()));
    await ram.write(0x0000, [0xFF, 0xFF, 0xFF, 0xFF]);
    await ram.recall();
    checkEqBuf('recall restores stored data', await ram.read(0x0000, 4), Buffer.from([0xDE, 0xAD, 0xBE, 0xEF]));

    // Block protect: upper 1/64 (0x1F8-0x1FF) NACKs writes.
    await ram.writeByte(0x01FF, 0x11);
    await ram.setBlockProtect(1);
    checkEq('blockProtect 1', await ram.blockProtect(), 1);
    threw = false;
    try { await ram.writeByte(0x01FF, 0x22); } catch (e) { threw = true; }
    checkTrue('protected write NACKed', threw);
    checkEq('protected byte unchanged', await ram.readByte(0x01FF), 0x11);
    await ram.setBlockProtect(0);

    connection.close();
    control.close();
    console.log('===DONE: ' + passed + ' passed, ' + failed + ' failed===');
    process.exit(failed === 0 ? 0 : 1);
}

main().catch(e => { console.error(e); process.exit(1); });
