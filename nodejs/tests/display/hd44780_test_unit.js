'use strict';
const P = '../../packages/periph/src';
const { I2CConnectionMock } = require(P + '/connection/i2c_mock');
const { CharLcdConnectionMock } = require(P + '/connection/charlcd_mock');
const { PCF8574CharLcdConnection } = require(P + '/connection/charlcd_pcf8574');
const { ParallelCharLcdConnection } = require(P + '/connection/charlcd_parallel');
const { I2CCharLcdConnection } = require(P + '/connection/charlcd_i2c');
const { HD44780Minimal, HD44780Full } = require(P + '/chips/display/hd44780');

let passed = 0, failed = 0;

function check(label, condition) {
    if (condition) { console.log('PASS ' + label); passed++; }
    else { console.log('FAIL ' + label); failed++; }
}

const eq = (a, b) => JSON.stringify(a) === JSON.stringify(b);
const cmds = (...v) => v.map((x) => [false, x]);
const dats = (...v) => v.map((x) => [true, x]);

function throwsRange(fn) {
    try { fn(); } catch (e) { return e instanceof RangeError; }
    return false;
}

const rejects = (p) => p.then(() => false, (e) => e instanceof RangeError);

async function make(Cls, mock, ...args) {
    const lcd = new Cls(mock, ...args);
    await lcd.ready();
    return lcd;
}

