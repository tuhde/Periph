'use strict';
// Unit test for the ILI9488 driver and the MIPI DCS TFT base — mocked connection, no hardware.
const { DisplayConnectionMock } = require('../../packages/periph/src/connection/display_mock');
const { WireMode } = require('../../packages/periph/src/connection/display');
const S = require('../../packages/periph/src/chips/display/ili9488');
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
    let d = new S.ILI9488Minimal(conn);
    await d.ready();
    let s = stream(conn);
    checkTrue('init sequence', s.startsWith('B0 R d120 01 d120 11 d120 3a:66 36:48 20 '
        + 'e0:00030908160a3f784c090a08161a0f e1:001619030f05324546040e0d35370f '
        + 'c0:1715 c1:41 c5:001280 b0:00 b1:a0 b4:02 b6:02023b b7:c6 f7:a9512c82 '
        + '13 2a:0000013f 2b:000001df W2c D:'));
    checkTrue('init ends with display on and backlight', s.endsWith('E 29 B1'));
    checkTrue('init clears the panel', dataBytes(conn) === 320 * 480 * 3);
    checkTrue('default geometry', d.width === 320 && d.height === 480);

    // --- mirrorX in the base ---
    checkTrue('MADCTL default (mirrored, BGR)', await madctl((c) => new S.ILI9488Full(c)) === '36:48 36:28 36:88 36:e8');
    checkTrue('MADCTL not mirrored', await madctl((c) => new S.ILI9488Full(c, { mirrorX: false, bgr: false }))
        === '36:00 36:60 36:c0 36:a0');
    checkTrue('MADCTL mirrored, RGB', await madctl((c) => new S.ILI9488Full(c, { bgr: false })) === '36:40 36:20 36:80 36:e0');
    checkTrue('ST7789 MADCTL unchanged', await madctl((c) => new ST7789Full(c)) === '36:00 36:60 36:c0 36:a0');
    checkTrue('mirrorX needs a centred panel', throws(() => new MipiTftMinimal(new DisplayConnectionMock(),
        { width: 128, height: 160, xOffset: 2, yOffset: 1, mirrorX: true })));

    conn = new DisplayConnectionMock();
    await new S.ILI9488Minimal(conn, { rotation: 1, mirrorX: false, invert: true, bgr: false }).ready();
    s = stream(conn);
    checkTrue('rotation and inversion', s.includes('36:60') && s.includes(' 21 '));
    checkTrue('rotation 4 rejected', throws(() => new S.ILI9488Minimal(new DisplayConnectionMock(), { rotation: 4 })));

    // --- drawing and generic operations used by this chip ---
    conn = new DisplayConnectionMock();
    d = new S.ILI9488Full(conn);
    await d.ready();
    // Full-scale RGB565 channels become FC on the wire (6 bits, top bit replicated).
    checkTrue('fillRect wire bytes', await drawn(conn, () => d.fillRect(1, 2, 2, 1, 0xF800))
        === '2a:00010002 2b:00020002 W2c D:fc0000fc0000 E');
    // A 3 x 2 bitmap clipped on the left: columns 1 and 2 of each row, cut in source units.
    const words = Uint16Array.of(0xF800, 0x07E0, 0x001F, 0x001F, 0xF800, 0x07E0);
    const bytes = Buffer.alloc(12);
    words.forEach((v, i) => bytes.writeUInt16BE(v, 2 * i));
    const clipped = '2a:00000001 2b:00000001 W2c D:00fc000000fc D:fc000000fc00 E';
    checkTrue('blit clipped, bytes', await drawn(conn, () => d.blit(-1, 0, 3, 2, bytes)) === clipped);
    checkTrue('blit clipped, 16-bit', await drawn(conn, () => d.blit(-1, 0, 3, 2, words)) === clipped);
    await d.beginPixels(0, 0, 3, 1);
    checkTrue('write_pixels, bytes', await drawn(conn, () => d.writePixels(bytes.subarray(0, 6)))
        === 'D:fc000000fc000000fc');
    checkTrue('write_pixels, 16-bit', await drawn(conn, () => d.writePixels(words.subarray(0, 3)))
        === 'D:fc000000fc000000fc');
    await d.endPixels();
    checkTrue('landscape window', (await drawn(conn, async () => {
        await d.setRotation(1); await d.fillRect(479, 319, 5, 5, 0); await d.setRotation(0);
    })).includes('2a:01df01df 2b:013f013f'));
    checkTrue('sleep waits 120 ms', await drawn(conn, () => d.sleep()) === 'B0 28 10 d120');
    checkTrue('wake', await drawn(conn, () => d.wake()) === '11 d120 29 B1');
    checkTrue('scroll area', await drawn(conn, () => d.setScrollArea(10, 30)) === '33:000a01b8001e');

    const rconn = new DisplayConnectionMock({ wireMode: WireMode.HALF_DUPLEX_PIN });
    const rd = new S.ILI9488Full(rconn);
    await rd.ready();
    rconn.queueRead([0x01, 0x02, 0x03]);
    checkTrue('readId', eq(await rd.readId(), [0x01, 0x02, 0x03]));

    // --- ILI9488 settings ---
    checkTrue('brightness', await drawn(conn, () => d.setBrightness(200)) === '51:c8 53:24');
    checkTrue('content adaptive', await drawn(conn, () => d.setContentAdaptive(2)) === '55:02');
    checkTrue('frame rate default', await drawn(conn, () => d.setFrameRate()) === 'b1:a011');
    checkTrue('frame rate', await drawn(conn, () => d.setFrameRate(15, 3, 31)) === 'b1:f31f');
    checkTrue('dot inversion', await drawn(conn, () => d.setDotInversion(2)) === 'b4:02');
    checkTrue('power control', await drawn(conn, () => d.setPowerControl(31, 1, 7)) === 'c0:1f01 c1:47');
    checkTrue('vcom', await drawn(conn, () => d.setVcom(128)) === 'c5:008080');
    const table = Array.from({ length: 15 }, (_, i) => i);
    checkTrue('gamma table', await drawn(conn, () => d.setGammaTable(table, table))
        === 'e0:000102030405060708090a0b0c0d0e e1:000102030405060708090a0b0c0d0e');
    const from = conn.events.length;
    const bad = [() => d.setGammaCurve(1), () => d.setBrightness(256), () => d.setContentAdaptive(4),
        () => d.setFrameRate(16), () => d.setFrameRate(10, 4), () => d.setFrameRate(10, 0, 15),
        () => d.setFrameRate(10, 0, 32), () => d.setDotInversion(3), () => d.setPowerControl(0, 1, 0),
        () => d.setPowerControl(1, 32, 0), () => d.setPowerControl(1, 1, 2), () => d.setVcom(129),
        () => d.setGammaTable(table.slice(1), table)];
    let allRejected = true;
    for (const fn of bad) allRejected = (await rejects(fn)) && allRejected;
    checkTrue('out of range rejected', allRejected);
    checkTrue('rejected calls send nothing', conn.events.length === from);

    console.log(`${passed} passed, ${failed} failed`);
    process.exit(failed ? 1 : 0);
}

main();
