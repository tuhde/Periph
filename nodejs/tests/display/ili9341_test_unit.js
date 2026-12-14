'use strict';
// Unit test for the ILI9341 driver and the MIPI DCS TFT base — mocked connection, no hardware.
const { DisplayConnectionMock } = require('../../packages/periph/src/connection/display_mock');
const { WireMode } = require('../../packages/periph/src/connection/display');
const S = require('../../packages/periph/src/chips/display/ili9341');
const { ST7789Full } = require('../../packages/periph/src/chips/display/st7789');
const { MipiTftMinimal } = require('../../packages/periph/src/chips/display/mipi_dcs_tft');

let passed = 0;
let failed = 0;
function checkTrue(label, condition) {
    if (condition) { console.log('PASS', label); passed++; }
    else { console.log('FAIL', label); failed++; }
}
const eq = (a, b) => JSON.stringify(a) === JSON.stringify(b);
const hex = (b) => Buffer.from(b).toString('hex');

// Events as compact strings: "CC" / "CC:params", "W2c", "D:hex" (length above 40 bytes), "E", "R", "d<ms>", "B0"/"B1".
function stream(conn, start = 0) {
    return conn.events.slice(start).map((e) => {
        switch (e.type) {
            case 'command': return e.cmd.toString(16).padStart(2, '0') + (e.data.length ? ':' + hex(e.data) : '');
            case 'beginWrite': return 'W' + e.cmd.toString(16);
            case 'data': return 'D:' + (e.data.length > 40 ? `[${e.data.length}]` : hex(e.data));
            case 'endWrite': return 'E';
            case 'reset': return 'R';
            case 'delay': return 'd' + e.ms;
            case 'backlight': return e.on ? 'B1' : 'B0';
            default: return '?';
        }
    }).join(' ');
}
const dataBytes = (conn, start = 0) => conn.events.slice(start)
    .filter((e) => e.type === 'data').reduce((n, e) => n + e.data.length, 0);

async function drawn(conn, fn) {
    const from = conn.events.length;
    await fn();
    return stream(conn, from);
}

async function rejects(fn) {
    try { await fn(); } catch (e) { return e instanceof RangeError || e.message.includes('SIMPLEX'); }
    return false;
}

function throws(fn) {
    try { fn(); } catch (e) { return e instanceof RangeError; }
    return false;
}

async function madctl(make) {
    const conn = new DisplayConnectionMock();
    const d = make(conn);
    await d.ready();
    return drawn(conn, async () => { for (let r = 0; r < 4; r++) await d.setRotation(r); });
}

