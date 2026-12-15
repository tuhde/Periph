'use strict';
// Unit test for the ST7032 driver — mocked character LCD connection, no hardware.
const { CharLcdConnectionMock } = require('../../packages/periph/src/connection/charlcd_mock');
const S = require('../../packages/periph/src/chips/display/st7032');

let passed = 0;
let failed = 0;
function checkTrue(label, condition) {
    if (condition) { console.log('PASS', label); passed++; }
    else { console.log('FAIL', label); failed++; }
}

const hex2 = (n) => n.toString(16).toUpperCase().padStart(2, '0');
// R reset, I<hh> instruction, D<hh> data byte, d<ms> delay, u<us> microsecond delay.
function trace(conn, start = 0) {
    return conn.events.slice(start).map((e) => {
        if (e[0] === 'reset') return 'R';
        if (e[0] === 'write') return (e[1] ? 'D' : 'I') + hex2(e[2]);
        if (e[0] === 'delayMs') return `d${e[1]}`;
        if (e[0] === 'delayUs') return `u${e[1]}`;
        return '?';
    }).join(' ');
}
const mark = (conn) => conn.events.length;

async function make(Cls, ...args) {
    const conn = new CharLcdConnectionMock(8, false);
    const lcd = new Cls(conn, ...args);
    await lcd.ready();
    return [conn, lcd];
}
async function rejects(fn) {
    try { fn(); } catch (e) { return e instanceof RangeError; }
    return false;
}

const TAIL = ' d200 I38 u30 I0C u30 I01 d2 I06 u30';

