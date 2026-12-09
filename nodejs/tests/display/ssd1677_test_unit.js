'use strict';
// Unit test for the SSD1677 driver — mocked display connection, no hardware.
const { DisplayConnectionMock } = require('../../packages/periph/src/connection/display_mock');
const {
    SSD1677Minimal, SSD1677Full, BLACK, WHITE, RED, MODE_BW,
} = require('../../packages/periph/src/chips/display/ssd1677');

let passed = 0;
let failed = 0;
function checkTrue(label, condition) {
    if (condition) { console.log('PASS', label); passed++; }
    else { console.log('FAIL', label); failed++; }
}
async function rejects(fn) { try { await fn(); return false; } catch (e) { return true; } }
function throwsSync(fn) { try { fn(); return false; } catch (e) { return true; } }
const hex = (n) => n.toString(16).padStart(2, '0').toUpperCase();
// commands since `from` as "CC:bytes CC:bytes"
const trace = (conn, from = 0) => conn.events.slice(from).filter((e) => e.type === 'command')
    .map((e) => `${hex(e.cmd)}:${e.data.toString('hex').toUpperCase()}`).join(' ');
const allHeld = (conn) => conn.events.filter((e) => e.type === 'command').every((e) => e.holdCs === true);

async function make(Cls, options) {
    const conn = new DisplayConnectionMock();
    const d = new Cls(conn, options);
    await d.ready();
    const since = async (fn) => { const n = conn.events.length; await fn(); return trace(conn, n); };
    return { conn, d, since };
}

