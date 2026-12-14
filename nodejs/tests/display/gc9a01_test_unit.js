'use strict';
// Unit test for the GC9A01 driver and the MIPI DCS TFT base — mocked connection, no hardware.
const { DisplayConnectionMock } = require('../../packages/periph/src/connection/display_mock');
const { WireMode } = require('../../packages/periph/src/connection/display');
const S = require('../../packages/periph/src/chips/display/gc9a01');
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
    let d = new S.GC9A01Minimal(conn);
    await d.ready();
    let s = stream(conn);
    checkTrue('init sequence', s.startsWith('B0 R d120 01 d150 11 d120 3a:55 36:48 21 '
        + 'ef eb:14 fe ef eb:14 84:40 85:ff 86:ff 87:ff 88:0a 89:21 8a:00 8b:80 8c:01 8d:01 8e:ff 8f:ff b6:0000 90:08080808 bd:06 bc:00 ff:600104 c3:13 c4:13 c9:22 be:11 e1:100e df:210c02 f0:45090808262a f1:43707236376f f2:45090808262a f3:43707236376f ed:1b0b ae:77 cd:63 e8:34 62:180d71ed7070180f71ef7070 63:181171f17070181371f37070 64:2829f101f10007 66:3c00cd67454510000000 67:003c0000000154103298 74:10858000004e00 98:3e07 '
        + '13 2a:000000ef 2b:000000ef W2c D:'));
    checkTrue('init ends with display on and backlight', s.endsWith('E 29 B1'));
    checkTrue('init clears the panel', dataBytes(conn) === 240 * 240 * 2);
    checkTrue('default geometry', d.width === 240 && d.height === 240);

    // --- mirrorX in the base ---
    checkTrue('MADCTL default (mirrored, BGR)', await madctl((c) => new S.GC9A01Full(c)) === '36:48 36:28 36:88 36:e8');
    checkTrue('MADCTL not mirrored', await madctl((c) => new S.GC9A01Full(c, { mirrorX: false, bgr: false }))
        === '36:00 36:60 36:c0 36:a0');
    checkTrue('MADCTL mirrored, RGB', await madctl((c) => new S.GC9A01Full(c, { bgr: false })) === '36:40 36:20 36:80 36:e0');
    checkTrue('ST7789 MADCTL unchanged', await madctl((c) => new ST7789Full(c)) === '36:00 36:60 36:c0 36:a0');
    checkTrue('mirrorX needs a centred panel', throws(() => new MipiTftMinimal(new DisplayConnectionMock(),
        { width: 128, height: 160, xOffset: 2, yOffset: 1, mirrorX: true })));

    conn = new DisplayConnectionMock();
    await new S.GC9A01Minimal(conn, { rotation: 1, mirrorX: false, invert: false, bgr: false }).ready();
    s = stream(conn);
    checkTrue('rotation and inversion', s.includes('36:60') && s.includes(' 20 '));
    checkTrue('rotation 4 rejected', throws(() => new S.GC9A01Minimal(new DisplayConnectionMock(), { rotation: 4 })));

    // --- drawing and generic operations used by this chip ---
    conn = new DisplayConnectionMock();
    d = new S.GC9A01Full(conn);
    await d.ready();
    checkTrue('fillRect wire bytes', await drawn(conn, () => d.fillRect(1, 2, 3, 2, 0x1234))
        === '2a:00010003 2b:00020003 W2c D:123412341234123412341234 E');
    checkTrue('landscape window', (await drawn(conn, async () => {
        await d.setRotation(1); await d.fillRect(239, 239, 5, 5, 0); await d.setRotation(0);
    })).includes('2a:00ef00ef 2b:00ef00ef'));
    checkTrue('sleep waits 120 ms', await drawn(conn, () => d.sleep()) === 'B0 28 10 d120');
    checkTrue('wake', await drawn(conn, () => d.wake()) === '11 d120 29 B1');
    checkTrue('scroll area', await drawn(conn, () => d.setScrollArea(10, 30)) === '33:000a00c8001e');

    const rconn = new DisplayConnectionMock({ wireMode: WireMode.HALF_DUPLEX_PIN });
    const rd = new S.GC9A01Full(rconn);
    await rd.ready();
    rconn.queueRead([0x00, 0x9A, 0x01]);
    checkTrue('readId', eq(await rd.readId(), [0x00, 0x9A, 0x01]));

    // --- GC9A01 settings ---
    checkTrue('brightness', await drawn(conn, () => d.setBrightness(200)) === '51:c8 53:24');
    checkTrue('dot inversion', await drawn(conn, async () => {
        for (const dots of [0, 1, 2, 4, 8]) await d.setDotInversion(dots);
    }) === 'e8:04 e8:14 e8:24 e8:34 e8:44');
    checkTrue('power control', await drawn(conn, () => d.setPowerControl(19, 18, 34)) === 'c3:13 c4:12 c9:22');
    const pos = Array.from({ length: 12 }, (_, i) => i);
    const neg = Array.from({ length: 12 }, (_, i) => 20 + i);
    checkTrue('gamma table', await drawn(conn, () => d.setGammaTable(pos, neg))
        === 'f2:000102030405 f3:060708090a0b f0:141516171819 f1:1a1b1c1d1e1f');
    const from = conn.events.length;
    const bad = [() => d.setGammaCurve(1), () => d.setBrightness(256), () => d.setDotInversion(3),
        () => d.setPowerControl(128, 0, 0), () => d.setPowerControl(0, -1, 0), () => d.setPowerControl(0, 0, 64),
        () => d.setGammaTable(pos.slice(1), neg), () => d.setGammaTable(pos, [...neg, 0])];
    let allRejected = true;
    for (const fn of bad) allRejected = (await rejects(fn)) && allRejected;
    checkTrue('unsupported and out of range rejected', allRejected);
    checkTrue('rejected calls send nothing', conn.events.length === from);

    console.log(`${passed} passed, ${failed} failed`);
    process.exit(failed ? 1 : 0);
}

main();
