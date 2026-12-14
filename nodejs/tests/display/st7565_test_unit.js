'use strict';
// Unit test of the ST7565 / ST7567 driver — mocked display and I2C connections, no hardware.
const { ST7565Full, ST7565Minimal, ST7567Full, ST7567Minimal, ST7567SpiFull, ST7567SpiMinimal } =
    require('../../packages/periph/src/chips/display/st7565');
const { DisplayConnectionMock } = require('../../packages/periph/src/connection/display_mock');
const { I2CConnectionMock } = require('../../packages/periph/src/connection/i2c_mock');

let passed = 0;
let failed = 0;
function check(label, ok) {
    if (ok) { console.log('PASS', label); passed++; }
    else { console.log('FAIL', label); failed++; }
}
const cmds = (c, from = 0) => Buffer.from(c.events.slice(from).filter((e) => e.type === 'command').map((e) => e.cmd));
const datas = (c, from = 0) => c.events.slice(from).filter((e) => e.type === 'data').map((e) => e.data);
const same = (a, b) => Buffer.from(a).equals(Buffer.from(b));
async function rejects(label, fn) {
    try { await fn(); check(label, false); } catch (e) { check(label, e instanceof RangeError); }
}

(async () => {
    const c = new DisplayConnectionMock();
    const lcd = new ST7565Minimal(c);
    await lcd.ready();
    const SETUP = [0xAE, 0xA2, 0xA0, 0xC8, 0x40, 0xA6, 0xA4, 0xF8, 0x00, 0x27, 0x81, 22];
    check('geometry_128x64', lcd.width === 128 && lcd.height === 64);
    check('init_reset_first', c.events[0].type === 'reset');
    check('init_setup_stream', same(cmds(c).subarray(0, 12), SETUP));
    check('init_power_sequence', same(cmds(c).subarray(12, 15), [0x2C, 0x2E, 0x2F]));
    check('init_clears_pages_0_to_8', cmds(c)[15] === 0xB0 && cmds(c)[39] === 0xB8);
    check('init_clear_data', datas(c).length === 9 && datas(c).every((d) => d.length === 132 && d.every((v) => v === 0)));
    check('init_display_on_last', cmds(c).at(-1) === 0xAF);

    let n0 = c.events.length;
    lcd.setPixel(3, 10);
    lcd.setPixel(127, 63);
    lcd.setPixel(128, 0);
    check('set_pixel_framebuffer_only', c.events.length === n0);
    await lcd.show();
    check('show_page0_column_offset_4', same(cmds(c, n0).subarray(0, 3), [0xB0, 0x10, 0x04]));
    check('show_8_pages', datas(c, n0).length === 8 && datas(c, n0)[0].length === 128);
    check('show_pixels', datas(c, n0)[1][3] === 0x04 && datas(c, n0)[7][127] === 0x80);

    const o = new DisplayConnectionMock();
    const lcd2 = new ST7565Minimal(o, 128, 64, 4, 7, 3.0, 0, 6, true, false);
    await lcd2.ready();
    check('options_setup_stream', same(cmds(o).subarray(0, 12), [0xAE, 0xA3, 0xA1, 0xC0, 0x40, 0xA6, 0xA4, 0xF8, 0x03, 0x20, 0x81, 0x00]));
    n0 = o.events.length;
    await lcd2.show();
    check('seg_reverse_column', same(cmds(o, n0).subarray(0, 3), [0xB0, 0x10, 0x00]));
    const bad = new DisplayConnectionMock();
    for (const [label, args] of [['invalid_width', [133]], ['invalid_height', [128, 60]], ['invalid_offset', [128, 64, 5]],
        ['invalid_bias', [128, 64, 4, 8]], ['invalid_ratio_step', [128, 64, 4, 9, 4.2]],
        ['invalid_contrast', [128, 64, 4, 9, 6.5, 64]], ['invalid_booster', [128, 64, 4, 9, 6.5, 22, 3]]]) {
        await rejects(label, () => new ST7565Minimal(bad, ...args));
    }
    await rejects('st7567_booster_6_invalid', () => new ST7567SpiMinimal(bad, 128, 64, 0, 9, 5.0, 32, 6));
    check('invalid_arguments_send_nothing', bad.events.length === 0);

    const ic = new I2CConnectionMock();
    const g = new ST7567Minimal(ic);
    await g.ready();
    check('i2c_software_reset_first', same(ic.writes[0], [0x00, 0xE2]));
    check('i2c_setup_stream', same(ic.writes[1], [0x00, 0xAE, 0xA2, 0xA0, 0xC8, 0x40, 0xA6, 0xA4, 0xF8, 0x00, 0x24, 0x81, 32]));
    check('i2c_power_sequence', same(ic.writes[2], [0x00, 0x2C, 0x2E, 0x2F]));
    check('i2c_clear_page0_address', same(ic.writes[3], [0x00, 0xB0, 0x10, 0x00]));
    check('i2c_init_length', ic.writes.length === 3 + 9 * 6 + 1 && same(ic.writes.at(-1), [0x00, 0xAF]));
    n0 = ic.writes.length;
    await g.show();
    check('i2c_show_column_offset_0', same(ic.writes[n0], [0x00, 0xB0, 0x10, 0x00]));
    check('i2c_writes_at_most_32_bytes', ic.writes.every((w) => w.length <= 32));

    const fc = new DisplayConnectionMock();
    const full = new ST7565Full(fc);
    await full.ready();
    const sent = async (action) => { const start = fc.events.length; await action(); return cmds(fc, start); };
    check('set_contrast', same(await sent(() => full.setContrast(63)), [0x81, 63]));
    await rejects('set_contrast_range', () => full.setContrast(64));
    check('set_regulation_ratio', same(await sent(() => full.setRegulationRatio(5.5)), [0x25]));
    await rejects('set_regulation_ratio_step', () => full.setRegulationRatio(5.25));
    check('set_bias_7', same(await sent(() => full.setBias(7)), [0xA3]));
    check('set_bias_9', same(await sent(() => full.setBias(9)), [0xA2]));
    check('set_booster_6', same(await sent(() => full.setBooster(6)), [0xF8, 0x03]));
    await rejects('set_booster_invalid', () => full.setBooster(7));
    check('set_power', same(await sent(() => full.setPower(true, false, true)), [0x2D]));
    await full.setPower(true, true, true);
    check('display_off', same(await sent(() => full.setDisplay(false)), [0xAE]));
    check('display_on', same(await sent(() => full.setDisplay(true)), [0xAF]));
    check('sleep', same(await sent(() => full.sleep()), [0xAE, 0xA5]));
    check('wake', same(await sent(() => full.wake()), [0xA4, 0xAF]));
    await full.setAllOn(true);
    await full.sleep();
    check('wake_keeps_all_on', same(await sent(() => full.wake()), [0xA5, 0xAF]));
    check('all_on_off', same(await sent(() => full.setAllOn(false)), [0xA4]));
    check('invert_on', same(await sent(() => full.setInvert(true)), [0xA7]));
    check('invert_off', same(await sent(() => full.setInvert(false)), [0xA6]));
    check('start_line', same(await sent(() => full.setStartLine(40)), [0x68]));
    await full.setStartLine(0);
    check('flip_both', same((await sent(() => full.setFlip(true, true))).subarray(0, 5), [0xA1, 0xC0, 0xB0, 0x10, 0x00]));
    check('flip_none', same((await sent(() => full.setFlip(false, false))).subarray(0, 5), [0xA0, 0xC8, 0xB0, 0x10, 0x04]));
    check('send_command_raw', same(await sent(() => full.sendCommand(0xE3, 0xE3)), [0xE3, 0xE3]));
    check('show_page_2', same(await sent(() => full.showPage(2)), [0xB2, 0x10, 0x04]));
    check('show_page_out_of_range_ignored', (await sent(() => full.showPage(8))).length === 0);
    n0 = fc.events.length;
    await full.writeIcons(Array.from({ length: 128 }, (_, i) => (i % 2 ? 0x02 : 0xFF)));
    check('write_icons', same(cmds(fc, n0), [0xB8, 0x10, 0x04]) && datas(fc, n0)[0][0] === 1 && datas(fc, n0)[0][1] === 0);
    await rejects('write_icons_length', () => full.writeIcons(Buffer.alloc(10)));

    await full.setContrast(10);
    await full.setInvert(true);
    await full.setStartLine(3);
    await full.setDisplay(false);
    let stream = await sent(() => full.refresh());
    check('refresh_resends_settings', same(stream.subarray(0, 13), [0xE2, 0xA2, 0xA0, 0xC8, 0x43, 0xA7, 0xA4, 0xF8, 0x03, 0x25, 0x81, 10, 0x2F]));
    check('refresh_restores_display_off', stream.at(-1) === 0xAE);
    await full.sleep();
    stream = await sent(() => full.refresh());
    check('refresh_keeps_power_save', stream[6] === 0xA5 && stream.at(-1) === 0xAE);

    full.fill(true);
    check('fill_on', full.getPixel(0, 0) && full.getPixel(127, 63));
    full.fill(false);
    full.drawLine(0, 0, 9, 9);
    check('draw_line_diagonal', full.getPixel(5, 5) && !full.getPixel(5, 6));
    full.fill(false);
    full.drawRect(10, 20, 3, 3, true, true);
    check('draw_rect_filled', full.getPixel(12, 22) && !full.getPixel(13, 22));
    full.fill(false);
    full.blit(4, 8, [0xFF, 0x01]);
    check('blit', full.getPixel(4, 15) && full.getPixel(5, 8) && !full.getPixel(5, 9));

    const gc = new I2CConnectionMock();
    const gf = new ST7567Full(gc);
    await gf.setNLine(13);
    check('n_line_on', same(gc.writes.at(-1), [0x00, 0x85, 12]));
    await gf.setHighPower(true);
    check('high_power_on', same(gc.writes.at(-1), [0x00, 0xFF, 0x6B, 0xFE]));
    n0 = gc.writes.length;
    await gf.refresh();
    const again = gc.writes.slice(n0);
    check('refresh_resends_st7567a_settings', again.some((w) => same(w, [0x00, 0x85, 12])) && again.some((w) => same(w, [0x00, 0xFF, 0x6B, 0xFE])));
    await gf.setHighPower(false);
    check('high_power_off', same(gc.writes.at(-1), [0x00, 0xFF, 0x64, 0xFE]));
    await gf.setNLine(0);
    check('n_line_off', same(gc.writes.at(-1), [0x00, 0x84]));
    await rejects('n_line_range', () => gf.setNLine(33));
    await rejects('i2c_booster_6_invalid', () => gf.setBooster(6));

    const sc = new DisplayConnectionMock();
    const sf = new ST7567SpiFull(sc);
    await sf.ready();
    check('spi_st7567_reset_and_setup', sc.events[0].type === 'reset'
        && same(cmds(sc).subarray(0, 12), [0xAE, 0xA2, 0xA0, 0xC8, 0x40, 0xA6, 0xA4, 0xF8, 0x00, 0x24, 0x81, 32]));
    await sf.setNLine(1);
    check('spi_st7567_n_line', same(cmds(sc).subarray(-2), [0x85, 0x00]));

    console.log(`===DONE: ${passed} passed, ${failed} failed===`);
    process.exit(failed ? 1 : 0);
})();
