'use strict';
// Unit test for the SSD1309 driver — mocked I²C and display connections, no hardware.
const { I2CConnectionMock } = require('../../packages/periph/src/connection/i2c_mock');
const S = require('../../packages/periph/src/chips/display/ssd1309');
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

const SETUP = [0x00, 0xAE, 0xD5, 0x70, 0xA8, 0x3F, 0xD3, 0x00, 0x40, 0x20, 0x02, 0xA0, 0xC0, 0xDA, 0x12, 0x81, 0x7F,
    0xD9, 0x22, 0xDB, 0x34, 0xA4, 0xA6];

async function main() {
    let [c, lcd] = await build(S.SSD1309Minimal);
    checkTrue('geometry_128x64', lcd.width === 128 && lcd.height === 64);
    checkTrue('init_setup_stream_no_charge_pump', eq(c.writes[0], SETUP));
    checkTrue('init_clears_8_pages', c.writes.length === 1 + 8 * 6 + 1);
    checkTrue('init_display_on_last', eq(last(c), [0x00, 0xAF]));
    checkTrue('external_vcc_false_rejected', await rejects(() => build(S.SSD1309Minimal, 128, 64, false)));
    checkTrue('external_vcc_false_rejected_full', await rejects(() => build(S.SSD1309Full, 128, 64, false)));

    let [fc, f] = await build(S.SSD1309Full);
    checkTrue('contrast_inherited', await one(fc, () => f.setContrast(0), [0x81, 0x00]));
    checkTrue('precharge_inherited', await one(fc, () => f.setPrecharge(2, 5), [0xD9, 0x52]));
    checkTrue('vcomh_masked', await one(fc, () => f.setVcomh(0xFF), [0xDB, 0x3C]));
    const n = fc.writes.length;
    await f.setChargePump(false);
    checkTrue('pump_off_noop', fc.writes.length === n);
    checkTrue('pump_on_rejected', await rejects(() => f.setChargePump(true)) && fc.writes.length === n);
    checkTrue('scroll_h_right', await one(fc, () => f.setScrollHorizontal(true, 0, 7, 7), [0x26, 0x00, 0, 7, 7, 0x00, 0x00, 0x7F]));
    checkTrue('scroll_h_left_window', await one(fc, () => f.setScrollHorizontal(false, 1, 3, 4, 8, 120), [0x27, 0x00, 1, 4, 3, 0x00, 8, 120]));
    checkTrue('scroll_diagonal', await one(fc, () => f.setScrollVertical(true, 0, 7, 6, 5), [0x29, 0x01, 0, 6, 7, 5, 0x00, 0x7F]));
    checkTrue('scroll_diagonal_window', await one(fc, () => f.setScrollVertical(false, 2, 4, 0, 1, 0, 4, 100), [0x2A, 0x00, 2, 0, 4, 1, 4, 100]));
    checkTrue('content_scroll_left', await one(fc, () => f.scrollContent(false, 2, 5, 8, 120), [0x2D, 0x00, 2, 0x01, 5, 0x00, 8, 120]));
    checkTrue('content_scroll_right', await one(fc, () => f.scrollContent(true, 0, 7, 0, 127), [0x2C, 0x00, 0, 0x01, 7, 0x00, 0, 127]));
    checkTrue('gpio_high', await one(fc, () => f.setGpio(3), [0xDC, 0x03]));
    checkTrue('command_lock', await one(fc, () => f.setCommandLock(true), [0xFD, 0x16]));
    checkTrue('command_unlock', await one(fc, () => f.setCommandLock(false), [0xFD, 0x12]));
    checkTrue('inherited_display_on', await one(fc, () => f.setDisplay(true), [0xAF]));

    // ---- SPI ----
    const dc = new DisplayConnectionMock();
    const spi = new S.SSD1309SpiMinimal(dc);
    await spi.ready();
    const cmds = dc.events.filter((e) => e.type === 'command').map((e) => e.cmd);
    checkTrue('spi_reset_first', dc.events[0].type === 'reset');
    checkTrue('spi_setup_stream_bytes', JSON.stringify(cmds.slice(0, SETUP.length - 1)) === JSON.stringify(SETUP.slice(1)));
    checkTrue('spi_display_on_last_command', cmds[cmds.length - 1] === 0xAF);
    spi.setPixel(5, 0);
    await spi.show();
    const dc2 = new DisplayConnectionMock();
    const sf = new S.SSD1309SpiFull(dc2, 128, 64, true);
    await sf.ready();
    const m = dc2.events.length;
    await sf.setGpio(2);
    checkTrue('spi_full_new_command', JSON.stringify(dc2.events.slice(m).map((e) => e.cmd)) === '[220,2]');

    console.log(`===DONE: ${passed} passed, ${failed} failed===`);
    process.exit(failed === 0 ? 0 : 1);
}

main().catch((e) => { console.error(e); process.exit(1); });
