'use strict';
// Unit test for the SSD1675A driver — mocked display connection, no hardware.
const { DisplayConnectionMock } = require('../../packages/periph/src/connection/display_mock');
const {
    SSD1675AMinimal, SSD1675AFull, BLACK, WHITE, RED,
} = require('../../packages/periph/src/chips/display/ssd1675a');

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
    const OTP = '1A:1900 22:90 20: 22:C7 20:';
    let { conn, d, since } = await make(SSD1675AMinimal);
    const ev = conn.events;
    checkTrue('init: 10 ms, reset, wait BUSY (active high)', ev[0].type === 'delay' && ev[0].ms === 10
        && ev[1].type === 'reset' && ev[2].type === 'waitBusy' && ev[2].busyActiveHigh === true && ev[2].timeoutMs === 30000);
    checkTrue('init command sequence',
        trace(conn) === '12: 74:54 7E:3B 01:270100 3A:30 3B:0A 3C:05 11:03 44:0013 45:00002701 4E:00 4F:0000');
    checkTrue('init ends with a BUSY wait', ev[ev.length - 1].type === 'waitBusy');
    checkTrue('init: every command holds CS#', allHeld(conn));
    ({ conn } = await make(SSD1675AMinimal, { width: 122, height: 250 }));
    checkTrue('122 x 250 uses a 16-byte stride', trace(conn).includes('44:000F 45:0000F900'));
    for (const [label, options] of [['width 0', { width: 0 }], ['width 161', { width: 161 }],
        ['height 15', { height: 15 }], ['height 297', { height: 297 }]]) {
        checkTrue(`rejects ${label}`, throwsSync(() => new SSD1675AMinimal(new DisplayConnectionMock(), options)));
    }
    const bad = new DisplayConnectionMock();
    bad.ready = false;
    checkTrue('init timeout rejects', await rejects(() => new SSD1675AMinimal(bad).ready()));

    // --- framebuffer and show ---
    ({ conn, d, since } = await make(SSD1675AFull, { width: 16, height: 16 }));
    checkTrue('white after init', d.getPixel(0, 0) === WHITE);
    d.setPixel(0, 0);
    d.setPixel(9, 1, RED);
    d.setPixel(16, 0);
    d.setPixel(0, -1);
    checkTrue('pixel readback', d.getPixel(0, 0) === BLACK && d.getPixel(9, 1) === RED);
    checkTrue('show: counters, planes, OTP waveform, display',
        await since(() => d.show()) === `4E:00 4F:0000 24:7FFFFFBF${'FF'.repeat(28)} 4E:00 4F:0000 26:00000040${'00'.repeat(28)} ${OTP}`);
    checkTrue('show waits, CS# held', conn.events[conn.events.length - 1].type === 'waitBusy' && allHeld(conn));
    checkTrue('refresh: temperature, OTP waveform, display only', await since(() => d.refresh()) === OTP);

    // --- region and flip ---
    ({ conn, d, since } = await make(SSD1675AFull, { width: 32, height: 16 }));
    d.setPixel(8, 1);
    checkTrue('show_region: byte-aligned window and restore', await since(() => d.showRegion(9, 1, 3, 2))
        === `44:0101 45:01000200 4E:01 4F:0100 24:7FFF 4E:01 4F:0100 26:0000 44:0003 45:00000F00 ${OTP}`);
    checkTrue('bad regions reject', await rejects(() => d.showRegion(0, 0, 0, 1)) && await rejects(() => d.showRegion(32, 0, 8, 1)));
    ({ conn, d, since } = await make(SSD1675AFull, { width: 16, height: 16 }));
    checkTrue('flip registers', await since(() => d.setFlip(true, true)) === '11:00 44:0100 45:0F000000 4E:01 4F:0F00');
    d.setPixel(0, 0);
    checkTrue('flip: bytes bit-reversed', (await since(() => d.show())).includes(`24:FE${'FF'.repeat(31)}`));
    checkTrue('flip: framebuffer unchanged', d.getPixel(0, 0) === BLACK);

    // --- sleep / wake ---
    ({ conn, d, since } = await make(SSD1675AFull, { width: 16, height: 16 }));
    checkTrue('sleep mode 1', await since(() => d.sleep()) === '10:01');
    checkTrue('sleep mode 2', await since(() => d.sleep(false)) === '10:03');
    let resets = conn.resetCount;
    await d.show();
    checkTrue('show after sleep resets', conn.resetCount === resets + 1);
    await d.wake();
    checkTrue('wake resets', conn.resetCount === resets + 2);

    // --- settings ---
    const cases = [
        ['gate scan', () => d.setGateScan(true, false, true), '01:0F0005 0F:0000'],
        ['gate scan start', () => d.setGateScan(false, false, false, 5), '01:0F0000 0F:0500'],
        ['VGH 21 V', () => d.setGateVoltage(21), '03:19'],
        ['VGH 10 V', () => d.setGateVoltage(10), '03:03'],
        ['VGH clamps', () => d.setGateVoltage(30), '03:19'],
        ['source POR values', () => d.setSourceVoltage(15, 5, -15), '04:41A832'],
        ['source table ends', () => d.setSourceVoltage(18, 2.4, -18), '04:508E3E'],
        ['source 8.8 / 9.0 V', () => d.setSourceVoltage(9, 8.8, -9), '04:23CE1A'],
        ['source gap rounding', () => d.setSourceVoltage(8.95, 8.85, -9), '04:23CE1A'],
        ['VCOM -0.2 V', () => d.setVcom(-0.2), '2C:08'],
        ['VCOM -1.0 V', () => d.setVcom(-1), '2C:28'],
        ['VCOM -3.0 V', () => d.setVcom(-3), '2C:78'],
        ['border', () => d.setBorder(0xC0), '3C:C0'],
        ['soft start', () => d.setSoftStart(1, 2, 3, 4), '0C:01020304'],
        ['frame timing', () => d.setFrameTiming(48, 10), '3A:30 3B:0A'],
        ['raw command', () => d.sendCommand(0x7F), '7F:'],
    ];
    for (const [label, fn, expected] of cases) checkTrue(label, await since(fn) === expected);

    // --- temperature / waveform ---
    checkTrue('setTemperature sends nothing', await since(async () => d.setTemperature(-25)) === '');
    checkTrue('temperature -25 C', await since(() => d.refresh()) === '1A:E700 22:90 20: 22:C7 20:');
    d.setTemperature(0.5);
    checkTrue('temperature 0.5 C', await since(() => d.refresh()) === '1A:0080 22:90 20: 22:C7 20:');
    d.setTemperature(25);
    d.useExternalSensor(true);
    checkTrue('external sensor: 0xB0 instead of 0x1A + 0x90', await since(() => d.refresh()) === '22:B0 20: 22:C7 20:');
    d.useExternalSensor(false);
    const lut = Buffer.alloc(76);
    Buffer.from([0x17, 0x41, 0xAC, 0x32, 0x1B, 0x07]).copy(lut, 70);
    checkTrue('lut length rejects', await rejects(() => d.writeLut(Buffer.alloc(100))));
    checkTrue('lut 70', await since(() => d.writeLut(lut.subarray(0, 70))) === '32:' + '00'.repeat(70));
    checkTrue('user lut: display only', await since(() => d.refresh()) === '22:C7 20:');
    checkTrue('lut 76 trailing bytes', await since(() => d.writeLut(lut)) === '32:' + '00'.repeat(70) + ' 03:17 04:41AC32 3A:1B 3B:07');
    checkTrue('wake sends the user waveform again', (await since(() => d.wake())).includes('32:' + '00'.repeat(70)));
    d.useOtpWaveform();
    checkTrue('useOtpWaveform returns to the OTP waveform', await since(() => d.refresh()) === OTP);

    // --- drawing ---
    ({ conn, d } = await make(SSD1675AFull, { width: 16, height: 16 }));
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
