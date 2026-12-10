'use strict';
// Unit test for the SSD1312 driver — mocked I²C and display connections, no hardware.
const { I2CConnectionMock } = require('../../packages/periph/src/connection/i2c_mock');
const S = require('../../packages/periph/src/chips/display/ssd1312');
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

function setupOf(ext, iref) {
    return [0x00, 0xAE, 0xD5, 0x80, 0xA8, 0x3F, 0xD3, 0x00, 0x40, 0x8D, ext ? 0x10 : 0x12, 0x20, 0x02, 0xA0, 0xC0,
        0xDA, 0x12, 0x81, 0x7F, 0xD9, 0x22, 0xDB, 0x20, ...(iref ? [0xAD, 0x50] : []), 0xA4, 0xA6];
}
const SETUP = setupOf(false, false);

async function main() {
    let [c, lcd] = await build(S.SSD1312Minimal);
    checkTrue('geometry_128x64', lcd.width === 128 && lcd.height === 64);
    checkTrue('init_setup_stream_pump_0x12', eq(c.writes[0], SETUP));
    checkTrue('init_clears_8_pages', c.writes.length === 1 + 8 * 6 + 1);
    checkTrue('init_display_on_last', eq(last(c), [0x00, 0xAF]));
    let [ci] = await build(S.SSD1312Minimal, 128, 64, false, true);
    checkTrue('init_internal_iref', eq(ci.writes[0], setupOf(false, true)));
    let [cx] = await build(S.SSD1312Minimal, 128, 64, true, false);
    checkTrue('init_external_vcc_pump_off', eq(cx.writes[0], setupOf(true, false)));

    let [fc, f] = await build(S.SSD1312Full);
    checkTrue('contrast_zero_raised', await one(fc, () => f.setContrast(0), [0x81, 0x01]));
    checkTrue('precharge_dclk_units', await one(fc, () => f.setPrecharge(4, 10), [0xD9, 0x52]));
    checkTrue('vcomh_masked', await one(fc, () => f.setVcomh(0xFF), [0xDB, 0x30]));
    checkTrue('pump_7v5', await one(fc, () => f.setChargePump(true), [0x8D, 0x12]));
    checkTrue('pump_8v0', await one(fc, () => f.setChargePump(true, 8.0), [0x8D, 0x52]));
    checkTrue('pump_9v0', await one(fc, () => f.setChargePump(true, 9.0), [0x8D, 0x72]));
    checkTrue('pump_10v0', await one(fc, () => f.setChargePump(true, 10.0), [0x8D, 0x92]));
    checkTrue('pump_off', await one(fc, () => f.setChargePump(false), [0x8D, 0x10]));
    checkTrue('pump_bad_voltage_rejected', await rejects(() => f.setChargePump(true, 8.5)));
    checkTrue('seg_default', await one(fc, () => f.setComConfig(true, false), [0xDA, 0x10]));
    checkTrue('seg_sequential', await one(fc, () => f.setComConfig(false, false), [0xDA, 0x00]));
    checkTrue('seg_swap', await one(fc, () => f.setComConfig(true, true), [0xDA, 0x30]));
    checkTrue('addr_vertical', await one(fc, () => f.setAddressingMode('vertical'), [0x20, 0x01]));
    let n = fc.writes.length;
    await f.show();
    checkTrue('show_vertical_ranges', eq(fc.writes[n], [0x00, 0x21, 0, 127, 0x22, 0, 7]));
    checkTrue('addr_seg_page', await one(fc, () => f.setAddressingMode('seg_page'), [0x20, 0x09]));
    n = fc.writes.length;
    checkTrue('show_refused_in_seg_page', await rejects(() => f.show()) && await rejects(() => f.showPage(0)) && fc.writes.length === n);
    checkTrue('addr_page', await one(fc, () => f.setAddressingMode('page'), [0x20, 0x02]));
    checkTrue('addr_horizontal_rejected', await rejects(() => f.setAddressingMode('horizontal')));
    n = fc.writes.length;
    checkTrue('scroll_unsupported_nothing_sent', await rejects(() => f.setScrollHorizontal(true, 0, 7, 0))
        && await rejects(() => f.setScrollVertical(true, 0, 7, 0, 1)) && await rejects(() => f.setScrollArea(0, 8))
        && await rejects(() => f.scrollStart()) && await rejects(() => f.scrollStop()) && fc.writes.length === n);
    checkTrue('iref_internal', await one(fc, () => f.setInternalIref(true), [0xAD, 0x50]));
    checkTrue('iref_external', await one(fc, () => f.setInternalIref(false), [0xAD, 0x40]));
    checkTrue('command_lock', await one(fc, () => f.setCommandLock(true), [0xFD, 0x16]));
    checkTrue('command_unlock', await one(fc, () => f.setCommandLock(false), [0xFD, 0x12]));

    // ---- SPI ----
    const dc = new DisplayConnectionMock();
    const spi = new S.SSD1312SpiMinimal(dc);
    await spi.ready();
    const cmds = dc.events.filter((e) => e.type === 'command').map((e) => e.cmd);
    checkTrue('spi_reset_first', dc.events[0].type === 'reset');
    checkTrue('spi_setup_stream_bytes', JSON.stringify(cmds.slice(0, SETUP.length - 1)) === JSON.stringify(SETUP.slice(1)));
    checkTrue('spi_display_on_last_command', cmds[cmds.length - 1] === 0xAF);
    spi.setPixel(5, 0);
    await spi.show();
    const dc2 = new DisplayConnectionMock();
    const sf = new S.SSD1312SpiFull(dc2, 128, 64, false, false);
    await sf.ready();
    const m = dc2.events.length;
    await sf.setCommandLock(true);
    checkTrue('spi_full_new_command', JSON.stringify(dc2.events.slice(m).map((e) => e.cmd)) === '[253,22]');

    console.log(`===DONE: ${passed} passed, ${failed} failed===`);
    process.exit(failed === 0 ? 0 : 1);
}

main().catch((e) => { console.error(e); process.exit(1); });
