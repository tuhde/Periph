'use strict';
const { I2CConnectionMock } = require('../../packages/periph/src/connection/i2c_mock');
const { PCF2119Minimal, PCF2119Full } = require('../../packages/periph/src/chips/display/pcf2119');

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
const ins = (...xs) => xs.map((x) => B(0x00, x));
const same = (a, b) => a.length === b.length && a.every((x, i) => x.equals(b[i]));
const ext = (...xs) => ins(0x35, ...xs, 0x34);
const dat = (first, n) => Buffer.concat([B(first), Buffer.alloc(n)]);

async function main() {
    // Minimal init: initialisation by instruction, CGRAM zeroing, clear, entry, display on.
    const c = new I2CConnectionMock();
    const lcd = new PCF2119Minimal(c);
    await lcd.ready();
    const last = () => c.writes[c.writes.length - 1];
    checkTrue('init_sequence', same(c.writes, [
        ...ins(0x30, 0x30, 0x30, 0x35, 0x02, 0x04, 0x08, 0x10, 0x42, 0x80, 0xC0, 0x34, 0x08, 0x80, 0x40),
        dat(0x40, 128), ...ins(0x01, 0x06, 0x0C)]));
    checkTrue('constants', PCF2119Minimal.ROWS === 2 && lcd.columns === 16 && lcd.rows === 2);

    for (const [v, code, label] of [[5.0, 40, 'init_vlcd'], [2.2, 5, 'vlcd_min'], [6.5, 58, 'vlcd_max']]) {
        const c2 = new I2CConnectionMock();
        const l = new PCF2119Minimal(c2, 2119, 'A', v);
        await l.ready();
        checkTrue(label, c2.writes[9].equals(B(0x00, 0x80 | code)));
    }
    checkTrue('vlcd_low_raises', await throwsRange(() => new PCF2119Minimal(new I2CConnectionMock(), 2119, 'A', 2.0)));
    checkTrue('vlcd_high_raises', await throwsRange(() => new PCF2119Minimal(new I2CConnectionMock(), 2119, 'A', 7.0)));
    checkTrue('bad_variant', await throwsRange(() => new PCF2119Minimal(new I2CConnectionMock(), 2116)));
    checkTrue('bad_charset', await throwsRange(() => new PCF2119Minimal(new I2CConnectionMock(), 2119, 'W')));
    checkTrue('bad_charset_2113', await throwsRange(() => new PCF2119Minimal(new I2CConnectionMock(), 2113, 'R')));

    await lcd.clear();
    checkTrue('clear', last().equals(B(0x00, 0x01)));
    await lcd.home();
    checkTrue('home', last().equals(B(0x00, 0x02)));

    await lcd.setCursor(5, 0);
    checkTrue('set_cursor_row0', last().equals(B(0x00, 0x85)));
    await lcd.setCursor(5, 1);
    checkTrue('set_cursor_row1', last().equals(B(0x00, 0xC5)));
    let n = c.writes.length;
    await lcd.setCursor(16, 0);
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

    // PCF2113: 12 columns; set E offsets ASCII by 0x80.
    const c3 = new I2CConnectionMock();
    const l3 = new PCF2119Minimal(c3, 2113, 'E');
    await l3.ready();
    checkTrue('pcf2113_columns', l3.columns === 12);
    await l3.write('A~ ');
    checkTrue('charset_e_offset', c3.writes[c3.writes.length - 1].equals(B(0x40, 0xC1, 0xFE, 0xA0)));

    // Set R: init and clear use the blank 0xA0, never Clear display.
    const c4 = new I2CConnectionMock();
    const l4 = new PCF2119Minimal(c4, 2119, 'r');
    await l4.ready();
    const blanks = Buffer.concat([B(0x40), Buffer.alloc(80, 0xA0)]);
    checkTrue('charset_r_init', !c4.writes.some((w) => w.equals(B(0x00, 0x01))) && c4.writes.some((w) => w.equals(blanks)));
    c4.writes.length = 0;
    await l4.clear();
    checkTrue('charset_r_clear', same(c4.writes, [...ins(0x06, 0x80), blanks, ...ins(0x02, 0x06)]));

    // Full: layouts.
    const cf = new I2CConnectionMock();
    const full = new PCF2119Full(cf);
    await full.ready();
    const f = () => cf.writes[cf.writes.length - 1];
    checkTrue('full_default_init', cf.writes[3].equals(B(0x00, 0x35)) && full.rows === 2 && full.columns === 16);
    for (const [layout, func, rows, cols] of [[PCF2119Full.LAYOUT_1_LINE, 0x30, 1, 32],
        [PCF2119Full.LAYOUT_1_LINE_MUX9, 0x36, 1, 16], [PCF2119Full.LAYOUT_2_LINES, 0x34, 2, 16]]) {
        await full.configure(layout);
        checkTrue('configure_' + layout, f().equals(B(0x00, func)) && full.rows === rows && full.columns === cols);
    }
    checkTrue('configure_invalid_raises', await throwsRange(() => full.configure(7)));
    await full.configure(PCF2119Full.LAYOUT_1_LINE);
    await full.setCursor(31, 0);
    checkTrue('one_line_cursor', f().equals(B(0x00, 0x80 | 31)));
    await full.configure(PCF2119Full.LAYOUT_2_LINES);

    // Display control keeps state across calls.
    await full.display(false);
    checkTrue('display_off', f().equals(B(0x00, 0x08)));
    await full.display(true);
    checkTrue('display_on', f().equals(B(0x00, 0x0C)));
    await full.cursor(true, true);
    checkTrue('cursor_blink', f().equals(B(0x00, 0x0F)));
    await full.cursor(false);
    await full.display(true);
    checkTrue('cursor_off', f().equals(B(0x00, 0x0C)));
    await full.setEntryMode(true, false);
    checkTrue('entry_inc', f().equals(B(0x00, 0x06)));
    await full.setEntryMode(false, true);
    checkTrue('entry_dec_shift', f().equals(B(0x00, 0x05)));
    await full.setEntryMode(true);
    await full.shiftDisplay(true);
    checkTrue('shift_display_right', f().equals(B(0x00, 0x1C)));
    await full.shiftDisplay(false);
    checkTrue('shift_display_left', f().equals(B(0x00, 0x18)));
    await full.shiftCursor(true);
    checkTrue('shift_cursor_right', f().equals(B(0x00, 0x14)));
    await full.shiftCursor(false);
    checkTrue('shift_cursor_left', f().equals(B(0x00, 0x10)));

    // Extended table operations: H = 1, instruction, H = 0.
    cf.writes.length = 0;
    await full.setVlcd(5.0);
    checkTrue('set_vlcd', same(cf.writes, ext(0x80 | 40)));
    cf.writes.length = 0;
    await full.setVlcd(null);
    checkTrue('set_vlcd_off', same(cf.writes, ext(0x80)));
    cf.writes.length = 0;
    await full.setIconVlcd(4.0);
    checkTrue('set_icon_vlcd', same(cf.writes, ext(0xC0 | 27)));
    checkTrue('set_vlcd_range', await throwsRange(() => full.setVlcd(7.0)));
    cf.writes.length = 0;
    await full.setVoltageMultiplier(3);
    checkTrue('set_voltage_multiplier', same(cf.writes, ext(0x41)));
    checkTrue('set_voltage_multiplier_bad', await throwsRange(() => full.setVoltageMultiplier(5)));
    for (const [level, code] of [[0, 0], [1, 2], [2, 1], [3, 3]]) {
        cf.writes.length = 0;
        await full.setTemperatureCoefficient(level);
        checkTrue('temperature_' + level, same(cf.writes, ext(0x10 | code)));
    }
    checkTrue('temperature_bad', await throwsRange(() => full.setTemperatureCoefficient(4)));
    cf.writes.length = 0;
    await full.setOrientation(true, true);
    checkTrue('set_orientation', same(cf.writes, ext(0x07)));
    await full.setOrientation(false, false);
    cf.writes.length = 0;
    await full.setScreen(true);
    checkTrue('set_screen', same(cf.writes, ext(0x03)));
    await full.setScreen(false);

    // createChar: CGRAM address through DDRAM bit 6 / CGRAM address, DDRAM address restored.
    const heart = [0x00, 0x0A, 0x1F, 0x1F, 0x0E, 0x04, 0x00, 0x00];
    await full.setCursor(3, 1);
    cf.writes.length = 0;
    await full.createChar(2, heart);
    checkTrue('create_char', same(cf.writes, [...ins(0x80, 0x40 | 16), Buffer.from([0x40, ...heart]), ...ins(0xC3)]));
    cf.writes.length = 0;
    await full.createChar(9, new Array(8).fill(0xFF));
    checkTrue('create_char_high', same(cf.writes, [...ins(0xC0, 0x40 | 8), Buffer.from([0x40, ...new Array(8).fill(0x1F)]), ...ins(0xC3)]));
    checkTrue('create_char_bad_index', await throwsRange(() => full.createChar(16, heart)));
    checkTrue('create_char_bad_rows', await throwsRange(() => full.createChar(0, [0, 0, 0, 0, 0, 0, 0])));
    await full.setEntryMode(false, false);
    cf.writes.length = 0;
    await full.createChar(0, heart);
    checkTrue('create_char_forces_increment', cf.writes[0].equals(B(0x00, 0x06)) && f().equals(B(0x00, 0x04)));
    await full.setEntryMode(true, false);

    // Icons: icon n is bit 4 - n % 5 of CGRAM address n // 5.
    await full.setCursor(0, 0);
    cf.writes.length = 0;
    await full.setIcon(7, true);
    checkTrue('set_icon', same(cf.writes, [...ins(0x80, 0x41), B(0x40, 0x04), ...ins(0x80)]));
    cf.writes.length = 0;
    await full.setIcon(9, true);
    checkTrue('set_icon_same_address', cf.writes[2].equals(B(0x40, 0x05)));
    cf.writes.length = 0;
    await full.setIcon(7, false);
    checkTrue('set_icon_off', cf.writes[2].equals(B(0x40, 0x01)));
    checkTrue('set_icon_range', await throwsRange(() => full.setIcon(160, true)));
    cf.writes.length = 0;
    await full.setIcon(0, true, true);
    checkTrue('set_icon_blink_disabled_no_odd_write', cf.writes.length === 4);

    // Blink on: icon control bits, then the odd-phase bytes from the icon state.
    cf.writes.length = 0;
    await full.setIconMode(false, true, false);
    checkTrue('set_icon_mode_blink', same(cf.writes.slice(0, 3), ext(0x0A)) && cf.writes[3].equals(B(0x00, 0x80))
        && cf.writes[4].equals(B(0x00, 0x60)));
    const odd = cf.writes[5];
    checkTrue('odd_phase_bytes', odd.length === 33 && odd[0] === 0x40 && odd[1] === 0x00 && odd[2] === 0x01);
    cf.writes.length = 0;
    await full.setIcon(1, true, true);
    checkTrue('set_icon_blink_enabled_writes_odd', cf.writes[2].equals(B(0x40, 0x18)) && cf.writes[6].equals(B(0x40, 0x00)));
    cf.writes.length = 0;
    await full.setIconMode(true, false, true);
    checkTrue('set_icon_mode_bits', same(cf.writes, ext(0x0D)));
    await full.setIconMode(false, false, false);
    cf.writes.length = 0;
    await full.clearIcons();
    checkTrue('clear_icons', same(cf.writes, [...ins(0x80, 0x40), dat(0x40, 32), ...ins(0x80)]));
    const c5 = new I2CConnectionMock();
    const f5 = new PCF2119Full(c5, 2113);
    await f5.ready();
    c5.writes.length = 0;
    await f5.clearIcons();
    checkTrue('clear_icons_2113', c5.writes[2].equals(dat(0x40, 24)));
    checkTrue('set_icon_range_2113', await throwsRange(() => f5.setIcon(120, true)));

    await full.writeChars(B(1, 2, 3));
    checkTrue('write_chars', f().equals(B(0x40, 1, 2, 3)));

    // resetByInstruction repeats the initialisation with the current settings.
    const c6 = new I2CConnectionMock();
    const f6 = new PCF2119Full(c6, 2119, 'A', 5.0);
    await f6.ready();
    await f6.setVoltageMultiplier(3);
    await f6.configure(PCF2119Full.LAYOUT_1_LINE);
    c6.writes.length = 0;
    await f6.resetByInstruction();
    checkTrue('reset_by_instruction', same(c6.writes.slice(0, 12),
        ins(0x30, 0x30, 0x30, 0x31, 0x02, 0x04, 0x08, 0x10, 0x41, 0x80 | 40, 0xC0, 0x30)));

    // readBusy
    cf.setRegister(0x00, [0x85]);
    let r = await full.readBusy();
    checkTrue('read_busy', r.busy === true && r.address === 5);
    cf.setRegister(0x00, [0x13]);
    r = await full.readBusy();
    checkTrue('read_idle', r.busy === false && r.address === 0x13);

    console.log(`===DONE: ${passed} passed, ${failed} failed===`);
    process.exit(failed === 0 ? 0 : 1);
}

main().catch((e) => { console.error(e); process.exit(1); });