async function main() {
    // ---- Minimal: 2 x 16, 3.3 V ----
    let [conn, lcd] = await make(S.ST7032Minimal);
    checkTrue('init_sequence_3v3', trace(conn) === 'R I39 u30 I14 u30 I78 u30 I56 u30 I6C u30' + TAIL);
    checkTrue('geometry_16x2', lcd.columns === 16 && lcd.rows === 2 && S.COLUMNS === 16 && S.ROWS === 2);
    let n;
    n = mark(conn); await lcd.clear();
    checkTrue('clear_waits_2ms', trace(conn, n) === 'I01 d2');
    n = mark(conn); await lcd.home();
    checkTrue('home_waits_2ms', trace(conn, n) === 'I02 d2');
    n = mark(conn); await lcd.setCursor(3, 1);
    checkTrue('set_cursor_row1_col3', trace(conn, n) === 'IC3 u30');
    n = mark(conn); await lcd.setCursor(0, 0);
    checkTrue('set_cursor_origin', trace(conn, n) === 'I80 u30');
    n = mark(conn); await lcd.setCursor(16, 0); await lcd.setCursor(0, 2); await lcd.setCursor(-1, 0);
    checkTrue('set_cursor_out_of_range_ignored', mark(conn) === n);
    n = mark(conn); await lcd.write('Hi');
    checkTrue('write_one_byte_per_character', trace(conn, n) === 'D48 u30 D69 u30');
    n = mark(conn); await lcd.write('aäz~');
    checkTrue('write_non_ascii_becomes_question_mark', trace(conn, n) === 'D61 u30 D3F u30 D7A u30 D3F u30');
    n = mark(conn); await lcd.writeChar(0x05);
    checkTrue('write_char_raw', trace(conn, n) === 'D05 u30');
    n = mark(conn); await lcd.printAt(2, 1, 'x');
    checkTrue('print_at', trace(conn, n) === 'IC2 u30 D78 u30');

    // ---- Full: presets ----
    const cases = [
        [[2, 16, S.SUPPLY_3V3], 'R I39 u30 I14 u30 I78 u30 I56 u30 I6C u30' + TAIL, 'preset_2_lines_3v3'],
        [[2, 16, S.SUPPLY_5V], 'R I39 u30 I14 u30 I79 u30 I50 u30 I6C u30' + TAIL, 'preset_2_lines_5v'],
        [[1, 16, S.SUPPLY_3V3], 'R I31 u30 I14 u30 I78 u30 I56 u30 I6C u30 d200 I30 u30 I0C u30 I01 d2 I06 u30', 'preset_1_line_3v3'],
        [[1, 16, S.SUPPLY_5V], 'R I31 u30 I14 u30 I79 u30 I50 u30 I6C u30 d200 I30 u30 I0C u30 I01 d2 I06 u30', 'preset_1_line_5v'],
        [[2, 16, S.SUPPLY_3V3, 0x2A], 'R I39 u30 I14 u30 I7A u30 I56 u30 I6C u30' + TAIL, 'contrast_override_0x2a'],
    ];
    for (const [args, want, label] of cases) {
        [conn] = await make(S.ST7032Full, ...args);
        checkTrue(label, trace(conn) === want);
    }
    let one;
    [conn, one] = await make(S.ST7032Full, 1, 8);
    checkTrue('geometry_1x8', one.columns === 8 && one.rows === 1);
    [conn, lcd] = await make(S.ST7032Full, 2, 8);
    checkTrue('geometry_2x8', lcd.columns === 8 && lcd.rows === 2);
    for (const args of [[3], [2, 20], [2, 16, 7]]) {
        checkTrue(`invalid_args_throw_${args.join('_')}`,
            await rejects(() => new S.ST7032Full(new CharLcdConnectionMock(8, false), ...args)));
    }

    // ---- Full: control instructions ----
    [conn, lcd] = await make(S.ST7032Full);
    n = mark(conn); await lcd.display(false);
    checkTrue('display_off', trace(conn, n) === 'I08 u30');
    n = mark(conn); await lcd.display(true);
    checkTrue('display_on', trace(conn, n) === 'I0C u30');
    n = mark(conn); await lcd.cursor(true, true);
    checkTrue('cursor_and_blink', trace(conn, n) === 'I0E u30 I0F u30');
    n = mark(conn); await lcd.cursor(false, false);
    checkTrue('cursor_off', trace(conn, n) === 'I0D u30 I0C u30');
    n = mark(conn); await lcd.setEntryMode(false, true);
    checkTrue('entry_mode_decrement_shift', trace(conn, n) === 'I05 u30');
    n = mark(conn); await lcd.setEntryMode(true, false);
    checkTrue('entry_mode_increment', trace(conn, n) === 'I06 u30');
    n = mark(conn); await lcd.shiftCursor(true); await lcd.shiftCursor(false);
    checkTrue('shift_cursor', trace(conn, n) === 'I14 u30 I10 u30');
    n = mark(conn); await lcd.shiftDisplay(true); await lcd.shiftDisplay(false);
    checkTrue('shift_display', trace(conn, n) === 'I1C u30 I18 u30');
    n = mark(conn); await lcd.returnHome();
    checkTrue('return_home', trace(conn, n) === 'I02 d2');
    n = mark(conn); await lcd.setDdramAddress(0x45);
    checkTrue('set_ddram_address', trace(conn, n) === 'IC5 u30');
    n = mark(conn); await lcd.sendCommand(0x1F); await lcd.sendCommand(0x02); await lcd.sendData(0x41);
    checkTrue('raw_command_and_data', trace(conn, n) === 'I1F u30 I02 d2 D41 u30');

    // ---- Full: extension table ----
    [conn, lcd] = await make(S.ST7032Full);
    n = mark(conn); await lcd.setContrast(0x2D);
    checkTrue('set_contrast_0x2d', trace(conn, n) === 'I39 u30 I56 u30 I7D u30 I38 u30');
    n = mark(conn); await lcd.setBooster(false);
    checkTrue('booster_off_keeps_contrast_high_bits', trace(conn, n) === 'I39 u30 I52 u30 I38 u30');
    n = mark(conn); await lcd.setBooster(true);
    checkTrue('booster_on', trace(conn, n) === 'I39 u30 I56 u30 I38 u30');
    n = mark(conn); await lcd.setFollower(true, 3);
    checkTrue('follower_on_ratio_3', trace(conn, n) === 'I39 u30 I6B u30 I38 u30');
    n = mark(conn); await lcd.setFollower(false, 7);
    checkTrue('follower_off_ratio_7', trace(conn, n) === 'I39 u30 I67 u30 I38 u30');
    n = mark(conn); await lcd.setBias(true);
    checkTrue('bias_quarter_keeps_f', trace(conn, n) === 'I39 u30 I1C u30 I38 u30');
    n = mark(conn); await lcd.setOscFrequency(7);
    checkTrue('osc_frequency_keeps_bs', trace(conn, n) === 'I39 u30 I1F u30 I38 u30');
    n = mark(conn); await lcd.setBias(false);
    checkTrue('bias_fifth_keeps_f', trace(conn, n) === 'I39 u30 I17 u30 I38 u30');
    n = mark(conn); await lcd.icon(true);
    checkTrue('icon_on', trace(conn, n) === 'I39 u30 I5E u30 I38 u30');
    n = mark(conn); await lcd.writeIcon(3, 0x15);
    checkTrue('write_icon_restores_ddram', trace(conn, n) === 'I39 u30 I43 u30 D15 u30 I38 u30 I80 u30');

    // ---- Full: custom characters and double height ----
    [conn, lcd] = await make(S.ST7032Full);
    await lcd.setCursor(5, 1);
    n = mark(conn);
    const glyph = [0x1F, 0x00, 0xFF, 0x01, 0x02, 0x04, 0x08, 0x10];
    await lcd.createChar(2, glyph);
    checkTrue('create_char_masks_rows_and_restores_address', trace(conn, n) ===
        'I50 u30 D1F u30 D00 u30 D1F u30 D01 u30 D02 u30 D04 u30 D08 u30 D10 u30 IC5 u30');
    n = mark(conn); await lcd.createChar(9, glyph);
    checkTrue('create_char_index_masked_to_0_7', trace(conn, n).startsWith('I48 u30'));
    n = mark(conn); await lcd.setDoubleHeight(true);
    checkTrue('double_height_on_uses_one_line_mode', trace(conn, n) === 'I34 u30 I80 u30');
    n = mark(conn); await lcd.setCursor(0, 1);
    checkTrue('double_height_row1_not_addressable', mark(conn) === n);
    n = mark(conn); await lcd.setContrast(0x28);
    checkTrue('double_height_kept_in_table_switch', trace(conn, n).startsWith('I35 u30'));
    n = mark(conn); await lcd.setDoubleHeight(false);
    checkTrue('double_height_off_restores_two_lines', trace(conn, n) === 'I38 u30 I80 u30');
    let c1;
    [c1, one] = await make(S.ST7032Full, 1);
    n = mark(c1); await one.setDoubleHeight(true);
    checkTrue('double_height_1_line', trace(c1, n) === 'I34 u30 I80 u30');
    n = mark(c1); await one.setDoubleHeight(false);
    checkTrue('double_height_off_1_line', trace(c1, n) === 'I30 u30 I80 u30');

    console.log(`${passed} passed, ${failed} failed`);
    process.exit(failed ? 1 : 0);
}
main().catch((e) => { console.error(e); process.exit(1); });
