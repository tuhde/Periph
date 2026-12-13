'use strict';
// Unit test for the ST7789 driver and the MIPI DCS TFT base — mocked connection, no hardware.
const { DisplayConnectionMock } = require('../../packages/periph/src/connection/display_mock');
const { WireMode } = require('../../packages/periph/src/connection/display');
const S = require('../../packages/periph/src/chips/display/st7789');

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

async function offsets(width, height, options = {}) {
    const conn = new DisplayConnectionMock();
    const d = new S.ST7789Full(conn, { width, height, ...options });
    const out = [];
    for (let r = 0; r < 4; r++) {
        await d.setRotation(r);
        const from = conn.events.length;
        await d.drawPixel(0, 0, 0);
        const [col, row] = conn.events.slice(from, from + 2).map((e) => e.data.readUInt16BE(0));
        out.push([d.width, d.height, col, row]);
    }
    return out;
}

async function main() {
    // --- initialisation ---
    let conn = new DisplayConnectionMock();
    let d = new S.ST7789Minimal(conn);
    await d.ready();
    let s = stream(conn);
    checkTrue('init head', s.startsWith('B0 R d120 01 d120 11 d120 3a:55 36:00 21 13 2a:000000ef 2b:0000013f W2c D:'));
    checkTrue('init ends with display on and backlight', s.endsWith('E 29 B1'));
    checkTrue('init clears the panel', dataBytes(conn) === 240 * 320 * 2);
    checkTrue('default geometry', d.width === 240 && d.height === 320);
    conn = new DisplayConnectionMock();
    await new S.ST7789Minimal(conn, { rotation: 1, invert: false, bgr: true }).ready();
    s = stream(conn);
    checkTrue('rotation, BGR and no inversion', s.includes('36:68') && s.includes(' 20 '));

    // --- offsets ---
    checkTrue('offsets 135 x 240', eq(await offsets(135, 240),
        [[135, 240, 52, 40], [240, 135, 40, 53], [135, 240, 53, 40], [240, 135, 40, 52]]));
    checkTrue('offsets 240 x 240', eq(await offsets(240, 240),
        [[240, 240, 0, 0], [240, 240, 0, 0], [240, 240, 0, 80], [240, 240, 80, 0]]));
    checkTrue('offsets 240 x 280', eq((await offsets(240, 280))[0], [240, 280, 0, 20]));
    checkTrue('offsets 170 x 320', eq((await offsets(170, 320))[0], [170, 320, 35, 0]));
    checkTrue('offsets 172 x 320', eq((await offsets(172, 320))[0], [172, 320, 34, 0]));
    checkTrue('explicit offsets', eq((await offsets(128, 160, { xOffset: 2, yOffset: 1 }))[2], [128, 160, 110, 159]));
    for (const options of [{ width: 241 }, { height: 321 }, { width: 0 }, { xOffset: 1 }, { rotation: 4 }]) {
        checkTrue(`${JSON.stringify(options)} rejected`, throws(() => new S.ST7789Minimal(new DisplayConnectionMock(), options)));
    }

    conn = new DisplayConnectionMock();
    d = new S.ST7789Full(conn);
    await d.ready();
    checkTrue('MADCTL values', await drawn(conn, async () => {
        await d.setRotation(2); await d.setColorOrder(true); await d.setRotation(3);
    }) === '36:c0 36:c8 36:a8');

    // --- drawing and clipping ---
    conn = new DisplayConnectionMock();
    d = new S.ST7789Full(conn, { width: 135, height: 240 });
    await d.ready();
    checkTrue('fillRect wire bytes', await drawn(conn, () => d.fillRect(1, 2, 3, 2, 0x1234))
        === '2a:00350037 2b:002a002b W2c D:123412341234123412341234 E');
    checkTrue('fillRect clipped', (await drawn(conn, () => d.fillRect(-5, -5, 7, 7, 0))).startsWith('2a:00340035 2b:00280029'));
    checkTrue('off screen sends nothing', await drawn(conn, async () => {
        await d.fillRect(135, 0, 5, 5, 0); await d.fillRect(0, 0, 0, 5, 0);
        await d.drawPixel(-1, 0, 1); await d.drawPixel(0, 240, 1);
    }) === '');
    checkTrue('color565', S.color565(255, 0, 0) === 0xF800 && S.color565(0, 255, 0) === 0x07E0
        && S.color565(0, 0, 255) === 0x001F && d.color565(255, 255, 255) === 0xFFFF);

    const bitmap = Buffer.from(Array.from({ length: 24 }, (_, i) => i));
    checkTrue('blit', await drawn(conn, () => d.blit(10, 20, 4, 3, bitmap))
        === `2a:003e0041 2b:003c003e W2c D:${hex(bitmap)} E`);
    checkTrue('blit clipped rows', await drawn(conn, () => d.blit(133, -1, 4, 3, bitmap))
        === '2a:00b900ba 2b:00280029 W2c D:08090a0b D:10111213 E');
    checkTrue('blit clipped left', (await drawn(conn, () => d.blit(-2, 0, 4, 3, bitmap))).includes('D:04050607 D:0c0d0e0f D:14151617'));
    checkTrue('blit 16-bit values', (await drawn(conn, () => d.blit(0, 0, 2, 2, Uint16Array.from([0x0102, 0x0304, 0x0506, 0x0708]))))
        .includes('D:0102030405060708'));
    checkTrue('blit off screen', await drawn(conn, () => d.blit(200, 0, 4, 3, bitmap)) === '');
    checkTrue('blit short data rejected', await rejects(() => d.blit(0, 0, 4, 3, bitmap.subarray(0, 22))));

    // --- shapes ---
    checkTrue('hline', (await drawn(conn, () => d.drawHline(0, 0, 10, 0))).startsWith('2a:0034003d 2b:00280028'));
    checkTrue('vline', (await drawn(conn, () => d.drawVline(0, 0, 10, 0))).startsWith('2a:00340034 2b:00280031'));
    checkTrue('horizontal line is one window', (await drawn(conn, () => d.drawLine(9, 5, 0, 5, 1))).startsWith('2a:0034003d 2b:002d002d W2c D:'));
    let from = conn.events.length;
    await d.drawLine(3, 0, 3, 9, 1);
    checkTrue('vertical line is one window', conn.events.length - from === 5);
    from = conn.events.length;
    await d.drawLine(0, 0, 3, 3, 1);
    checkTrue('diagonal pixels', conn.events.length - from === 20 && dataBytes(conn, from) === 8);
    from = conn.events.length;
    await d.drawLine(0, 0, 5, 1, 1);
    checkTrue('shallow line runs', conn.events.length - from === 10 && dataBytes(conn, from) === 12);
    from = conn.events.length;
    await d.drawRect(0, 0, 4, 3, 1);
    checkTrue('rect outline', dataBytes(conn, from) === 20);
    from = conn.events.length;
    await d.drawRect(0, 0, 4, 3, 1, true);
    checkTrue('rect filled', dataBytes(conn, from) === 24);

    // --- pixel streaming ---
    checkTrue('begin/write/end', await drawn(conn, async () => {
        await d.beginPixels(1, 1, 2, 2);
        await d.writePixels(Buffer.from([0, 1, 0, 2]));
        await d.writePixels(Uint16Array.from([3, 4]));
        await d.endPixels();
    }) === '2a:00350036 2b:0029002a W2c D:00010002 D:00030004 E');
    for (const bad of [[-1, 0, 2, 2], [0, 0, 136, 1], [0, 239, 1, 2], [0, 0, 0, 1]]) {
        checkTrue(`beginPixels ${bad} rejected`, await rejects(() => d.beginPixels(...bad)));
    }

    // --- scroll and partial ---
    conn = new DisplayConnectionMock();
    d = new S.ST7789Full(conn, { width: 240, height: 280 });
    await d.ready();
    checkTrue('scroll area', await drawn(conn, () => d.setScrollArea(10, 30)) === '33:001e00f00032');
    checkTrue('scroll', await drawn(conn, () => d.scroll(5)) === '37:0023');
    checkTrue('scroll wraps', await drawn(conn, async () => { await d.scroll(245); await d.scroll(-1); }) === '37:0023 37:010d');
    checkTrue('scrollOff', await drawn(conn, () => d.scrollOff()) === '13 37:0000');
    checkTrue('partial', await drawn(conn, () => d.setPartialArea(0, 99)) === '30:00140077 12');
    checkTrue('partialOff', await drawn(conn, () => d.partialOff()) === '13');
    checkTrue('bad areas rejected', await rejects(() => d.setScrollArea(200, 80))
        && await rejects(() => d.setPartialArea(0, 280)) && await rejects(() => d.setPartialArea(5, 4)));
    await d.setRotation(1);
    checkTrue('scroll and partial need rotation 0', await rejects(() => d.setScrollArea())
        && await rejects(() => d.scroll(1)) && await rejects(() => d.setPartialArea(0, 1)));
    await d.setRotation(0);

    // --- other operations ---
    checkTrue('inversion', await drawn(conn, async () => { await d.setInversion(false); await d.setInversion(true); }) === '20 21');
    checkTrue('idle', await drawn(conn, async () => { await d.setIdle(true); await d.setIdle(false); }) === '39 38');
    checkTrue('tearing', await drawn(conn, async () => {
        await d.setTearing(true); await d.setTearing(true, true); await d.setTearing(false);
    }) === '35:00 35:01 34');
    checkTrue('gamma curve', await drawn(conn, async () => { await d.setGammaCurve(1); await d.setGammaCurve(4); }) === '26:01 26:08'
        && await rejects(() => d.setGammaCurve(0)) && await rejects(() => d.setGammaCurve(5)));
    checkTrue('sleep', await drawn(conn, () => d.sleep()) === 'B0 28 10 d5');
    checkTrue('wake', await drawn(conn, () => d.wake()) === '11 d120 29 B1');
    checkTrue('display off/on', await drawn(conn, async () => { await d.displayOff(); await d.displayOn(); }) === '28 29');
    checkTrue('raw command', await drawn(conn, () => d.sendCommand(0xAB, [1, 2])) === 'ab:0102');
    checkTrue('readId needs half duplex', await rejects(() => d.readId()));
    const rconn = new DisplayConnectionMock({ wireMode: WireMode.HALF_DUPLEX_PIN });
    const rd = new S.ST7789Full(rconn);
    await rd.ready();
    rconn.queueRead([0x85, 0x85, 0x52]);
    checkTrue('readId', eq(await rd.readId(), [0x85, 0x85, 0x52]));

    // --- ST7789 settings ---
    checkTrue('brightness', await drawn(conn, () => d.setBrightness(200)) === '51:c8 53:24');
    checkTrue('content adaptive', await drawn(conn, async () => {
        await d.setContentAdaptive(2); await d.setContentAdaptive(3, 3); await d.setContentAdaptive(0, 0);
    }) === '55:02 55:b3 55:80');
    checkTrue('frame rate', await drawn(conn, async () => { await d.setFrameRate(15); await d.setFrameRate(31, true); }) === 'c6:0f c6:ff');
    checkTrue('porch', await drawn(conn, () => d.setPorch(12, 13)) === 'b2:0c0d003333');
    checkTrue('gate voltage', await drawn(conn, () => d.setGateVoltage(3, 5)) === 'b7:35');
    checkTrue('vcom', await drawn(conn, () => d.setVcom(32)) === 'bb:20');
    checkTrue('vrh', await drawn(conn, () => d.setVrh(11)) === 'c2:01ff c3:0b');
    checkTrue('vdv', await drawn(conn, () => d.setVdv(32)) === 'c2:01ff c4:20');
    checkTrue('power control', await drawn(conn, () => d.setPowerControl(2, 2, 1)) === 'd0:a4a1');
    const table = Array.from({ length: 14 }, (_, i) => i);
    checkTrue('gamma table', await drawn(conn, () => d.setGammaTable(table, table))
        === 'e0:000102030405060708090a0b0c0d e1:000102030405060708090a0b0c0d');
    from = conn.events.length;
    const bad = [() => d.setBrightness(256), () => d.setContentAdaptive(4), () => d.setContentAdaptive(1, 2),
        () => d.setFrameRate(32), () => d.setPorch(0, 1), () => d.setPorch(1, 128), () => d.setGateVoltage(8, 0),
        () => d.setVcom(64), () => d.setVrh(40), () => d.setVdv(-1), () => d.setPowerControl(3, 0, 0),
        () => d.setGammaTable(table.slice(1), table)];
    let allRejected = true;
    for (const fn of bad) allRejected = (await rejects(fn)) && allRejected;
    checkTrue('out of range rejected', allRejected);
    checkTrue('rejected calls send nothing', conn.events.length === from);

    console.log(`${passed} passed, ${failed} failed`);
    process.exit(failed ? 1 : 0);
}

main();
