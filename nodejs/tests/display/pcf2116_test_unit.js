'use strict';
const { I2CConnectionMock } = require('../../packages/periph/src/connection/i2c_mock');
const { PCF2116Minimal, PCF2116Full } = require('../../packages/periph/src/chips/display/pcf2116');

let passed = 0;
let failed = 0;

function checkTrue(label, condition) {
    if (condition) { console.log('PASS', label); passed++; }
    else { console.log('FAIL', label); failed++; }
}

async function throwsRange(fn) {
    try { await fn(); } catch (e) { return e instanceof RangeError; }
    return false;
}

const B = (...a) => Buffer.from(a);

async function main() {
    // Minimal init: function set 2 x 24, display on, clear, entry mode increment.
    const c = new I2CConnectionMock();
    const lcd = new PCF2116Minimal(c);
    await lcd.ready();
    const last = () => c.writes[c.writes.length - 1];
    checkTrue('init_sequence', c.writes.length === 4 && c.writes[0].equals(B(0x00, 0x28))
        && c.writes[1].equals(B(0x00, 0x0C)) && c.writes[2].equals(B(0x00, 0x01))
        && c.writes[3].equals(B(0x00, 0x06)));
    checkTrue('constants', PCF2116Minimal.COLUMNS === 24 && PCF2116Minimal.ROWS === 2);

    await lcd.clear();
    checkTrue('clear', last().equals(B(0x00, 0x01)));
    await lcd.home();
    checkTrue('home', last().equals(B(0x00, 0x02)));

    await lcd.setCursor(5, 0);
    checkTrue('set_cursor_row0', last().equals(B(0x00, 0x85)));
    await lcd.setCursor(5, 1);
    checkTrue('set_cursor_row1', last().equals(B(0x00, 0xC5)));
    let n = c.writes.length;
    await lcd.setCursor(24, 0);
    await lcd.setCursor(0, 2);
    await lcd.setCursor(-1, 0);
    checkTrue('set_cursor_out_of_range', c.writes.length === n);

    await lcd.write('Hi');
    checkTrue('write', last().equals(B(0x40, 0x48, 0x69)));
    await lcd.write('aé~\x7f');
    checkTrue('write_replaces_non_ascii', last().equals(B(0x40, 0x61, 0x3F, 0x7E, 0x3F)));
    n = c.writes.length;
    await lcd.write('');
    checkTrue('write_empty', c.writes.length === n);
    await lcd.writeChar(0x1FF);
    checkTrue('write_char', last().equals(B(0x40, 0xFF)));
    await lcd.printAt(2, 1, 'X');
    checkTrue('print_at', c.writes[c.writes.length - 2].equals(B(0x00, 0xC2)) && last().equals(B(0x40, 0x58)));

    // Full: init and layouts.
    const cf = new I2CConnectionMock();
    const full = new PCF2116Full(cf);
    await full.ready();
    const f = () => cf.writes[cf.writes.length - 1];
    checkTrue('full_default_init', cf.writes[0].equals(B(0x00, 0x28)) && full.lines === 2 && full.columns === 24);
    for (const [layout, func, lines, cols] of [[PCF2116Full.LAYOUT_1X24, 0x20, 1, 24],
        [PCF2116Full.LAYOUT_2X12, 0x20, 2, 12], [PCF2116Full.LAYOUT_2X24, 0x28, 2, 24],
        [PCF2116Full.LAYOUT_4X12, 0x2C, 4, 12]]) {
        await full.configure(layout);
        checkTrue('configure_' + layout, f().equals(B(0x00, func)) && full.lines === lines && full.columns === cols);
    }
    await full.configure(PCF2116Full.LAYOUT_2X24, true);
    checkTrue('configure_generator', f().equals(B(0x00, 0x2A)));
    checkTrue('configure_invalid_throws', await throwsRange(() => full.configure(7)));
    const c4 = new I2CConnectionMock();
    const f4 = new PCF2116Full(c4, PCF2116Full.LAYOUT_4X12, true);
    await f4.ready();
    checkTrue('init_with_layout', c4.writes[0].equals(B(0x00, 0x2E)));

    await full.configure(PCF2116Full.LAYOUT_4X12);
    for (const [row, base] of [[0, 0x00], [1, 0x20], [2, 0x40], [3, 0x60]]) {
        await full.setCursor(3, row);
        checkTrue('four_line_row_' + row, f().equals(B(0x00, 0x80 | (base + 3))));
    }
    n = cf.writes.length;
    await full.setCursor(12, 0);
    await full.setCursor(0, 4);
    checkTrue('four_line_out_of_range', cf.writes.length === n);
    await full.configure(PCF2116Full.LAYOUT_1X24);
    await full.setCursor(23, 0);
    checkTrue('one_line_cursor', f().equals(B(0x00, 0x80 | 23)));
    await full.configure(PCF2116Full.LAYOUT_2X24);

    // Display control keeps state across calls.
    await full.display(false);
    checkTrue('display_off', f().equals(B(0x00, 0x08)));
    await full.display(true);
    checkTrue('display_on', f().equals(B(0x00, 0x0C)));
    await full.cursor(true, true);
    checkTrue('cursor_blink', f().equals(B(0x00, 0x0F)));
    await full.cursor(true, false);
    checkTrue('cursor_only', f().equals(B(0x00, 0x0E)));
    await full.display(false);
    checkTrue('display_off_keeps_cursor', f().equals(B(0x00, 0x0A)));
    await full.cursor(false);
    await full.display(true);
    checkTrue('cursor_off', f().equals(B(0x00, 0x0C)));

    await full.setEntryMode(true, false);
    checkTrue('entry_inc', f().equals(B(0x00, 0x06)));
    await full.setEntryMode(false, true);
    checkTrue('entry_dec_shift', f().equals(B(0x00, 0x05)));
    await full.shiftDisplay(true);
    checkTrue('shift_display_right', f().equals(B(0x00, 0x1C)));
    await full.shiftDisplay(false);
    checkTrue('shift_display_left', f().equals(B(0x00, 0x18)));
    await full.shiftCursor(true);
    checkTrue('shift_cursor_right', f().equals(B(0x00, 0x14)));
    await full.shiftCursor(false);
    checkTrue('shift_cursor_left', f().equals(B(0x00, 0x10)));

    // createChar
    const heart = [0x00, 0x0A, 0x1F, 0x1F, 0x0E, 0x04, 0x00, 0x00];
    await full.createChar(2, heart);
    const w = cf.writes;
    checkTrue('create_char_set_address', w[w.length - 3].equals(B(0x00, 0x40 | 16)));
    checkTrue('create_char_data', w[w.length - 2].equals(Buffer.from([0x40, ...heart])));
    checkTrue('create_char_restore_ddram', f().equals(B(0x00, 0x80)));
    await full.createChar(9, new Array(8).fill(0xFF));
    checkTrue('create_char_high_from_zero', w[w.length - 3].equals(B(0x00, 0x40)));
    const data = w[w.length - 2];
    checkTrue('create_char_high_data', data.length === 81 && data[0] === 0x40
        && data.subarray(17, 25).equals(Buffer.from(heart)) && data.subarray(73).equals(Buffer.alloc(8, 0x1F)));
    checkTrue('create_char_bad_index_throws', await throwsRange(() => full.createChar(16, heart)));
    checkTrue('create_char_bad_rows_throws', await throwsRange(() => full.createChar(0, [0, 0, 0])));

    await full.writeChars(Buffer.from([1, 2, 3]));
    checkTrue('write_chars', f().equals(B(0x40, 1, 2, 3)));

    // resetByInstruction
    const c5 = new I2CConnectionMock();
    const f5 = new PCF2116Full(c5);
    await f5.ready();
    c5.writes.length = 0;
    await f5.resetByInstruction();
    checkTrue('reset_by_instruction', c5.writes.length === 7
        && [0, 1, 2].every((i) => c5.writes[i].equals(B(0x00, 0x30)))
        && c5.writes[3].equals(B(0x00, 0x28)) && c5.writes[4].equals(B(0x00, 0x0C))
        && c5.writes[5].equals(B(0x00, 0x01)) && c5.writes[6].equals(B(0x00, 0x06)));

    // readBusy
    cf.queueRead(B(0x85));
    let r = await full.readBusy();
    checkTrue('read_busy', r.busy === true && r.address === 5 && f().equals(B(0x20)));
    cf.queueRead(B(0x13));
    r = await full.readBusy();
    checkTrue('read_idle', r.busy === false && r.address === 0x13);

    console.log(`===DONE: ${passed} passed, ${failed} failed===`);
    process.exit(failed === 0 ? 0 : 1);
}

main();
