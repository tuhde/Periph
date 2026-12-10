'use strict';
// Unit test for the SSD1315 driver — mocked I²C and display connections, no hardware.
const { I2CConnectionMock } = require('../../packages/periph/src/connection/i2c_mock');
const S = require('../../packages/periph/src/chips/display/ssd1315');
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
/** True when fn() writes exactly one command stream {0x00, want...}. */
async function one(c, fn, want) {
    const n = c.writes.length;
    await fn();
    return c.writes.length === n + 1 && eq(last(c), [0x00, ...want]);
}

function setupOf(ext, iref = []) {
    return [0x00, 0xAE, 0xD5, 0x80, 0xA8, 0x3F, 0xD3, 0x00, 0x40, 0x8D, ext ? 0x10 : 0x14, 0x20, 0x02, 0xA0, 0xC0,
        0xDA, 0x12, 0x81, 0x7F, 0xD9, 0x22, 0xDB, 0x20, ...iref, 0xA4, 0xA6];
}
const SETUP = setupOf(false);

async function main() {
    let [c, lcd] = await build(S.SSD1315Minimal);
    checkTrue('geometry_128x64', lcd.width === 128 && lcd.height === 64);
    checkTrue('init_setup_stream', eq(c.writes[0], SETUP));
    checkTrue('init_clears_8_pages', c.writes.length === 1 + 8 * 6 + 1);
    checkTrue('init_display_on_last', eq(last(c), [0x00, 0xAF]));
    let [c19] = await build(S.SSD1315Minimal, 128, 64, false, 0);
    checkTrue('init_internal_iref_19', eq(c19.writes[0], setupOf(false, [0xAD, 0x10])));
    let [c30] = await build(S.SSD1315Minimal, 128, 64, false, 1);
    checkTrue('init_internal_iref_30', eq(c30.writes[0], setupOf(false, [0xAD, 0x30])));
    let [cx] = await build(S.SSD1315Minimal, 128, 64, true, null);
    checkTrue('init_external_vcc_pump_off', eq(cx.writes[0], setupOf(true)));
    checkTrue('bad_iref_rejected', await rejects(() => build(S.SSD1315Minimal, 128, 64, false, 5)));
    checkTrue('bad_width_rejected', await rejects(() => build(S.SSD1315Minimal, 129, 64, false, null)));

    let [fc, f] = await build(S.SSD1315Full);
    checkTrue('contrast', await one(fc, () => f.setContrast(0x55), [0x81, 0x55]));
    checkTrue('contrast_zero_raised', await one(fc, () => f.setContrast(0), [0x81, 0x01]));
    checkTrue('precharge_dclk_units', await one(fc, () => f.setPrecharge(4, 10), [0xD9, 0x52]));
    checkTrue('precharge_odd_rounds_up', await one(fc, () => f.setPrecharge(3, 5), [0xD9, 0x32]));
    checkTrue('precharge_max', await one(fc, () => f.setPrecharge(30, 30), [0xD9, 0xFF]));
    checkTrue('vcomh_masked', await one(fc, () => f.setVcomh(0xFF), [0xDB, 0x30]));
    checkTrue('pump_7v5', await one(fc, () => f.setChargePump(true), [0x8D, 0x14]));
    checkTrue('pump_8v5', await one(fc, () => f.setChargePump(true, 8.5), [0x8D, 0x94]));
    checkTrue('pump_9v0', await one(fc, () => f.setChargePump(true, 9.0), [0x8D, 0x95]));
    checkTrue('pump_off', await one(fc, () => f.setChargePump(false), [0x8D, 0x10]));
    checkTrue('pump_bad_voltage_rejected', await rejects(() => f.setChargePump(true, 6)));
    checkTrue('scroll_h_right', await one(fc, () => f.setScrollHorizontal(true, 0, 7, 7), [0x26, 0x00, 0, 7, 7, 0x00, 0x7F]));
    checkTrue('scroll_h_left_window', await one(fc, () => f.setScrollHorizontal(false, 1, 3, 4, 8, 120), [0x27, 0x00, 1, 4, 3, 8, 120]));
    checkTrue('scroll_diagonal', await one(fc, () => f.setScrollVertical(true, 0, 7, 6, 5), [0x29, 0x01, 0, 6, 7, 5, 0x00, 0x7F]));
    checkTrue('scroll_diagonal_window', await one(fc, () => f.setScrollVertical(false, 2, 4, 0, 1, 0, 4, 100), [0x2A, 0x00, 2, 0, 4, 1, 4, 100]));
    checkTrue('iref_19', await one(fc, () => f.setInternalIref(true, 19), [0xAD, 0x10]));
    checkTrue('iref_30', await one(fc, () => f.setInternalIref(true, 30), [0xAD, 0x30]));
    checkTrue('iref_external', await one(fc, () => f.setInternalIref(false), [0xAD, 0x00]));
    checkTrue('content_scroll_left', await one(fc, () => f.scrollContent(false, 2, 5, 8, 120), [0x2D, 0x00, 2, 0x01, 5, 8, 120]));
    checkTrue('content_scroll_right', await one(fc, () => f.scrollContent(true, 0, 7, 0, 127), [0x2C, 0x00, 0, 0x01, 7, 0, 127]));
    checkTrue('fade', await one(fc, () => f.setFade('fade', 3), [0x23, 0x23]));
    checkTrue('blink', await one(fc, () => f.setFade('blink', 15), [0x23, 0x3F]));
    checkTrue('fade_off', await one(fc, () => f.setFade('off'), [0x23, 0x00]));
    checkTrue('fade_bad_mode_rejected', await rejects(() => f.setFade('x')));
    checkTrue('zoom_on', await one(fc, () => f.setZoom(true), [0xD6, 0x01]));
    checkTrue('zoom_off', await one(fc, () => f.setZoom(false), [0xD6, 0x00]));
    checkTrue('com_sequential', await one(fc, () => f.setComConfig(false), [0xDA, 0x02]));
    checkTrue('zoom_refused_with_sequential_com', await rejects(() => f.setZoom(true)));
    checkTrue('com_alternative', await one(fc, () => f.setComConfig(true), [0xDA, 0x12]));
    checkTrue('zoom_after_alternative', await one(fc, () => f.setZoom(true), [0xD6, 0x01]));
    let [, f32] = await build(S.SSD1315Full, 128, 32);
    checkTrue('zoom_refused_32_rows', await rejects(() => f32.setZoom(true)));
    checkTrue('inherited_display_on', await one(fc, () => f.setDisplay(true), [0xAF]));
    f.setPixel(3, 10);
    checkTrue('inherited_framebuffer', f.getPixel(3, 10) === true && f.getPixel(4, 10) === false);

    // ---- SPI ----
    const dc = new DisplayConnectionMock();
    const spi = new S.SSD1315SpiMinimal(dc);
    await spi.ready();
    const cmds = dc.events.filter((e) => e.type === 'command').map((e) => e.cmd);
    checkTrue('spi_reset_first', dc.events[0].type === 'reset');
    checkTrue('spi_setup_stream_bytes', JSON.stringify(cmds.slice(0, SETUP.length - 1)) === JSON.stringify(SETUP.slice(1)));
    checkTrue('spi_display_on_last_command', cmds[cmds.length - 1] === 0xAF);
    spi.setPixel(5, 0);
    await spi.show();
    const dc2 = new DisplayConnectionMock();
    const sf = new S.SSD1315SpiFull(dc2, 128, 64, false, null);
    await sf.ready();
    const m = dc2.events.length;
    await sf.setZoom(true);
    checkTrue('spi_full_new_command', JSON.stringify(dc2.events.slice(m).map((e) => e.cmd)) === '[214,1]');

    console.log(`===DONE: ${passed} passed, ${failed} failed===`);
    process.exit(failed === 0 ? 0 : 1);
}

main().catch((e) => { console.error(e); process.exit(1); });