async function main() {
    // --- initialisation ---
    let { conn, d, since } = await make(SSD1677Minimal);
    const ev = conn.events;
    checkTrue('init: 10 ms, reset, wait BUSY (active high)', ev[0].type === 'delay' && ev[0].ms === 10
        && ev[1].type === 'reset' && ev[2].type === 'waitBusy' && ev[2].busyActiveHigh === true && ev[2].timeoutMs === 60000);
    checkTrue('init command sequence',
        trace(conn) === '12: 01:DF0100 11:03 44:00001F03 45:0000DF01 3C:05 18:80 0C:AEC7C3C040 4E:0000 4F:0000');
    checkTrue('init ends with a BUSY wait', ev[ev.length - 1].type === 'waitBusy');
    checkTrue('init: every command holds CS#', allHeld(conn));
    for (const [label, options] of [['width 122', { width: 122 }], ['width 968', { width: 968 }], ['height 681', { height: 681 }]]) {
        checkTrue(`rejects ${label}`, throwsSync(() => new SSD1677Minimal(new DisplayConnectionMock(), options)));
    }
    const bad = new DisplayConnectionMock();
    bad.ready = false;
    checkTrue('init timeout rejects', await rejects(() => new SSD1677Minimal(bad).ready()));

    // --- framebuffer and show ---
    ({ conn, d, since } = await make(SSD1677Full, { width: 16, height: 2 }));
    checkTrue('white after init', d.getPixel(0, 0) === WHITE);
    d.setPixel(0, 0);
    d.setPixel(9, 1, RED);
    d.setPixel(16, 0);
    d.setPixel(0, -1);
    checkTrue('pixel readback', d.getPixel(0, 0) === BLACK && d.getPixel(9, 1) === RED);
    checkTrue('show: counters, planes, sequence',
        await since(() => d.show()) === '4E:0000 4F:0000 24:7FFFFFBF 4E:0000 4F:0000 26:00000040 22:F7 20:');
    checkTrue('show waits, CS# held', conn.events[conn.events.length - 1].type === 'waitBusy' && allHeld(conn));
    d.setUpdateMode(MODE_BW);
    checkTrue('refresh in B/W mode', await since(() => d.refresh()) === '22:FF 20:');

    // --- region and flip ---
    ({ conn, d, since } = await make(SSD1677Full, { width: 32, height: 4 }));
    d.setPixel(8, 1);
    checkTrue('show_region: byte-aligned window and restore', await since(() => d.showRegion(9, 1, 3, 2))
        === '44:08000F00 45:01000200 4E:0800 4F:0100 24:7FFF 4E:0800 4F:0100 26:0000 44:00001F00 45:00000300 22:F7 20:');
    checkTrue('bad regions reject', await rejects(() => d.showRegion(0, 0, 0, 1)) && await rejects(() => d.showRegion(32, 0, 8, 1)));
    ({ conn, d, since } = await make(SSD1677Full, { width: 16, height: 2 }));
    checkTrue('flip registers', await since(() => d.setFlip(true, true)) === '11:00 44:0F000000 45:01000000 4E:0F00 4F:0100');
    d.setPixel(0, 0);
    checkTrue('flip: bytes bit-reversed', (await since(() => d.show())).includes('24:FEFFFFFF'));
    checkTrue('flip: framebuffer unchanged', d.getPixel(0, 0) === BLACK);

    // --- sleep / wake ---
    ({ conn, d, since } = await make(SSD1677Full, { width: 16, height: 2 }));
    checkTrue('deep sleep', await since(() => d.sleep()) === '10:03');
    let resets = conn.resetCount;
    await d.show();
    checkTrue('show after sleep resets', conn.resetCount === resets + 1);
    await d.wake();
    checkTrue('wake resets', conn.resetCount === resets + 2);

    // --- settings ---
    const cases = [
        ['gate scan', () => d.setGateScan(true, false), '01:010004'],
        ['VGH 20 V', () => d.setGateVoltage(20), '03:17'],
        ['VGH 12 V', () => d.setGateVoltage(12), '03:07'],
        ['VGH 16 V', () => d.setGateVoltage(16), '03:0F'],
        ['source POR values', () => d.setSourceVoltage(15, 5, -15), '04:41A832'],
        ['source table ends', () => d.setSourceVoltage(17, 2.4, -17), '04:4B8E3A'],
        ['source 8.8 / 9.0 V', () => d.setSourceVoltage(9, 8.8, -9), '04:23CE1A'],
        ['VSH2 9.0 V', () => d.setSourceVoltage(15, 9, -9), '04:41231A'],
        ['source gap rounding', () => d.setSourceVoltage(10, 8.95, -9), '04:28231A'],
        ['VSH1 and VSL clamp', () => d.setSourceVoltage(20, 5, -5), '04:4BA81A'],
        ['VCOM -0.2 V', () => d.setVcom(-0.2), '2C:08'],
        ['VCOM -3.0 V', () => d.setVcom(-3), '2C:78'],
        ['VCOM -4.0 V', () => d.setVcom(-4), '2C:A0'],
        ['VCOM clamps', () => d.setVcom(-9), '2C:A0'],
        ['border', () => d.setBorder(0xC0), '3C:C0'],
        ['soft start', () => d.setSoftStart(1, 2, 3, 4, 5), '0C:0102030405'],
        ['external sensor', () => d.setTemperatureSensor(false), '18:48'],
        ['temperature 25 C', () => d.writeTemperature(25), '1A:1900'],
        ['temperature -25 C', () => d.writeTemperature(-25), '1A:E700'],
        ['temperature 0.5 C', () => d.writeTemperature(0.5), '1A:0080'],
        ['raw command', () => d.sendCommand(0x7F), '7F:'],
    ];
    for (const [label, fn, expected] of cases) checkTrue(label, await since(fn) === expected);
    checkTrue('vsh1 < vsh2 rejects', await rejects(() => d.setSourceVoltage(5, 6, -15)));
    const lut = Buffer.alloc(110);
    Buffer.from([0x17, 0x41, 0xA8, 0x32, 0x36]).copy(lut, 105);
    checkTrue('lut length rejects', await rejects(() => d.writeLut(Buffer.alloc(100))));
    checkTrue('lut 105', await since(() => d.writeLut(lut.subarray(0, 105))) === '32:' + '00'.repeat(105));
    checkTrue('user lut: display only, colour', await since(() => d.refresh()) === '22:C7 20:');
    checkTrue('lut 110 trailing bytes', (await since(() => d.writeLut(lut))).endsWith(' 03:17 04:41A832 2C:36'));
    d.setUpdateMode(MODE_BW);
    checkTrue('user lut: display only, B/W', await since(() => d.refresh()) === '22:CF 20:');
    await d.wake();
    checkTrue('wake returns to the OTP waveform', await since(() => d.refresh()) === '22:FF 20:');

    // --- drawing ---
    ({ conn, d } = await make(SSD1677Full, { width: 16, height: 8 }));
    d.clear(RED);
    checkTrue('clear red', d.getPixel(5, 5) === RED);
    d.clear();
    d.drawLine(0, 0, 7, 7);
    checkTrue('line', d.getPixel(3, 3) === BLACK && d.getPixel(3, 4) === WHITE);
    d.clear();
    d.drawRect(1, 1, 4, 4);
    checkTrue('outline rect', d.getPixel(1, 1) === BLACK && d.getPixel(2, 2) === WHITE);
    d.drawRect(1, 1, 4, 4, RED, true);
    checkTrue('filled rect', d.getPixel(2, 2) === RED);
    d.clear();
    d.blit(8, 0, [0xA0], 4, 1);
    checkTrue('blit', d.getPixel(8, 0) === BLACK && d.getPixel(9, 0) === WHITE && d.getPixel(10, 0) === BLACK);
    conn.ready = false;
    checkTrue('BUSY timeout rejects', await rejects(() => d.waitBusy(5)) && await rejects(() => d.show()));
    conn.ready = true;
    checkTrue('driver usable again after a timeout', !(await rejects(() => d.show())));

    console.log(`===DONE: ${passed} passed, ${failed} failed===`);
    process.exit(failed ? 1 : 0);
}
main();
