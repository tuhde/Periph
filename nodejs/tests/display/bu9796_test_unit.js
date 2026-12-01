'use strict';
// Unit test for the BU9796 — verifies the start sequence, the C bit on
// command and data transfers, the shadow RAM, the command encodings, the
// register read selection and the argument checks against the I2C mock.
const { I2CConnectionMock } = require('../../packages/periph/src/connection/i2c_mock');
const { BU9796Minimal, BU9796Full } = require('../../packages/periph/src/chips/display/bu9796');

BU9796Minimal.waitFactor = 0;   // skip the waits

let passed = 0;
let failed = 0;

function checkTrue(label, condition) {
    if (condition) { console.log('PASS', label); passed++; }
    else { console.log('FAIL', label); failed++; }
}

const eq = (buf, arr) => Buffer.compare(Buffer.from(buf), Buffer.from(arr)) === 0;
const last = (c) => c.writes[c.writes.length - 1];
const zeros = (n) => new Array(n).fill(0);

async function expectRangeError(label, fn) {
    try { await fn(); checkTrue(label, false); }
    catch (e) { checkTrue(label, e instanceof RangeError); }
}

(async () => {
    checkTrue('constants', BU9796Minimal.I2C_ADDRESS === 0x3E && BU9796Minimal.SEGMENTS === 15 && BU9796Minimal.COMMONS === 8);

    let conn = new I2CConnectionMock();
    const lcd = new BU9796Minimal(conn);
    checkTrue('constructor_no_bus', conn.writes.length === 0);
    await lcd.init();
    checkTrue('init_sequence', eq(conn.writes[0], [0xF2, 0xE2, 0xC0, 0xFC, 0x00, ...zeros(15)]));
    checkTrue('init_display_on', eq(conn.writes[1], [0xF5]));
    checkTrue('init_two_writes', conn.writes.length === 2);

    await lcd.setSegment(3, 5);
    checkTrue('set_segment_on', eq(last(conn), [0x03, 0x20]));
    await lcd.setSegment(3, 0);
    checkTrue('set_segment_accumulates', eq(last(conn), [0x03, 0x21]));
    await lcd.setSegment(3, 5, false);
    checkTrue('set_segment_off', eq(last(conn), [0x03, 0x01]));
    await lcd.setSegment(14, 7);
    checkTrue('set_segment_last', eq(last(conn), [0x0E, 0x80]));
    await expectRangeError('set_segment_seg_range', () => lcd.setSegment(15, 0));
    await expectRangeError('set_segment_com_range', () => lcd.setSegment(0, 8));
    await expectRangeError('set_segment_negative', () => lcd.setSegment(-1, 0));

    await lcd.update();
    checkTrue('update', eq(last(conn), [0x00, 0, 0, 0, 0x01, ...zeros(10), 0x80]));

    await lcd.writeRaw(13, [0xAA, 0x55]);
    checkTrue('write_raw', eq(last(conn), [0x0D, 0xAA, 0x55]));
    await lcd.update();
    checkTrue('write_raw_updates_shadow', eq(last(conn).subarray(14, 16), [0xAA, 0x55]));
    await expectRangeError('write_raw_overflow', () => lcd.writeRaw(14, [1, 2]));
    await expectRangeError('write_raw_address', () => lcd.writeRaw(15, []));
    await expectRangeError('write_raw_negative', () => lcd.writeRaw(-1, [0]));

    await lcd.clear();
    checkTrue('clear', eq(last(conn), [0x00, ...zeros(15)]));
    await lcd.update();
    checkTrue('clear_resets_shadow', eq(last(conn), [0x00, ...zeros(15)]));

    conn = new I2CConnectionMock();
    const full = new BU9796Full(conn);
    await full.init();
    checkTrue('full_init_sequence', eq(conn.writes[0], [0xF2, 0xE2, 0xC0, 0xFC, 0x00, ...zeros(15)]));

    await full.displayOff();
    checkTrue('display_off', eq(last(conn), [0xF4]));
    await full.displayOn();
    checkTrue('display_on', eq(last(conn), [0xF5]));
    await full.setInversion(true);
    checkTrue('line_inversion_keeps_display', eq(last(conn), [0xF1]));
    await full.displayOff();
    checkTrue('display_off_keeps_line_inversion', eq(last(conn), [0xF0]));
    await full.setInversion(false);
    checkTrue('frame_inversion', eq(last(conn), [0xF4]));
    await full.displayOn();

    await full.setContrast(0);
    checkTrue('contrast_0', eq(last(conn), [0xC0]));
    await full.setContrast(31);
    checkTrue('contrast_31', eq(last(conn), [0xDF]));
    await expectRangeError('contrast_range', () => full.setContrast(32));
    await expectRangeError('contrast_negative', () => full.setContrast(-1));

    await full.setDuty(false);
    checkTrue('duty_quarter', eq(last(conn), [0xFD]));
    await full.setDuty(true);
    checkTrue('duty_eighth', eq(last(conn), [0xFC]));

    const rates = [[80, 0xE2, 0xFC], [71, 0xE6, 0xFC], [64, 0xEA, 0xFC], [50, 0xEE, 0xFC],
        [233, 0xE2, 0xFE], [197, 0xE6, 0xFE], [160, 0xEA, 0xFE], [122, 0xEE, 0xFE]];
    let ok = true;
    for (const [hz, a, b] of rates) {
        await full.setFrameRate(hz);
        ok = ok && eq(last(conn), [a, b]);
    }
    checkTrue('frame_rates', ok);
    await full.setDuty(false);
    checkTrue('duty_keeps_frsel', eq(last(conn), [0xFF]));
    await full.setDuty(true);
    await expectRangeError('frame_rate_invalid', () => full.setFrameRate(100));

    await full.allPixels('on');
    checkTrue('all_pixels_on', eq(last(conn), [0xFA]));
    await full.allPixels('off');
    checkTrue('all_pixels_off', eq(last(conn), [0xF9]));
    await full.allPixels('normal');
    checkTrue('all_pixels_normal', eq(last(conn), [0xF8]));
    await expectRangeError('all_pixels_invalid', () => full.allPixels('blink'));

    conn.queueRead([0x4A]);
    checkTrue('read_register_1_value', (await full.readRegister(1)) === 0x4A);
    checkTrue('read_register_1_select', eq(last(conn), [0x8F]));
    conn.queueRead([0x24]);
    checkTrue('read_register_2_value', (await full.readRegister(2)) === 0x24);
    checkTrue('read_register_2_select', eq(last(conn), [0x90]));
    await expectRangeError('read_register_invalid', () => full.readRegister(3));

    await full.setSegment(7, 2);
    checkTrue('get_pixel_set', full.getPixel(7, 2));
    checkTrue('get_pixel_clear', !full.getPixel(7, 3));
    const n = conn.writes.length;
    full.getPixel(0, 0);
    checkTrue('get_pixel_no_bus', conn.writes.length === n);
    await expectRangeError('get_pixel_range', () => full.getPixel(15, 0));

    await full.setInversion(true);
    await full.setFrameRate(122);
    await full.setDuty(false);
    await full.softwareReset();
    checkTrue('software_reset', eq(last(conn), [0xF2]));
    await full.displayOn();
    checkTrue('reset_restores_frame_inversion', eq(last(conn), [0xF5]));
    await full.setDuty(false);
    checkTrue('reset_restores_frsel', eq(last(conn), [0xFD]));
    checkTrue('reset_keeps_shadow', full.getPixel(7, 2));

    console.log(`===DONE: ${passed} passed, ${failed} failed===`);
    process.exit(failed ? 1 : 0);
})().catch((e) => {
    console.log('FAIL exception', e.message);
    console.log(`===DONE: ${passed} passed, ${failed + 1} failed===`);
    process.exit(1);
});
