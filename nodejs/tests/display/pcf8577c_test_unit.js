'use strict';
// Unit test for the PCF8577C driver — mocked I²C, no hardware.
const { I2CConnectionMock } = require('../../packages/periph/src/connection/i2c_mock');
const { PCF8577CMinimal, PCF8577CFull } = require('../../packages/periph/src/chips/display/pcf8577c');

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

async function main() {
    checkTrue('i2c_address', PCF8577CMinimal.I2C_ADDRESS === 0x3A);

    // --- Minimal ---
    let conn = new I2CConnectionMock();
    let lcd = new PCF8577CMinimal(conn);
    checkTrue('constructor_no_bus_access', conn.writes.length === 0);
    await lcd.init();
    checkTrue('init_single_transaction', conn.writes.length === 1);
    checkTrue('init_sequence', eq(conn.writes[0], [0x00, 0, 0, 0, 0]));

    await lcd.writeSegments(0x80000001);
    checkTrue('write_segments', eq(last(conn), [0x00, 0x01, 0x00, 0x00, 0x80]));
    await lcd.writeSegments(0x04030201);
    checkTrue('write_segments_byte_order', eq(last(conn), [0x00, 0x01, 0x02, 0x03, 0x04]));
    await lcd.writeSegments(0xFFFFFFFF);
    checkTrue('write_segments_all_on', eq(last(conn), [0x00, 0xFF, 0xFF, 0xFF, 0xFF]));

    await lcd.clear();
    checkTrue('clear', eq(last(conn), [0x00, 0, 0, 0, 0]));
    await lcd.setSegment(1);
    checkTrue('set_segment_1', eq(last(conn), [0x00, 0x01, 0, 0, 0]));
    await lcd.setSegment(32);
    checkTrue('set_segment_keeps_others', eq(last(conn), [0x00, 0x01, 0, 0, 0x80]));
    await lcd.setSegment(9);
    checkTrue('set_segment_9', eq(last(conn), [0x00, 0x01, 0x01, 0, 0x80]));
    await lcd.setSegment(1, false);
    checkTrue('set_segment_off', eq(last(conn), [0x00, 0x00, 0x01, 0, 0x80]));
    await checkRejects('set_segment_0_rejects', () => lcd.setSegment(0));
    await checkRejects('set_segment_33_rejects', () => lcd.setSegment(33));

    await lcd.writeRaw([0xAA]);
    checkTrue('write_raw_one_byte', eq(last(conn), [0x00, 0xAA]));
    await lcd.setSegment(2);
    checkTrue('write_raw_updates_shadow', eq(last(conn), [0x00, 0xAA, 0x01, 0, 0x80]));
    await lcd.writeRaw(Buffer.from([1, 2, 3, 4]));
    checkTrue('write_raw_four_bytes', eq(last(conn), [0x00, 1, 2, 3, 4]));
    await checkRejects('write_raw_empty_rejects', () => lcd.writeRaw([]));
    await checkRejects('write_raw_five_rejects', () => lcd.writeRaw(new Array(5).fill(0)));
    checkTrue('segments_constant', PCF8577CMinimal.SEGMENTS === 32);

    // --- Full: direct drive ---
    conn = new I2CConnectionMock();
    lcd = new PCF8577CFull(conn);
    await lcd.init();
    checkTrue('full_init_sequence', conn.writes.length === 1 && eq(conn.writes[0], [0x00, 0, 0, 0, 0]));
    await lcd.writeSegments(3);
    checkTrue('full_write_segments', eq(last(conn), [0x00, 0x03, 0, 0, 0]));

    await lcd.writeBank(1, 0x0000FF00);
    checkTrue('write_bank_b', eq(last(conn), [0x01, 0x00, 0xFF, 0x00, 0x00]));
    await lcd.writeBank(0, 0x01020304);
    checkTrue('write_bank_a', eq(last(conn), [0x00, 0x04, 0x03, 0x02, 0x01]));
    await checkRejects('write_bank_2_rejects', () => lcd.writeBank(2, 0));

    let n = conn.writes.length;
    await lcd.showBank(1);
    checkTrue('show_bank_b_control_only', eq(last(conn), [0x40]) && conn.writes.length === n + 1);
    await lcd.writeBank(0, 0x11);
    checkTrue('write_bank_keeps_displayed_bank', eq(last(conn), [0x40, 0x11, 0, 0, 0]));
    await lcd.writeBank(1, 0x22);
    checkTrue('write_bank_b_while_b_shown', eq(last(conn), [0x41, 0x22, 0, 0, 0]));
    await lcd.setSegment(1);
    checkTrue('set_segment_targets_displayed_bank', eq(last(conn), [0x41, 0x23, 0, 0, 0]));
    await lcd.showBank(0);
    checkTrue('show_bank_a_control_only', eq(last(conn), [0x00]));
    await checkRejects('show_bank_2_rejects', () => lcd.showBank(2));
    await lcd.writeRaw([0x5A]);
    checkTrue('full_write_raw_bank_a', eq(last(conn), [0x00, 0x5A]));

    // --- Full: duplex ---
    conn = new I2CConnectionMock();
    lcd = new PCF8577CFull(conn);
    await lcd.init();
    await lcd.setMode(true);
    checkTrue('set_mode_duplex', eq(last(conn), [0x80]) && conn.writes.length === 2);
    await lcd.writeDuplex(0x04030201, 0x08070605);
    checkTrue('write_duplex', eq(last(conn), [0x80, 0x01, 0x05, 0x02, 0x06, 0x03, 0x07, 0x04, 0x08]));
    await lcd.setSegmentDuplex(1, 2);
    checkTrue('set_segment_duplex_bp2', eq(last(conn), [0x80, 0x01, 0x05, 0x02, 0x06, 0x03, 0x07, 0x04, 0x08]));
    await lcd.setSegmentDuplex(1, 2, false);
    checkTrue('set_segment_duplex_off', eq(last(conn), [0x80, 0x01, 0x04, 0x02, 0x06, 0x03, 0x07, 0x04, 0x08]));
    await lcd.setSegmentDuplex(32, 1);
    checkTrue('set_segment_duplex_32', last(conn)[7] === 0x84 && last(conn)[8] === 0x08);
    await checkRejects('set_segment_duplex_bp3_rejects', () => lcd.setSegmentDuplex(1, 3));
    await checkRejects('set_segment_duplex_0_rejects', () => lcd.setSegmentDuplex(0, 1));
    await lcd.writeSegments(0x0F);
    checkTrue('duplex_write_segments_is_bp1', eq(last(conn), [0x80, 0x0F, 0x04, 0x00, 0x06, 0x00, 0x07, 0x00, 0x08]));
    await lcd.writeBank(1, 0);
    checkTrue('duplex_write_bank_is_bp2', eq(last(conn), [0x80, 0x0F, 0, 0, 0, 0, 0, 0, 0]));
    await lcd.setMode(false);
    checkTrue('set_mode_direct', eq(last(conn), [0x00]));

    conn = new I2CConnectionMock();
    lcd = new PCF8577CFull(conn);
    await lcd.init();
    await lcd.writeDuplex(1, 2);
    checkTrue('write_duplex_direct_two_transfers', conn.writes.length === 3
        && eq(conn.writes[1], [0x00, 0x01, 0, 0, 0]) && eq(conn.writes[2], [0x01, 0x02, 0, 0, 0]));

    // --- Full: cascade, raw, expander ---
    conn = new I2CConnectionMock();
    lcd = new PCF8577CFull(conn);
    await lcd.init();
    n = conn.writes.length;
    await lcd.setSubaddress(5);
    checkTrue('set_subaddress_no_bus_access', conn.writes.length === n);
    await lcd.writeSegments(1);
    checkTrue('subaddress_in_control_byte', eq(last(conn), [0x28, 0x01, 0, 0, 0]));
    await lcd.showBank(1);
    checkTrue('subaddress_with_bank', eq(last(conn), [0x68]));
    await checkRejects('subaddress_8_rejects', () => lcd.setSubaddress(8));
    await checkRejects('subaddress_negative_rejects', () => lcd.setSubaddress(-1));

    conn = new I2CConnectionMock();
    lcd = new PCF8577CFull(conn);
    await lcd.init();
    await lcd.writeRawAt(0x13, [1, 2, 3]);
    checkTrue('write_raw_at', eq(last(conn), [0x13, 1, 2, 3]));
    await lcd.showBank(1);
    await lcd.writeRawAt(0x3F, [0xFF]);
    checkTrue('write_raw_at_keeps_bank', eq(last(conn), [0x7F, 0xFF]));
    await lcd.writeRawAt(0x08, []);
    checkTrue('write_raw_at_control_only', eq(last(conn), [0x48]));
    await checkRejects('write_raw_at_64_rejects', () => lcd.writeRawAt(64, [0]));
    await lcd.showBank(0);
    await lcd.outputExpander(0xA5A5A5A5);
    checkTrue('output_expander', eq(last(conn), [0x00, 0xA5, 0xA5, 0xA5, 0xA5]));

    console.log(`===DONE: ${passed} passed, ${failed} failed===`);
    process.exit(failed === 0 ? 0 : 1);
}

main().catch((e) => { console.error(e); process.exit(1); });
