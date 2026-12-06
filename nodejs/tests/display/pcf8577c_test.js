'use strict';
// Hardware test for the PCF8577C — an LCD driver that cannot be read back.
// Every command is checked for an I²C acknowledge; the panel shows each step
// for visual inspection. The display is left in direct drive and cleared.

const { I2CConnection } = require('../../packages/periph/src/connection/i2c');
const { PCF8577CMinimal, PCF8577CFull } = require('../../packages/periph/src/chips/display/pcf8577c');

const I2C_BUS = parseInt(process.env.I2C_BUS || '1', 10);
const I2C_ADDR = parseInt(process.env.I2C_ADDR || '0x3A', 16);

let passed = 0;
let failed = 0;

function checkTrue(label, condition) {
    if (condition) { console.log('PASS', label); passed++; }
    else { console.log('FAIL', label); failed++; }
}

async function checkOk(label, fn) {
    try { await fn(); checkTrue(label, true); }
    catch (e) { console.log(`FAIL ${label}: ${e.message}`); failed++; }
}

async function main() {
    const connection = new I2CConnection(I2C_BUS, I2C_ADDR);

    const lcd = new PCF8577CMinimal(connection);
    await checkOk('init', () => lcd.init());
    await checkOk('write_segments', () => lcd.writeSegments(0x0000FFFF));
    await checkOk('set_segment', async () => { for (let s = 1; s <= 32; s++) await lcd.setSegment(s); });
    await checkOk('write_raw', () => lcd.writeRaw([0x55, 0x2A, 0x55, 0x2A]));
    await checkOk('clear', () => lcd.clear());

    const full = new PCF8577CFull(connection);
    await checkOk('full_init', () => full.init());
    await checkOk('write_bank', () => full.writeBank(1, 0x55555555));
    await checkOk('show_bank', async () => { await full.showBank(1); await full.showBank(0); });
    await checkOk('set_mode_duplex', () => full.setMode(true));
    await checkOk('write_duplex', () => full.writeDuplex(0x0000FFFF, 0xFFFF0000));
    await checkOk('set_segment_duplex', () => full.setSegmentDuplex(1, 2, true));
    await checkOk('set_mode_direct', () => full.setMode(false));
    await checkOk('set_subaddress', () => full.setSubaddress(0));
    await checkOk('write_raw_at', () => full.writeRawAt(0, [0x0F, 0x00, 0x70, 0x00]));
    await checkOk('output_expander', () => full.outputExpander(0x0000000F));
    await checkOk('restore', async () => { await full.writeDuplex(0, 0); await full.clear(); });

    await connection.close();
    console.log(`===DONE: ${passed} passed, ${failed} failed===`);
    process.exit(failed === 0 ? 0 : 1);
}

main().catch((e) => { console.error(e); process.exit(1); });
