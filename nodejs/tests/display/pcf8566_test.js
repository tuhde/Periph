'use strict';
// Hardware test for the PCF8566 — an LCD driver that cannot be read back.
// Every command is checked for an I²C acknowledge; the panel shows each step
// for visual inspection. The display is left in 1:4 mode and cleared.

const { I2CConnection } = require('../../packages/periph/src/connection/i2c');
const { PCF8566Minimal, PCF8566Full } = require('../../packages/periph/src/chips/display/pcf8566');

const I2C_BUS = parseInt(process.env.I2C_BUS || '1', 10);
const I2C_ADDR = parseInt(process.env.I2C_ADDR || '0x3E', 16);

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
    const SEG = PCF8566Minimal.SEVEN_SEG;

    const lcd = new PCF8566Minimal(connection);
    await checkOk('init', () => lcd.init());
    await checkOk('set_digit_7seg', async () => {
        for (let p = 0; p < 12; p++) await lcd.setDigit7seg(p, SEG[p % 10]);
    });
    await checkOk('write_raw', () => lcd.writeRaw(0, new Array(12).fill(SEG[8] | PCF8566Minimal.SEG_DP)));
    await checkOk('clear', () => lcd.clear());

    const full = new PCF8566Full(connection);
    await checkOk('full_init', () => full.init());
    checkTrue('columns_per_byte_default', full.columnsPerByte() === 2);
    await checkOk('disable_enable', async () => { await full.disable(); await full.enable(); });
    await checkOk('set_blink', async () => { await full.setBlink(PCF8566Full.BLINK_2_HZ); await full.setBlink(PCF8566Full.BLINK_OFF); });
    await checkOk('set_power_saving', async () => { await full.setPowerSaving(true); await full.setPowerSaving(false); });
    await checkOk('set_mode_static', () => full.setMode(1, PCF8566Full.BIAS_1_2));
    checkTrue('columns_per_byte_static', full.columnsPerByte() === 8);
    await checkOk('set_bank', async () => { await full.setBank(1, 1); await full.setBank(0, 0); });
    await checkOk('set_blink_alternate', async () => { await full.setBlink(PCF8566Full.BLINK_1_HZ, true); await full.setBlink(PCF8566Full.BLINK_OFF); });
    await checkOk('device_select', () => full.deviceSelect(0));
    await checkOk('restore_1_4', async () => { await full.setMode(4, PCF8566Full.BIAS_1_3); await full.clear(); });

    await connection.close();
    console.log(`===DONE: ${passed} passed, ${failed} failed===`);
    process.exit(failed === 0 ? 0 : 1);
}

main().catch((e) => { console.error(e); process.exit(1); });
