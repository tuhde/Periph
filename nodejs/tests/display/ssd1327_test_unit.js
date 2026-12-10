'use strict';
// Unit test for the SSD1327 driver — mocked I²C and display connections, no hardware.
const { I2CConnectionMock } = require('../../packages/periph/src/connection/i2c_mock');
const S = require('../../packages/periph/src/chips/display/ssd1327');
const { DisplayConnectionMock } = require('../../packages/periph/src/connection/display_mock');

let passed = 0;
let failed = 0;
function checkTrue(label, condition) {
    if (condition) { console.log('PASS', label); passed++; }
    else { console.log('FAIL', label); failed++; }
}

const eq = (buf, arr) => Buffer.compare(Buffer.from(buf), Buffer.from(arr)) === 0;
const build = async (Cls, ...args) => {
    const c = new I2CConnectionMock();
    const chip = new Cls(c, ...args);
    await chip.ready();
    return [c, chip];
};
const rejects = async (fn) => { try { await fn(); return false; } catch (e) { return true; } };
const throws = (fn) => { try { fn(); return false; } catch (e) { return true; } };
const payload = (writes) => Buffer.concat(writes.map((w) => Buffer.from(w).subarray(1)));

const SETUP = [0x00, 0xFD, 0x12, 0xAE, 0xA8, 0x7F, 0xA1, 0x00, 0xA2, 0x00, 0xA0, 0x00, 0xAB, 0x01,
    0x81, 0x7F, 0xB1, 0x74, 0xB3, 0x00, 0xB9, 0xBC, 0x05, 0xBE, 0x05, 0xA4];
const WINDOW = [0x00, 0x15, 0x00, 0x3F, 0x75, 0x00, 0x7F];

