'use strict';
// Unit test of the PCD8544 driver — mocked display connection, no hardware.
const { PCD8544Full, PCD8544Minimal } = require('../../packages/periph/src/chips/display/pcd8544');
const { DisplayConnectionMock } = require('../../packages/periph/src/connection/display_mock');

let passed = 0;
let failed = 0;
function check(label, ok) {
    if (ok) { console.log('PASS', label); passed++; }
    else { console.log('FAIL', label); failed++; }
}
const cmds = (c, from = 0) => Buffer.from(c.events.slice(from).filter((e) => e.type === 'command').map((e) => e.cmd));
const joined = (c, from = 0) => Buffer.concat(c.events.slice(from).filter((e) => e.type === 'data').map((e) => e.data));
const same = (a, b) => Buffer.from(a).equals(Buffer.from(b));
async function rejects(label, fn) {
    try { await fn(); check(label, false); } catch (e) { check(label, e instanceof RangeError); }
}

(async () => {
    const c = new DisplayConnectionMock();
    const lcd = new PCD8544Minimal(c);
    await lcd.ready();
    check('init_reset_first', c.events[0].type === 'reset');
    check('init_commands', same(cmds(c), [0x21, 0x04, 0x13, 0xBC, 0x20, 0x40, 0x80, 0x0C]));
    check('init_clears_504_bytes', same(joined(c), Buffer.alloc(504)));
    check('init_normal_mode_last', c.events.at(-1).type === 'command' && c.events.at(-1).cmd === 0x0C);

    let n0 = c.events.length;
    lcd.setPixel(3, 10);
    lcd.setPixel(83, 47);
    lcd.setPixel(84, 0);
    lcd.setPixel(0, 48);
    lcd.setPixel(-1, 5);
    check('set_pixel_framebuffer_only', c.events.length === n0);
    await lcd.show();
    const frame = joined(c, n0);
    check('show_address', same(cmds(c, n0), [0x40, 0x80]));
    check('show_pixels', frame.length === 504 && frame[87] === 0x04 && frame[503] === 0x80);
    lcd.clear();
    n0 = c.events.length;
    await lcd.show();
    check('clear_zeroes_framebuffer', same(joined(c, n0), Buffer.alloc(504)));

    const o = new DisplayConnectionMock();
    await new PCD8544Minimal(o, 90, 7, 3).ready();
    check('options_commands', same(cmds(o).subarray(0, 5), [0x21, 0x07, 0x17, 0xDA, 0x20]));
    await rejects('invalid_contrast', () => new PCD8544Minimal(new DisplayConnectionMock(), 91));
    await rejects('invalid_bias', () => new PCD8544Minimal(new DisplayConnectionMock(), 60, 8));
    await rejects('invalid_tc', () => new PCD8544Minimal(new DisplayConnectionMock(), 60, 3, 4));

    const fc = new DisplayConnectionMock();
    const full = new PCD8544Full(fc);
    await full.ready();
    const sent = async (action) => {
        const start = fc.events.length;
        await action();
        return cmds(fc, start);
    };
    check('set_contrast', same(await sent(() => full.setContrast(90)), [0x21, 0xDA, 0x20]));
    await rejects('set_contrast_range', () => full.setContrast(91));
    check('set_bias', same(await sent(() => full.setBias(4)), [0x21, 0x14, 0x20]));
    await rejects('set_bias_range', () => full.setBias(8));
    check('set_tc', same(await sent(() => full.setTempCoefficient(2)), [0x21, 0x06, 0x20]));
    await rejects('set_tc_range', () => full.setTempCoefficient(4));

    check('invert_on', same(await sent(() => full.setInvert(true)), [0x0D]));
    check('all_on_wins_over_invert', same(await sent(() => full.setAllOn(true)), [0x09]));
    check('invert_while_all_on_cached', same(await sent(() => full.setInvert(true)), []));
    check('display_off_blank', same(await sent(() => full.setDisplay(false)), [0x08]));
    check('invert_while_off_cached', same(await sent(() => full.setInvert(false)), []));
    check('all_on_while_off_cached', same(await sent(() => full.setAllOn(true)), []));
    check('display_on_restores_all_on', same(await sent(() => full.setDisplay(true)), [0x09]));
    await full.setInvert(true);
    check('all_on_off_restores_inverse', same(await sent(() => full.setAllOn(false)), [0x0D]));
    check('invert_off', same(await sent(() => full.setInvert(false)), [0x0C]));

    full.fill(true);
    n0 = fc.events.length;
    await full.sleep();
    check('sleep_commands', same(cmds(fc, n0), [0x08, 0x40, 0x80, 0x24]));
    check('sleep_blanks_ram', same(joined(fc, n0), Buffer.alloc(504)));
    check('sleep_keeps_framebuffer', full.getPixel(0, 0));
    n0 = fc.events.length;
    await full.wake();
    check('wake_commands', same(cmds(fc, n0), [0x20, 0x40, 0x80, 0x0C]));
    check('wake_rewrites_ram', same(joined(fc, n0), Buffer.alloc(504, 0xFF)));

    await full.setContrast(10);
    await full.setInvert(true);
    n0 = fc.events.length;
    await full.refresh();
    check('refresh_reset_first', fc.events[n0].type === 'reset');
    check('refresh_commands', same(cmds(fc, n0), [0x21, 0x06, 0x14, 0x8A, 0x20, 0x40, 0x80, 0x0D]));
    check('refresh_picture', same(joined(fc, n0), Buffer.alloc(504, 0xFF)));
    check('send_command_raw', same(await sent(() => full.sendCommand(0x00, 0x00)), [0x00, 0x00]));

    n0 = fc.events.length;
    await full.showPage(2);
    check('show_page_2', same(cmds(fc, n0), [0x42, 0x80]) && joined(fc, n0).length === 84);
    n0 = fc.events.length;
    await full.showPage(6);
    await full.showPage(-1);
    check('show_page_out_of_range_ignored', fc.events.length === n0);

    full.fill(false);
    check('fill_off', !full.getPixel(0, 0) && !full.getPixel(83, 47));
    full.drawLine(0, 0, 9, 9);
    check('draw_line_diagonal', full.getPixel(5, 5) && !full.getPixel(5, 6));
    full.fill(false);
    full.drawRect(10, 20, 3, 3, true, true);
    check('draw_rect_filled', full.getPixel(12, 22) && !full.getPixel(13, 22));
    full.fill(false);
    full.blit(4, 8, Buffer.from([0xFF, 0x01]));
    check('blit', full.getPixel(4, 15) && full.getPixel(5, 8) && !full.getPixel(5, 9));
    await rejects('blit_unaligned', () => full.blit(0, 3, Buffer.from([1])));

    console.log(`===DONE: ${passed} passed, ${failed} failed===`);
    process.exit(failed ? 1 : 0);
})();
