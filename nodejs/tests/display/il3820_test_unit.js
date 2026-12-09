'use strict';
// Unit test for the IL3820 driver — mocked display connection, no hardware.
const { DisplayConnectionMock } = require('../../packages/periph/src/connection/display_mock');
const {
    IL3820Minimal, IL3820Full, BLACK, WHITE,
} = require('../../packages/periph/src/chips/display/il3820');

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
    const OTP = '1A:1900 22:FF 20:';
    const SYNC = `4E:00 4F:0000 24:${'FF'.repeat(32)}`;
    // --- initialisation ---
    let { conn, d, since } = await make(IL3820Minimal);
    const ev = conn.events;
    checkTrue('init: 10 ms, reset, wait BUSY (active high)', ev[0].type === 'delay' && ev[0].ms === 10
        && ev[1].type === 'reset' && ev[2].type === 'waitBusy' && ev[2].busyActiveHigh === true && ev[2].timeoutMs === 30000);
    checkTrue('init command sequence (no software reset)',
        trace(conn) === '01:3F0100 03:EA 04:0A 3A:02 3B:08 3C:33 11:03 44:001D 45:00003F01 4E:00 4F:0000');
    checkTrue('init: every command holds CS#', allHeld(conn));
    ({ conn } = await make(IL3820Minimal, { width: 128, height: 296 }));
    checkTrue('128 x 296 uses a 16-byte stride', trace(conn).includes('44:000F 45:00002701'));
    for (const [label, options] of [['width 0', { width: 0 }], ['width 241', { width: 241 }],
        ['height 15', { height: 15 }], ['height 321', { height: 321 }]]) {
        checkTrue(`rejects ${label}`, throwsSync(() => new IL3820Minimal(new DisplayConnectionMock(), options)));
    }
    const bad = new DisplayConnectionMock();
    bad.ready = false;
    checkTrue('init timeout rejects', await rejects(() => new IL3820Minimal(bad).ready()));

    // --- framebuffer and show ---
    ({ conn, d, since } = await make(IL3820Full, { width: 16, height: 16 }));
    checkTrue('white after init', d.getPixel(0, 0) === WHITE);
    d.setPixel(0, 0);
    d.setPixel(9, 1);
    d.setPixel(16, 0);
    d.setPixel(0, -1);
    checkTrue('pixel readback', d.getPixel(0, 0) === BLACK && d.getPixel(9, 1) === BLACK);
    const fb = `7FFFFFBF${'FF'.repeat(28)}`;
    checkTrue('show: counters, RAM, OTP waveform, history sync',
        await since(() => d.show()) === `4E:00 4F:0000 24:${fb} ${OTP} 4E:00 4F:0000 24:${fb}`);
    checkTrue('CS# held', allHeld(conn));
    checkTrue('refresh: temperature, OTP waveform, history sync',
        await since(() => d.refresh()) === `${OTP} 4E:00 4F:0000 24:${fb}`);
    d.clear();

    // --- region and flip ---
    ({ conn, d, since } = await make(IL3820Full, { width: 32, height: 16 }));
    d.setPixel(8, 1);
    checkTrue('show_region: window, restore, update, sync', await since(() => d.showRegion(9, 1, 3, 2))
        === `44:0101 45:01000200 4E:01 4F:0100 24:7FFF 44:0003 45:00000F00 ${OTP} 4E:00 4F:0000 24:${'FF'.repeat(5)}7F${'FF'.repeat(58)}`);
    checkTrue('bad regions reject', await rejects(() => d.showRegion(0, 0, 0, 1)) && await rejects(() => d.showRegion(32, 0, 8, 1)));
    ({ conn, d, since } = await make(IL3820Full, { width: 16, height: 16 }));
    checkTrue('flip registers', await since(() => d.setFlip(true, true)) === '11:00 44:0100 45:0F000000 4E:01 4F:0F00');
    d.setPixel(0, 0);
    checkTrue('flip: bytes bit-reversed', (await since(() => d.show())).includes(`24:FE${'FF'.repeat(31)}`));
    checkTrue('flip: framebuffer unchanged', d.getPixel(0, 0) === BLACK);

    // --- sleep / wake ---
    ({ conn, d, since } = await make(IL3820Full, { width: 16, height: 16 }));
    checkTrue('deep sleep', await since(() => d.sleep()) === '10:01');
    const resets = conn.resetCount;
    await d.show();
    checkTrue('show after sleep resets', conn.resetCount === resets + 1);
    await d.sleep();
    await d.wake();
    checkTrue('wake resets', conn.resetCount === resets + 2);

    // --- settings ---
    ({ conn, d, since } = await make(IL3820Full, { width: 16, height: 16 }));
    const cases = [
        ['gate scan', () => d.setGateScan(true, false, true), '01:0F0005 0F:0000'],
        ['gate scan start', () => d.setGateScan(false, false, false, 5), '01:0F0000 0F:0500'],
        ['VGH/VGL POR', () => d.setGateVoltage(22, -20), '03:EA'],
        ['VGH/VGL minimum', () => d.setGateVoltage(15, -15), '03:00'],
        ['VGH 21 / VGL -18', () => d.setGateVoltage(21, -18), '03:C6'],
        ['VGH/VGL clamp', () => d.setGateVoltage(30, -30), '03:EA'],
        ['VSH 15 V', () => d.setSourceVoltage(15), '04:0A'],
        ['VSH 10 V', () => d.setSourceVoltage(10), '04:00'],
        ['VSH 17 V', () => d.setSourceVoltage(17), '04:0E'],
        ['VSH clamps', () => d.setSourceVoltage(20), '04:0E'],
        ['VCOM raw', () => d.setVcom(0x55), '2C:55'],
        ['border', () => d.setBorder(0xC0), '3C:C0'],
        ['soft start', () => d.setSoftStart(0xCF, 0xCE, 0x8D), '0C:CFCE8D'],
        ['non-overlap 10', () => d.setNonOverlap(10), '0B:05'],
        ['non-overlap 4', () => d.setNonOverlap(4), '0B:02'],
        ['non-overlap clamps', () => d.setNonOverlap(40), '0B:0E'],
        ['frame timing', () => d.setFrameTiming(22, 8), '3A:16 3B:08'],
        ['initial update with bypass', () => d.setInitialUpdate(2, true, 1), '21:92'],
        ['initial update default', () => d.setInitialUpdate(1), '21:01'],
        ['raw command', () => d.sendCommand(0xFF), 'FF:'],
    ];
    for (const [label, fn, expected] of cases) checkTrue(label, await since(fn) === expected);

    // --- temperature / waveform ---
    const WHITE_FB = `4E:00 4F:0000 24:${'FF'.repeat(32)}`;
    checkTrue('setTemperature sends nothing', await since(async () => d.setTemperature(-25)) === '');
    checkTrue('temperature -25 C', await since(() => d.refresh()) === `1A:E700 22:FF 20: ${WHITE_FB}`);
    d.setTemperature(0.5);
    checkTrue('temperature 0.5 C', await since(() => d.refresh()) === `1A:0080 22:FF 20: ${WHITE_FB}`);
    d.setTemperature(25);
    d.useExternalSensor(true);
    checkTrue('external sensor: 0x1D instead of 0x1A', await since(() => d.refresh()) === `1D: 22:FF 20: ${WHITE_FB}`);
    d.useExternalSensor(false);
    d.setInitialDisplay(false);
    checkTrue('no initial display: 0xF7', await since(() => d.refresh()) === `1A:1900 22:F7 20: ${WHITE_FB}`);
    d.setInitialDisplay(true);
    checkTrue('lut length rejects', await rejects(() => d.writeLut(Buffer.alloc(70))));
    checkTrue('lut 30', await since(() => d.writeLut(Buffer.alloc(30))) === '32:' + '00'.repeat(30));
    checkTrue('user lut: three-step update', await since(() => d.refresh()) === `22:C0 20: 22:0C 20: 22:03 20: ${WHITE_FB}`);
    d.setInitialDisplay(false);
    checkTrue('user lut without initial display: 0x04', (await since(() => d.refresh())).includes('22:04'));
    d.setInitialDisplay(true);
    const w = await since(() => d.wake());
    checkTrue('wake sends the user waveform and update control again', w.includes('32:' + '00'.repeat(30)) && w.includes('21:01'));
    d.useOtpWaveform();
    checkTrue('useOtpWaveform returns to the OTP waveform', await since(() => d.refresh()) === `${OTP} ${WHITE_FB}`);

    // --- drawing ---
    ({ conn, d } = await make(IL3820Full, { width: 16, height: 16 }));
    d.clear(BLACK);
    checkTrue('clear black', d.getPixel(5, 5) === BLACK);
    d.clear();
    d.drawLine(0, 0, 7, 7);
    checkTrue('line', d.getPixel(3, 3) === BLACK && d.getPixel(3, 4) === WHITE);
    d.clear();
    d.drawRect(1, 1, 4, 4);
    checkTrue('outline rect', d.getPixel(1, 1) === BLACK && d.getPixel(2, 2) === WHITE);
    d.drawRect(1, 1, 4, 4, BLACK, true);
    checkTrue('filled rect', d.getPixel(2, 2) === BLACK);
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