async function main() {
    // ---- Minimal: initialization ----
    let [c, lcd] = await build(S.SSD1327Minimal);
    checkTrue('geometry_128x128', lcd.width === 128 && lcd.height === 128);
    checkTrue('init_setup_stream', eq(c.writes[0], SETUP));
    checkTrue('init_clear_window', eq(c.writes[1], WINDOW));
    const data = c.writes.slice(2, -1);
    checkTrue('init_clear_chunks_are_data', data.every((w) => w[0] === 0x40 && !Buffer.from(w).subarray(1).some((b) => b)));
    checkTrue('init_clear_8192_bytes', payload(data).length === 8192);
    checkTrue('init_display_on_last', eq(c.writes[c.writes.length - 1], [0x00, 0xAF]));

    // ---- Minimal: pixels and show ----
    let n0 = c.writes.length;
    lcd.setPixel(0, 0, 5);
    lcd.setPixel(1, 0, 9);
    lcd.setPixel(127, 127, 15);
    lcd.setPixel(128, 0);
    lcd.setPixel(-1, 5);
    checkTrue('set_pixel_framebuffer_only', c.writes.length === n0);
    await lcd.show();
    checkTrue('show_window', eq(c.writes[n0], WINDOW));
    const p = payload(c.writes.slice(n0 + 1));
    checkTrue('show_8192_bytes', p.length === 8192);
    checkTrue('show_pair_low_nibble_left', p[0] === 0x95);
    checkTrue('show_last_pixel_high_nibble', p[p.length - 1] === 0xF0);
    lcd.setPixel(1, 0, 3);
    checkTrue('set_pixel_keeps_neighbour', lcd._fb[0] === 0x35);
    lcd.clear(15);
    checkTrue('clear_gray', lcd._fb.every((b) => b === 0xFF));
    lcd.clear();
    checkTrue('clear_zero', lcd._fb.every((b) => b === 0));

    // ---- Minimal: options and validation ----
    const o = new I2CConnectionMock();
    const o2 = new S.SSD1327Minimal(o, 128, 96, 0x51);
    await o2.ready();
    checkTrue('custom_multiplex', eq(Buffer.from(o.writes[0]).subarray(4, 6), [0xA8, 0x5F]));
    checkTrue('custom_remap', eq(Buffer.from(o.writes[0]).subarray(10, 12), [0xA0, 0x51]));
    checkTrue('height_96_clears_6144', payload(o.writes.slice(2, -1)).length === 6144);
    checkTrue('invalid_width_odd', throws(() => new S.SSD1327Minimal(new I2CConnectionMock(), 127, 128)));
    checkTrue('invalid_width_big', throws(() => new S.SSD1327Minimal(new I2CConnectionMock(), 130, 128)));
    checkTrue('invalid_height_small', throws(() => new S.SSD1327Minimal(new I2CConnectionMock(), 128, 8)));
    checkTrue('invalid_height_big', throws(() => new S.SSD1327Minimal(new I2CConnectionMock(), 128, 129)));

    // ---- Full ----
    const [fc, f] = await build(S.SSD1327Full);
    const last = () => fc.writes[fc.writes.length - 1];
    f.setPixel(10, 4, 7);
    checkTrue('get_pixel', f.getPixel(10, 4) === 7 && f.getPixel(11, 4) === 0 && f.getPixel(-1, 0) === 0);
    f.fill(15);
    checkTrue('fill', f._fb.every((b) => b === 0xFF));
    f.clear();
    f.drawLine(0, 0, 3, 3, 9);
    checkTrue('draw_line_diagonal', [0, 1, 2, 3].every((i) => f.getPixel(i, i) === 9));
    f.clear();
    f.drawRect(2, 2, 4, 3, 8);
    checkTrue('draw_rect_outline', f.getPixel(2, 2) === 8 && f.getPixel(5, 4) === 8 && f.getPixel(3, 3) === 0);
    f.drawRect(10, 10, 3, 3, 6, true);
    checkTrue('draw_rect_fill', f.getPixel(11, 11) === 6);
    f.clear();
    f.blit(0, 0, Buffer.from([0b10100000]), 3, 1, 12);
    checkTrue('blit_1bpp', f.getPixel(0, 0) === 12 && f.getPixel(1, 0) === 0 && f.getPixel(2, 0) === 12);
    f.blitGray(4, 0, Buffer.from([0x21, 0x03]), 3, 1);
    checkTrue('blit_gray', f.getPixel(4, 0) === 1 && f.getPixel(5, 0) === 2 && f.getPixel(6, 0) === 3);
    f.clear();
    f.setPixel(5, 2, 15);
    n0 = fc.writes.length;
    await f.showRegion(5, 2, 2, 1);
    checkTrue('show_region_widened_window', eq(fc.writes[n0], [0x00, 0x15, 0x02, 0x03, 0x75, 0x02, 0x02]));
    checkTrue('show_region_data', eq(fc.writes[n0 + 1], [0x40, 0xF0, 0x00]));

    const cmd = async (label, fn, expected) => { await fn(); checkTrue(label, eq(last(), expected)); };
    await cmd('contrast', () => f.setContrast(0x40), [0x00, 0x81, 0x40]);
    await cmd('display_off', () => f.setDisplay(false), [0x00, 0xAE]);
    await cmd('display_on', () => f.setDisplay(true), [0x00, 0xAF]);
    await cmd('invert_on', () => f.setInvert(true), [0x00, 0xA7]);
    await cmd('invert_off', () => f.setInvert(false), [0x00, 0xA4]);
    await cmd('all_on_1', () => f.setAllOn(1), [0x00, 0xA5]);
    await cmd('all_on_2', () => f.setAllOn(2), [0x00, 0xA6]);
    await cmd('all_on_0', () => f.setAllOn(0), [0x00, 0xA4]);
    await cmd('flip_h', () => f.setFlip(true, false), [0x00, 0xA0, 0x03]);
    await cmd('flip_v', () => f.setFlip(false, true), [0x00, 0xA0, 0x10]);
    await cmd('flip_hv', () => f.setFlip(true, true), [0x00, 0xA0, 0x13]);
    await cmd('remap', () => f.setRemap(0x51), [0x00, 0xA0, 0x51]);
    await cmd('flip_keeps_other_bits', () => f.setFlip(false, false), [0x00, 0xA0, 0x40]);
    await f.setRemap(0);
    await cmd('start_line', () => f.setStartLine(20), [0x00, 0xA1, 20]);
    await cmd('offset', () => f.setDisplayOffset(16), [0x00, 0xA2, 16]);
    await cmd('multiplex', () => f.setMultiplex(96), [0x00, 0xA8, 95]);
    await cmd('clock', () => f.setClock(2, 9), [0x00, 0xB3, 0x91]);
    await cmd('phase', () => f.setPhaseLength(3, 5), [0x00, 0xB1, 0x53]);
    await f.setSecondPrecharge(true, 6);
    checkTrue('second_precharge', eq(fc.writes[fc.writes.length - 2], [0x00, 0xD5, 0x62]) && eq(last(), [0x00, 0xB6, 6]));
    await cmd('external_vsl_keeps_precharge', () => f.setExternalVsl(true), [0x00, 0xD5, 0x63]);
    await cmd('precharge_voltage', () => f.setPrechargeVoltage(7), [0x00, 0xBC, 7]);
    await cmd('vcomh', () => f.setVcomh(4), [0x00, 0xBE, 4]);
    const ramp = Array.from({ length: 15 }, (_, i) => i + 1);
    await cmd('gray_table', () => f.setGrayTable(ramp), [0x00, 0xB8, ...ramp]);
    await cmd('gray_table_linear', () => f.setGrayTable(null), [0x00, 0xB9]);
    await cmd('vdd_external', () => f.setVddRegulator(false), [0x00, 0xAB, 0x00]);
    await cmd('vdd_internal', () => f.setVddRegulator(true), [0x00, 0xAB, 0x01]);
    await cmd('gpio', () => f.setGpio(3), [0x00, 0xB5, 3]);
    await cmd('lock', () => f.setCommandLock(true), [0x00, 0xFD, 0x16]);
    await cmd('unlock', () => f.setCommandLock(false), [0x00, 0xFD, 0x12]);
    await cmd('scroll_right', () => f.setScrollHorizontal(true, 0, 127, 2), [0x00, 0x26, 0, 0, 2, 127, 0, 63, 0]);
    await cmd('scroll_left', () => f.setScrollHorizontal(false, 8, 40, 4, 2, 30), [0x00, 0x27, 0, 8, 4, 40, 2, 30, 0]);
    await cmd('scroll_start', () => f.scrollStart(), [0x00, 0x2F]);
    n0 = fc.writes.length;
    await f.scrollStop();
    checkTrue('scroll_stop_rewrites_ram', eq(fc.writes[n0], [0x00, 0x2E]) && eq(fc.writes[n0 + 1], WINDOW)
        && payload(fc.writes.slice(n0 + 2)).length === 8192);
    await f.sleep();
    checkTrue('sleep_deep', eq(fc.writes[fc.writes.length - 2], [0x00, 0xAE]) && eq(last(), [0x00, 0xAB, 0x00]));
    await f.wake();
    checkTrue('wake_regulator_then_on', eq(fc.writes[fc.writes.length - 2], [0x00, 0xAB, 0x01]) && eq(last(), [0x00, 0xAF]));
    await f.sleep(false);
    checkTrue('sleep_light', eq(last(), [0x00, 0xAE]));
    await f.wake();
    checkTrue('wake_light', eq(last(), [0x00, 0xAF]) && eq(fc.writes[fc.writes.length - 2], [0x00, 0xAE]));
    await cmd('send_command', () => f.sendCommand(0x84, 0x85), [0x00, 0x84, 0x85]);
    checkTrue('gray_table_short', await rejects(() => f.setGrayTable([1, 2, 3])));
    checkTrue('gray_table_not_increasing', await rejects(() => f.setGrayTable(new Array(15).fill(1))));
    checkTrue('gray_table_too_big', await rejects(() => f.setGrayTable(Array.from({ length: 15 }, (_, i) => 50 + i))));
    checkTrue('multiplex_range', await rejects(() => f.setMultiplex(8)));
    checkTrue('interval_range', await rejects(() => f.setScrollHorizontal(true, 0, 1, 8)));
    checkTrue('clock_range', await rejects(() => f.setClock(17, 0)));

    // ---- SPI ----
    const dc = new DisplayConnectionMock();
    const spi = new S.SSD1327SpiMinimal(dc);
    await spi.ready();
    const cmds = dc.events.filter((e) => e.type === 'command').map((e) => e.cmd);
    const datas = dc.events.filter((e) => e.type === 'data');
    checkTrue('spi_reset_first', dc.events[0].type === 'reset');
    checkTrue('spi_setup_stream_bytes', JSON.stringify(cmds.slice(0, 25)) === JSON.stringify(SETUP.slice(1)));
    checkTrue('spi_display_on_last_command', cmds[cmds.length - 1] === 0xAF);
    checkTrue('spi_init_clear_8192', datas.reduce((a, e) => a + e.data.length, 0) === 8192);
    spi.setPixel(0, 0, 4);
    const n = dc.events.length;
    await spi.show();
    const shown = dc.events.slice(n);
    checkTrue('spi_show_window_then_data', JSON.stringify(shown.slice(0, 6).map((e) => e.cmd)) === '[21,0,63,117,0,127]');
    checkTrue('spi_show_payload', shown[6].type === 'data' && shown[6].data[0] === 0x04);
    const dc2 = new DisplayConnectionMock();
    const sf = new S.SSD1327SpiFull(dc2);
    await sf.ready();
    const m = dc2.events.length;
    await sf.setScrollHorizontal(true, 0, 127, 0);
    checkTrue('spi_full_scroll', JSON.stringify(dc2.events.slice(m).map((e) => e.cmd)) === '[38,0,0,0,127,0,63,0]');
    checkTrue('spi_full_is_full', sf instanceof S.SSD1327Full);

    console.log(`===DONE: ${passed} passed, ${failed} failed===`);
    process.exit(failed === 0 ? 0 : 1);
}

main().catch((e) => { console.error(e); process.exit(1); });
