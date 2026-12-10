'use strict';
// Unit test for the SH1107 driver — mocked I²C and display connections, no hardware.
const { I2CConnectionMock } = require('../../packages/periph/src/connection/i2c_mock');
const S = require('../../packages/periph/src/chips/display/sh1107');
const { DisplayConnectionMock } = require('../../packages/periph/src/connection/display_mock');

let passed = 0;
let failed = 0;
function checkTrue(label, condition) {
    if (condition) { console.log('PASS', label); passed++; }
    else { console.log('FAIL', label); failed++; }
}

const eq = (buf, arr) => Buffer.compare(Buffer.from(buf), Buffer.from(arr)) === 0;
const last = (conn) => conn.writes[conn.writes.length - 1];
async function build(Cls, ...args) {
    const c = new I2CConnectionMock();
    const chip = new Cls(c, ...args);
    await chip.ready();
    return [c, chip];
}
async function rejects(fn) {
    try { await fn(); return false; } catch (e) { return true; }
}
const SETUP = [0x00, 0xAE, 0xD5, 0x50, 0xA8, 0x7F, 0xD3, 0x00, 0xDC, 0x00, 0xA0, 0xC0, 0x81, 0x80,
    0xD9, 0x22, 0xDB, 0x35, 0x20, 0xA4, 0xA6];