async function main() {
    // --- initialisation ---
    let conn = new DisplayConnectionMock();
    let d = new S.ILI9341Minimal(conn);
    await d.ready();
    let s = stream(conn);
    checkTrue('init sequence', s.startsWith('B0 R d120 01 d120 11 d120 3a:55 36:48 20 '
        + 'cf:00c130 ed:64031281 e8:850078 cb:392c003402 f7:20 ea:0000 c0:23 c1:10 c5:3e28 c7:86 b1:0018 '
        + 'b6:088227 f2:00 26:01 e0:0f312b0c0e084ef1370710030e0900 e1:000e1403110731c148080f0c31360f '
        + '13 2a:000000ef 2b:0000013f W2c D:'));
    checkTrue('init ends with display on and backlight', s.endsWith('E 29 B1'));
    checkTrue('init clears the panel', dataBytes(conn) === 240 * 320 * 2);
    checkTrue('default geometry', d.width === 240 && d.height === 320);

    // --- mirrorX in the base ---
    checkTrue('MADCTL default (mirrored, BGR)', await madctl((c) => new S.ILI9341Full(c)) === '36:48 36:28 36:88 36:e8');
    checkTrue('MADCTL not mirrored', await madctl((c) => new S.ILI9341Full(c, { mirrorX: false, bgr: false }))
        === '36:00 36:60 36:c0 36:a0');
    checkTrue('MADCTL mirrored, RGB', await madctl((c) => new S.ILI9341Full(c, { bgr: false })) === '36:40 36:20 36:80 36:e0');
    checkTrue('ST7789 MADCTL unchanged', await madctl((c) => new ST7789Full(c)) === '36:00 36:60 36:c0 36:a0');
    checkTrue('mirrorX needs a centred panel', throws(() => new MipiTftMinimal(new DisplayConnectionMock(),
        { width: 128, height: 160, xOffset: 2, yOffset: 1, mirrorX: true })));

    conn = new DisplayConnectionMock();
    await new S.ILI9341Minimal(conn, { rotation: 1, mirrorX: false, invert: true, bgr: false }).ready();
    s = stream(conn);
    checkTrue('rotation and inversion', s.includes('36:60') && s.includes(' 21 '));
    checkTrue('rotation 4 rejected', throws(() => new S.ILI9341Minimal(new DisplayConnectionMock(), { rotation: 4 })));

    // --- drawing and generic operations used by this chip ---
    conn = new DisplayConnectionMock();
    d = new S.ILI9341Full(conn);
    await d.ready();
    checkTrue('fillRect wire bytes', await drawn(conn, () => d.fillRect(1, 2, 3, 2, 0x1234))
        === '2a:00010003 2b:00020003 W2c D:123412341234123412341234 E');
    checkTrue('landscape window', (await drawn(conn, async () => {
        await d.setRotation(1); await d.fillRect(319, 239, 5, 5, 0); await d.setRotation(0);
    })).includes('2a:013f013f 2b:00ef00ef'));
    checkTrue('sleep waits 120 ms', await drawn(conn, () => d.sleep()) === 'B0 28 10 d120');
    checkTrue('wake', await drawn(conn, () => d.wake()) === '11 d120 29 B1');
    checkTrue('scroll area', await drawn(conn, () => d.setScrollArea(10, 30)) === '33:000a0118001e');

    const rconn = new DisplayConnectionMock({ wireMode: WireMode.HALF_DUPLEX_PIN });
    const rd = new S.ILI9341Full(rconn);
    await rd.ready();
    rconn.queueRead([0x00, 0x93, 0x41]);
    checkTrue('readId', eq(await rd.readId(), [0x00, 0x93, 0x41]));

    // --- ILI9341 settings ---
    checkTrue('brightness', await drawn(conn, () => d.setBrightness(200)) === '51:c8 53:24');
    checkTrue('content adaptive', await drawn(conn, () => d.setContentAdaptive(2)) === '55:02');
    checkTrue('frame rate', await drawn(conn, async () => { await d.setFrameRate(24); await d.setFrameRate(31, 3); })
        === 'b1:0018 b1:031f');
    checkTrue('inversion control', await drawn(conn, async () => {
        await d.setInversionControl(true, false, false); await d.setInversionControl(false, true, true);
    }) === 'b4:04 b4:03');
    checkTrue('power control', await drawn(conn, () => d.setPowerControl(35, 2)) === 'c0:23 c1:12');
    checkTrue('vcom', await drawn(conn, () => d.setVcom(62, 40)) === 'c5:3e28');
    checkTrue('vcom offset', await drawn(conn, async () => { await d.setVcomOffset(-58); await d.setVcomOffset(63); })
        === 'c7:86 c7:ff');
    const table = Array.from({ length: 15 }, (_, i) => i);
    checkTrue('gamma table', await drawn(conn, () => d.setGammaTable(table, table))
        === 'e0:000102030405060708090a0b0c0d0e e1:000102030405060708090a0b0c0d0e');
    const from = conn.events.length;
    const bad = [() => d.setBrightness(256), () => d.setContentAdaptive(4), () => d.setFrameRate(15),
        () => d.setFrameRate(32), () => d.setFrameRate(24, 4), () => d.setPowerControl(2, 0),
        () => d.setPowerControl(35, 4), () => d.setVcom(128, 0), () => d.setVcom(0, 101),
        () => d.setVcomOffset(64), () => d.setVcomOffset(-64), () => d.setGammaTable(table.slice(1), table)];
    let allRejected = true;
    for (const fn of bad) allRejected = (await rejects(fn)) && allRejected;
    checkTrue('out of range rejected', allRejected);
    checkTrue('rejected calls send nothing', conn.events.length === from);

    console.log(`${passed} passed, ${failed} failed`);
    process.exit(failed ? 1 : 0);
}

main();