async function main() {
    // --- initialisation -------------------------------------------------------------------
    let c = new CharLcdConnectionMock();
    await make(HD44780Minimal, c);
    check('init_writes', eq(c.writes, cmds(0x28, 0x08, 0x01, 0x06, 0x0C)));
    check('init_order_and_waits', eq(c.events, [
        ['reset'], ['backlight', true],
        ['write', false, 0x28], ['delayUs', 100], ['write', false, 0x08], ['delayUs', 100],
        ['write', false, 0x01], ['delayMs', 10], ['write', false, 0x06], ['delayUs', 100],
        ['write', false, 0x0C], ['delayUs', 100]]));
    c = new CharLcdConnectionMock(8);
    await make(HD44780Minimal, c);
    check('init_8bit_function_set', eq(c.writes[0], [false, 0x38]));
    c = new CharLcdConnectionMock();
    await make(HD44780Minimal, c, 8, 1);
    check('init_one_line', eq(c.writes[0], [false, 0x20]));
    c = new CharLcdConnectionMock();
    await make(HD44780Full, c, 16, 1, 'A00', true);
    check('init_tall_font', eq(c.writes[0], [false, 0x24]));
    c = new CharLcdConnectionMock();
    await make(HD44780Full, c, 16, 2, 'A00', true);
    check('tall_font_ignored_with_2_rows', eq(c.writes[0], [false, 0x28]));
    check('bad_rows', throwsRange(() => new HD44780Minimal(new CharLcdConnectionMock(), 16, 3)));
    check('bad_size', throwsRange(() => new HD44780Minimal(new CharLcdConnectionMock(), 40, 4)));
    check('bad_rom', throwsRange(() => new HD44780Minimal(new CharLcdConnectionMock(), 16, 2, 'A01')));

    // --- cursor and text ------------------------------------------------------------------
    c = new CharLcdConnectionMock();
    let lcd = await make(HD44780Full, c, 20, 4);
    const starts = [0x00, 0x40, 0x14, 0x54];
    let ok = true;
    for (let row = 0; row < 4; row++) {
        await lcd.setCursor(2, row);
        ok = ok && eq(c.writes[c.writes.length - 1], [false, 0x80 | (starts[row] + 2)]);
    }
    check('set_cursor_rows', ok);
    c.clearLog();
    await lcd.setCursor(20, 0);
    await lcd.setCursor(0, 4);
    await lcd.setCursor(-1, 0);
    check('set_cursor_out_of_range', c.events.length === 0);
    await lcd.clear();
    check('clear', eq(c.events, [['write', false, 0x01], ['delayMs', 5]]));
    c.clearLog();
    await lcd.home();
    check('home', eq(c.events, [['write', false, 0x02], ['delayMs', 5]]));
    c.clearLog();
    await lcd.write('Hi');
    check('write', eq(c.events, [['write', true, 0x48], ['delayUs', 100], ['write', true, 0x69], ['delayUs', 100]]));
    c.clearLog();
    await lcd.printAt(1, 1, 'X');
    check('print_at', eq(c.writes, [...cmds(0xC1), ...dats(0x58)]));
    c.clearLog();
    await lcd.writeChar(0x1F4);
    check('write_char', eq(c.writes, dats(0xF4)));

    // --- character sets -------------------------------------------------------------------
    c.clearLog();
    await lcd.write('\x00\x07\n\x10\\~}¥→←°αäβßεµμσρ√¢ñöθ∞ΩüΣπ÷█｡ﾟé');
    check('rom_a00', eq(c.writes.map((w) => w[1]), [
        0x00, 0x07, 0x0A, 0x3F, 0x3F, 0x3F, 0x7D, 0x5C, 0x7E, 0x7F, 0xDF, 0xE0, 0xE1, 0xE2, 0xE2, 0xE3, 0xE4, 0xE4,
        0xE5, 0xE6, 0xE8, 0xEC, 0xEE, 0xEF, 0xF2, 0xF3, 0xF4, 0xF5, 0xF6, 0xF7, 0xFD, 0xFF, 0xA1, 0xDF, 0x3F]));
    const c2 = new CharLcdConnectionMock();
    const a02 = await make(HD44780Minimal, c2, 16, 2, 'A02');
    c2.clearLog();
    await a02.write('\\~⌂↑↓→←≤≥απΣστΘΩδ∞♥εƒωμµé°¨ÿ€');
    check('rom_a02', eq(c2.writes.map((w) => w[1]), [
        0x5C, 0x7E, 0x7F, 0x18, 0x19, 0x1A, 0x1B, 0x1C, 0x1D, 0x90, 0x93, 0x94, 0x95, 0x97, 0x99, 0x9A, 0x9B, 0x9C,
        0x9D, 0x9E, 0xA8, 0xB8, 0xB5, 0xB5, 0xE9, 0xB0, 0x3F, 0xFF, 0x3F]));

    // --- display control ------------------------------------------------------------------
    c = new CharLcdConnectionMock();
    lcd = await make(HD44780Full, c);
    c.clearLog();
    await lcd.display(false);
    await lcd.cursor(true, true);
    await lcd.display(true);
    await lcd.cursor(true);
    await lcd.cursor(false, true);
    await lcd.cursor(false);
    check('display_cursor', eq(c.writes, cmds(0x08, 0x0B, 0x0F, 0x0E, 0x0D, 0x0C)));
    c.clearLog();
    await lcd.backlight(false);
    check('backlight', eq(c.events, [['backlight', false]]));
    c.clearLog();
    await lcd.setEntryMode(true, true);
    await lcd.setEntryMode(false, false);
    await lcd.shiftCursor(true);
    await lcd.shiftCursor(false);
    await lcd.shiftDisplay(true);
    await lcd.shiftDisplay(false);
    check('entry_and_shift', eq(c.writes, cmds(0x07, 0x04, 0x14, 0x10, 0x1C, 0x18)));
    c.clearLog();
    await lcd.sendCommand(0x02);
    await lcd.sendCommand(0x80);
    await lcd.sendData(0x41);
    check('raw_access', eq(c.events, [['write', false, 0x02], ['delayMs', 5], ['write', false, 0x80],
        ['delayUs', 100], ['write', true, 0x41], ['delayUs', 100]]));

    // --- custom characters and address tracking -------------------------------------------
    c = new CharLcdConnectionMock();
    lcd = await make(HD44780Full, c);
    await lcd.setCursor(3, 1);
    await lcd.write('ab');
    c.clearLog();
    await lcd.createChar(2, [0x00, 0x0A, 0x1F, 0x1F, 0x0E, 0x04, 0x00, 0xFF]);
    check('create_char', eq(c.writes,
        [...cmds(0x50), ...dats(0x00, 0x0A, 0x1F, 0x1F, 0x0E, 0x04, 0x00, 0x1F), ...cmds(0xC5)]));

    const restored = async () => {
        await lcd.createChar(0, Array(8).fill(0));
        return c.writes[c.writes.length - 1][1] & 0x7F;
    };
    await lcd.shiftCursor(false);
    check('track_shift_cursor', await restored() === 0x44);
    await lcd.clear();
    check('track_clear', await restored() === 0x00);
    await lcd.setDdramAddress(0x27);
    await lcd.writeChar(0x20);
    check('track_wrap_line0', await restored() === 0x40);
    await lcd.setDdramAddress(0x67);
    await lcd.writeChar(0x20);
    check('track_wrap_line1', await restored() === 0x00);
    await lcd.shiftCursor(false);
    check('track_wrap_backward', await restored() === 0x67);
    await lcd.home();
    check('track_home', await restored() === 0x00);

    const ramp = [1, 2, 3, 4, 5, 6, 7, 8];
    await lcd.setDdramAddress(0x05);
    await lcd.setEntryMode(false, false);
    await lcd.writeChar(0x20);
    c.clearLog();
    await lcd.createChar(1, ramp);
    check('create_char_decrement', eq(c.writes, [...cmds(0x4F), ...dats(8, 7, 6, 5, 4, 3, 2, 1), ...cmds(0x84)]));
    await lcd.clear();
    c.clearLog();
    await lcd.createChar(1, ramp);
    check('clear_restores_increment', eq(c.writes[0], [false, 0x48]));

    c = new CharLcdConnectionMock();
    const tall = await make(HD44780Full, c, 16, 1, 'A00', true);
    c.clearLog();
    await tall.createChar(3, [...ramp, 9, 10]);
    check('create_char_tall', eq(c.writes, [...cmds(0x70), ...dats(...ramp, 9, 10), ...cmds(0x80)]));
    check('create_char_tall_index', await rejects(tall.createChar(4, Array(10).fill(0))));
    check('create_char_tall_rows', await rejects(tall.createChar(0, ramp)));
    check('create_char_index', await rejects(lcd.createChar(8, ramp)));
    check('create_char_rows', await rejects(lcd.createChar(0, [0])));

    // --- PCF8574 link ---------------------------------------------------------------------
    let i2c = new I2CConnectionMock();
    const link = new PCF8574CharLcdConnection(i2c);
    const log = () => i2c.writes.map((b) => (Buffer.isBuffer(b) ? b.toString('hex') : b));
    link.delayUs = async (us) => { i2c.writes.push('us' + us); };
    link.delayMs = async (ms) => { i2c.writes.push('ms' + ms); };
    check('pcf_properties', link.interfaceBits === 4 && link.hasBacklight);
    await link.resetInterface();
    check('pcf_reset', eq(log(), ['08', 'ms50', '3c38', 'ms5', '3c38', 'us150', '3c38', 'us150', '2c28', 'us150']));
    i2c.writes.length = 0;
    await link.write(0x28, false);
    check('pcf_instruction', eq(log(), ['2c288c88']));
    i2c.writes.length = 0;
    await link.write(0x41, true);
    await link.write(0x42, true);
    check('pcf_data_rs_change', eq(log(), ['494d491d19', '4d492d29']));
    i2c.writes.length = 0;
    await link.setBacklight(false);
    await link.write(0x41, true);
    await link.write(0x01, false);
    check('pcf_backlight_kept', eq(log(), ['01', '45411511', '0004001410']));
    i2c = new I2CConnectionMock();
    const other = new PCF8574CharLcdConnection(i2c, { rs: 6, rw: 5, e: 4, backlight: 7, d4: 0, d5: 1, d6: 2, d7: 3 });
    await other.write(0xA5, true);
    check('pcf_custom_mapping', eq(log(), ['cadacad5c5']));

    // --- parallel link --------------------------------------------------------------------
    const pinLog = [];
    const pin = (name) => ({ level: false, async set(high) { this.level = high; pinLog.push([name, high ? 1 : 0]); } });
    const [rs, e, d4, d5, d6, d7, bl] = ['rs', 'e', 'd4', 'd5', 'd6', 'd7', 'bl'].map(pin);
    const par = new ParallelCharLcdConnection({ rs, e, d4, d5, d6, d7, backlight: bl });
    par.delayUs = async (us) => { pinLog.push(['us', us]); };
    par.delayMs = async (ms) => { pinLog.push(['ms', ms]); };

    /** [RS, nibble] on every falling edge of E. */
    const latched = () => {
        const levels = { e: 0, rs: 0, d4: 0, d5: 0, d6: 0, d7: 0 };
        const out = [];
        for (const [name, level] of pinLog) {
            if (name === 'e' && levels.e && !level) {
                out.push([levels.rs, levels.d4 | (levels.d5 << 1) | (levels.d6 << 2) | (levels.d7 << 3)]);
            }
            if (name in levels) levels[name] = level;
        }
        return out;
    };

    check('parallel_properties', par.interfaceBits === 4 && par.hasBacklight &&
        !new ParallelCharLcdConnection({ rs, e, d4, d5, d6, d7 }).hasBacklight);
    await par.resetInterface();
    check('parallel_reset_nibbles', eq(latched(), [[0, 3], [0, 3], [0, 3], [0, 2]]) && bl.level === true);
    check('parallel_reset_waits', eq(pinLog.filter(([n, v]) => n === 'ms' || (n === 'us' && v > 1)),
        [['ms', 50], ['ms', 5], ['us', 150], ['us', 150], ['us', 150]]));
    pinLog.length = 0;
    await par.write(0xA5, true);
    check('parallel_write', eq(latched(), [[1, 0xA], [1, 0x5]]));
    check('parallel_nibble_timing', eq(pinLog.slice(0, 9), [
        ['rs', 1], ['d4', 0], ['d5', 1], ['d6', 0], ['d7', 1], ['us', 1], ['e', 1], ['us', 1], ['e', 0]]));
    await par.setBacklight(false);
    check('parallel_backlight', bl.level === false);

    // --- native I2C link ------------------------------------------------------------------
    i2c = new I2CConnectionMock();
    const native = new I2CCharLcdConnection(i2c);
    await native.write(0x38, false);
    await native.write(0x41, true);
    await native.setBacklight(true);
    check('native_i2c', eq(i2c.writes.map((b) => b.toString('hex')), ['0038', '4041']));
    check('native_properties', native.interfaceBits === 8 && !native.hasBacklight);

    console.log(`===DONE: ${passed} passed, ${failed} failed===`);
    process.exit(failed === 0 ? 0 : 1);
}

main();