async function main() {
    // ---- Minimal: initialization ----
    let [c, lcd] = await build(S.SH1107Minimal);
    checkTrue('geometry_128x128', lcd.width === 128 && lcd.height === 128);
    checkTrue('init_setup_stream', eq(c.writes[0], SETUP));
    checkTrue('init_dcdc_on', eq(c.writes[1], [0x00, 0xAD, 0x81]));
    checkTrue('init_clear_page0_address', eq(c.writes[2], [0x00, 0xB0, 0x00, 0x10]));
    checkTrue('init_clear_chunk_sizes_31x4_4', JSON.stringify(c.writes.slice(3, 8).map((w) => w.length - 1)) === '[31,31,31,31,4]'
        && c.writes.slice(3, 8).every((w) => w[0] === 0x40 && w.subarray(1).every((b) => b === 0)));
    checkTrue('init_clears_16_pages', c.writes.length === 2 + 16 * 6 + 1);
    checkTrue('init_page15_address', eq(c.writes[2 + 15 * 6], [0x00, 0xBF, 0x00, 0x10]));
    checkTrue('init_display_on_last', eq(last(c), [0x00, 0xAF]));

    // ---- Minimal: pixels and show ----
    let n0 = c.writes.length;
    lcd.setPixel(3, 10);
    lcd.setPixel(127, 127);
    lcd.setPixel(128, 0);
    lcd.setPixel(-1, 5);
    checkTrue('set_pixel_framebuffer_only', c.writes.length === n0);
    await lcd.show();
    checkTrue('show_16_pages_6_writes', c.writes.length - n0 === 96);
    checkTrue('show_page1_address', eq(c.writes[n0 + 6], [0x00, 0xB1, 0x00, 0x10]));
    checkTrue('show_pixel_page1_col3_bit2', c.writes[n0 + 7][1 + 3] === 0x04);
    checkTrue('show_pixel_page15_col127_bit7', c.writes[n0 + 95][c.writes[n0 + 95].length - 1] === 0x80);
    lcd.clear();
    n0 = c.writes.length;
    await lcd.show();
    checkTrue('clear_zeroes_framebuffer', c.writes.slice(n0).filter((w) => w[0] === 0x40).every((w) => w.subarray(1).every((b) => b === 0)));

    // ---- options and validation ----
    let [o] = await build(S.SH1107Minimal, 128, 64, false);
    checkTrue('external_dcdc_stream', eq(o.writes[1], [0x00, 0xAD, 0x80]));
    checkTrue('custom_height_multiplex', o.writes[0][4] === 0xA8 && o.writes[0][5] === 0x3F);
    for (const [label, args] of [['invalid_width', [129, 128]], ['invalid_height_multiple', [128, 60]],
        ['invalid_height_max', [128, 136]]]) {
        checkTrue(label, await rejects(async () => new S.SH1107Minimal(new I2CConnectionMock(), ...args)));
    }

    // ---- Full ----
    let [fc, full] = await build(S.SH1107Full);
    const cases = [
        ['set_contrast', () => full.setContrast(0x55), [0x00, 0x81, 0x55]],
        ['display_off', () => full.setDisplay(false), [0x00, 0xAE]],
        ['display_on', () => full.setDisplay(true), [0x00, 0xAF]],
        ['sleep', () => full.sleep(), [0x00, 0xAE]],
        ['wake', () => full.wake(), [0x00, 0xAF]],
        ['invert_on', () => full.setInvert(true), [0x00, 0xA7]],
        ['invert_off', () => full.setInvert(false), [0x00, 0xA6]],
        ['all_on', () => full.setAllOn(true), [0x00, 0xA5]],
        ['all_on_off', () => full.setAllOn(false), [0x00, 0xA4]],
        ['flip_both', () => full.setFlip(true, true), [0x00, 0xA1, 0xC8]],
        ['flip_vertical_only', () => full.setFlip(false, true), [0x00, 0xA0, 0xC8]],
        ['flip_none', () => full.setFlip(false, false), [0x00, 0xA0, 0xC0]],
        ['start_line_100', () => full.setStartLine(100), [0x00, 0xDC, 100]],
        ['display_offset', () => full.setDisplayOffset(90), [0x00, 0xD3, 90]],
        ['multiplex_128', () => full.setMultiplex(128), [0x00, 0xA8, 127]],
        ['clock', () => full.setClock(3, 8), [0x00, 0xD5, 0x82]],
        ['precharge', () => full.setPrecharge(2, 5), [0x00, 0xD9, 0x52]],
        ['vcom', () => full.setVcomDeselect(0x40), [0x00, 0xDB, 0x40]],
        ['dcdc_off', () => full.setDcdc(false), [0x00, 0xAD, 0x80]],
        ['dcdc_on', () => full.setDcdc(true), [0x00, 0xAD, 0x81]],
        ['dcdc_on_freq_5', () => full.setDcdc(true, 5), [0x00, 0xAD, 0x8B]],
        ['addressing_vertical', () => full.setAddressingMode('vertical'), [0x00, 0x21]],
        ['send_command_raw', () => full.sendCommand(0xE3, 0xE3), [0x00, 0xE3, 0xE3]],
    ];
    for (const [label, fn, expected] of cases) {
        await fn();
        checkTrue(label, eq(last(fc), expected));
    }
    checkTrue('dcdc_freq_range', await rejects(() => full.setDcdc(true, 8)));
    n0 = fc.writes.length;
    full.setPixel(2, 9);
    await full.show();
    checkTrue('show_vertical_per_column_2_writes_128', fc.writes.length - n0 === 128 * 2);
    checkTrue('show_vertical_column2_address', eq(fc.writes[n0 + 4], [0x00, 0xB0, 0x02, 0x10]));
    checkTrue('show_vertical_column2_page1_bit1', fc.writes[n0 + 5][1 + 1] === 0x02 && fc.writes[n0 + 5].length === 17);
    await full.setAddressingMode('page');
    checkTrue('addressing_page', eq(last(fc), [0x00, 0x20]));
    checkTrue('addressing_invalid', await rejects(() => full.setAddressingMode('x')));
    full.clear();
    n0 = fc.writes.length;
    await full.showPage(2);
    checkTrue('show_page_2', eq(fc.writes[n0], [0x00, 0xB2, 0x00, 0x10]) && fc.writes.length - n0 === 6);
    await full.showPage(16);
    checkTrue('show_page_out_of_range_ignored', fc.writes.length - n0 === 6);

    // ---- framebuffer drawing ----
    full.fill(true);
    checkTrue('fill_on', full.getPixel(0, 0) && full.getPixel(127, 127));
    full.fill(false);
    checkTrue('fill_off', !full.getPixel(0, 0) && !full.getPixel(127, 127));
    checkTrue('get_pixel_out_of_range_false', !full.getPixel(-1, 0) && !full.getPixel(0, 128));
    full.drawLine(0, 0, 9, 9);
    checkTrue('draw_line_diagonal', full.getPixel(0, 0) && full.getPixel(5, 5) && full.getPixel(9, 9) && !full.getPixel(5, 6));
    full.fill(false);
    full.drawRect(10, 20, 5, 4);
    checkTrue('draw_rect_outline', full.getPixel(10, 20) && full.getPixel(14, 23) && full.getPixel(12, 20) && !full.getPixel(12, 21));
    full.fill(false);
    full.drawRect(10, 20, 3, 3, true, true);
    checkTrue('draw_rect_filled', full.getPixel(11, 21) && full.getPixel(12, 22) && !full.getPixel(13, 22));
    full.fill(false);
    full.blit(4, 8, [0xFF, 0x0F, 0x01, 0x80], 2);
    checkTrue('blit_two_page_rows', full.getPixel(4, 8) && full.getPixel(4, 15) && full.getPixel(5, 8) && !full.getPixel(5, 12)
        && full.getPixel(5, 11) && full.getPixel(4, 16) && full.getPixel(5, 23) && !full.getPixel(4, 17));
    let threw = false;
    try { full.blit(4, 3, [1, 2]); } catch (e) { threw = true; }
    checkTrue('blit_unaligned_y_raises', threw);

    // ---- reads (I²C) ----
    let [rc, chip] = await build(S.SH1107Full);
    rc.queueRead([0x47]);
    checkTrue('read_status_value', (await chip.readStatus()) === 0x47);
    checkTrue('read_status_writes_command_control_byte', eq(last(rc), [0x00]));
    rc.queueRead([0xEE, 0x11, 0x22, 0x33]);
    const k = rc.writes.length;
    checkTrue('read_page_discards_dummy', eq(await chip.readPage(2, 5, 3), [0x11, 0x22, 0x33]));
    checkTrue('read_page_sets_address', eq(rc.writes[k], [0x00, 0xB2, 0x05, 0x10]));
    checkTrue('read_page_data_control_byte', eq(rc.writes[k + 1], [0x40]));

    // ---- SPI ----
    const dc = new DisplayConnectionMock();
    const spi = new S.SH1107SpiMinimal(dc);
    await spi.ready();
    const cmds = dc.events.filter((e) => e.type === 'command').map((e) => e.cmd);
    const datas = dc.events.filter((e) => e.type === 'data');
    checkTrue('spi_reset_first', dc.events[0].type === 'reset');
    checkTrue('spi_setup_stream_bytes', JSON.stringify(cmds.slice(0, 20)) === JSON.stringify(SETUP.slice(1)));
    checkTrue('spi_dcdc_on', cmds[20] === 0xAD && cmds[21] === 0x81);
    checkTrue('spi_display_on_last_command', cmds[cmds.length - 1] === 0xAF);
    checkTrue('spi_init_clear_16_pages_128_bytes', datas.length === 16 && datas.every((e) => e.data.length === 128));
    const n = dc.events.length;
    spi.setPixel(5, 0);
    await spi.show();
    const shown = dc.events.slice(n);
    checkTrue('spi_show_page0_address', JSON.stringify(shown.slice(0, 3).map((e) => e.cmd)) === '[176,0,16]');
    checkTrue('spi_show_page_data_128_bytes', shown[3].type === 'data' && shown[3].data.length === 128 && shown[3].data[5] === 1);
    const dc2 = new DisplayConnectionMock();
    const sf = new S.SH1107SpiFull(dc2);
    await sf.ready();
    checkTrue('spi_read_status_rejects', await rejects(() => sf.readStatus()));
    checkTrue('spi_read_page_rejects', await rejects(() => sf.readPage(0, 0, 1)));
    const m = dc2.events.length;
    await sf.setContrast(0x20);
    checkTrue('spi_full_contrast', JSON.stringify(dc2.events.slice(m).map((e) => e.cmd)) === '[129,32]');

    console.log(`===DONE: ${passed} passed, ${failed} failed===`);
    process.exit(failed === 0 ? 0 : 1);
}

main().catch((e) => { console.error(e); process.exit(1); });
