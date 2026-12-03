'use strict';
// Unit test for the PCF8566 driver — mocked I²C, no hardware.
const { I2CConnectionMock } = require('../../packages/periph/src/connection/i2c_mock');
const { PCF8566Minimal, PCF8566Full } = require('../../packages/periph/src/chips/display/pcf8566');

let passed = 0;
let failed = 0;

function checkTrue(label, condition) {
    if (condition) { console.log('PASS', label); passed++; }
    else { console.log('FAIL', label); failed++; }
}

async function checkRejects(label, fn) {
    try { await fn(); checkTrue(label, false); }
    catch (e) { checkTrue(label, e instanceof RangeError); }
}

const last = (c) => c.writes[c.writes.length - 1];
const eq = (buf, arr) => Buffer.from(buf).equals(Buffer.from(arr));
const zeros = (n) => new Array(n).fill(0);
const SEG = PCF8566Minimal.SEVEN_SEG;

async function main() {
    // --- Minimal ---
    let conn = new I2CConnectionMock();
    let lcd = new PCF8566Minimal(conn);
    checkTrue('constructor_no_bus_access', conn.writes.length === 0);
    await lcd.init();
    checkTrue('init_single_transaction', conn.writes.length === 1);
    checkTrue('init_sequence', eq(conn.writes[0], [0xC8, 0x00, ...zeros(12)]));

    await lcd.clear();
    checkTrue('clear_1_4', eq(last(conn), [0x00, ...zeros(12)]));
    await lcd.writeRaw(5, [0xAB, 0xCD]);
    checkTrue('write_raw', eq(last(conn), [0x05, 0xAB, 0xCD]));
    await lcd.writeRaw(23, Buffer.from([0x01]));
    checkTrue('write_raw_last_column', eq(last(conn), [0x17, 0x01]));
    const n = conn.writes.length;
    await lcd.writeRaw(3, []);
    checkTrue('write_raw_empty_is_noop', conn.writes.length === n);
    await checkRejects('write_raw_negative_rejects', () => lcd.writeRaw(-1, [1]));
    await checkRejects('write_raw_24_rejects', () => lcd.writeRaw(24, [1]));

    await lcd.setDigit7seg(3, SEG[7]);
    checkTrue('set_digit_7seg', eq(last(conn), [0x06, 0xE0]));
    await lcd.setDigit7seg(11, SEG[8] | PCF8566Minimal.SEG_DP);
    checkTrue('set_digit_7seg_dp_last', eq(last(conn), [0x16, 0xFF]));
    await checkRejects('set_digit_7seg_12_rejects', () => lcd.setDigit7seg(12, 0));
    checkTrue('seven_seg_table', SEG.join(',') === [0xED, 0x60, 0xA7, 0xE3, 0x6A, 0xCB, 0xCF, 0xE0, 0xEF, 0xEB].join(','));

    // --- Full ---
    conn = new I2CConnectionMock();
    lcd = new PCF8566Full(conn);
    await lcd.init();
    checkTrue('full_init_sequence', eq(conn.writes[0], [0xC8, 0x00, ...zeros(12)]));
    checkTrue('columns_per_byte_default', lcd.columnsPerByte() === 2);

    await lcd.disable();
    checkTrue('disable', eq(last(conn), [0x40]));
    await lcd.enable();
    checkTrue('enable', eq(last(conn), [0x48]));

    await lcd.setMode(1, PCF8566Full.BIAS_1_2);
    checkTrue('set_mode_static_half_bias', eq(last(conn), [0x4D]));
    checkTrue('columns_per_byte_static', lcd.columnsPerByte() === 8);
    await lcd.clear();
    checkTrue('clear_static', eq(last(conn), [0x00, 0, 0, 0]));
    await lcd.setMode(2);
    checkTrue('set_mode_1_2', eq(last(conn), [0x4A]));
    checkTrue('columns_per_byte_1_2', lcd.columnsPerByte() === 4);
    await lcd.clear();
    checkTrue('clear_1_2', eq(last(conn), [0x00, ...zeros(6)]));
    await lcd.setMode(3);
    checkTrue('set_mode_1_3', eq(last(conn), [0x4B]));
    checkTrue('columns_per_byte_1_3', lcd.columnsPerByte() === 3);
    await lcd.clear();
    checkTrue('clear_1_3', eq(last(conn), [0x00, ...zeros(8)]));
    await lcd.setMode(4, PCF8566Full.BIAS_1_3);
    checkTrue('set_mode_1_4', eq(last(conn), [0x48]));
    await checkRejects('set_mode_backplanes_rejects', () => lcd.setMode(5));
    await checkRejects('set_mode_bias_rejects', () => lcd.setMode(4, 2));

    await lcd.setPowerSaving(true);
    checkTrue('power_saving_on', eq(last(conn), [0x58]));
    await lcd.setMode(2, 1);
    checkTrue('set_mode_keeps_lp', eq(last(conn), [0x5E]));
    await lcd.disable();
    checkTrue('disable_keeps_lp_mode', eq(last(conn), [0x56]));
    await lcd.enable();
    await lcd.setPowerSaving(false);
    checkTrue('power_saving_off', eq(last(conn), [0x4E]));

    await lcd.setBlink(PCF8566Full.BLINK_1_HZ);
    checkTrue('set_blink', eq(last(conn), [0x72]));
    await lcd.setBlink(PCF8566Full.BLINK_0_5_HZ, true);
    checkTrue('set_blink_alternate', eq(last(conn), [0x77]));
    await lcd.setBlink(PCF8566Full.BLINK_OFF);
    checkTrue('set_blink_off', eq(last(conn), [0x70]));
    await checkRejects('set_blink_rejects', () => lcd.setBlink(4));

    await lcd.setBank(1, 0);
    checkTrue('set_bank_1_0', eq(last(conn), [0x7A]));
    await lcd.setBank(0, 1);
    checkTrue('set_bank_0_1', eq(last(conn), [0x79]));
    await checkRejects('set_bank_rejects', () => lcd.setBank(2, 0));

    await lcd.deviceSelect(5);
    checkTrue('device_select', eq(last(conn), [0x65]));
    await checkRejects('device_select_rejects', () => lcd.deviceSelect(8));

    console.log(`===DONE: ${passed} passed, ${failed} failed===`);
    process.exit(failed === 0 ? 0 : 1);
}

main().catch((e) => { console.error(e); process.exit(1); });
