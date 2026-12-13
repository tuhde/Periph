'use strict';
// Unit test for the ST7735 driver and the MIPI DCS TFT base — mocked connection, no hardware.
const { DisplayConnectionMock } = require('../../packages/periph/src/connection/display_mock');
const { WireMode } = require('../../packages/periph/src/connection/display');
const S = require('../../packages/periph/src/chips/display/st7735');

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

async function offsets(panel = S.Panel.GREEN_128X160, options = {}) {
    const conn = new DisplayConnectionMock();
    const d = new S.ST7735Full(conn, { panel, ...options });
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
    let d = new S.ST7735Minimal(conn);
    await d.ready();
    let s = stream(conn);
    checkTrue('init head', s.startsWith('B0 R d120 01 d120 11 d120 3a:55 36:08 20 b1:012c2d b2:012c2d b3:012c2d012c2d '
        + 'b4:07 c0:a20284 c1:c5 c2:0a00 c3:8a2a c4:8aee c5:0e e0:'));
    checkTrue('init window', s.includes('13 2a:00020081 2b:000100a0 W2c D:'));
    checkTrue('init ends with display on and backlight', s.endsWith('E 29 B1'));
    checkTrue('init clears the panel', dataBytes(conn) === 128 * 160 * 2);
    checkTrue('default geometry', d.width === 128 && d.height === 160);
    conn = new DisplayConnectionMock();
    await new S.ST7735Minimal(conn, { rotation: 1, invert: true, bgr: false }).ready();
    s = stream(conn);
    checkTrue('rotation, RGB and inversion', s.includes('36:60') && s.includes(' 21 '));

    // --- presets and offsets ---
    checkTrue('green 128x160', eq(await offsets(),
        [[128, 160, 2, 1], [160, 128, 1, 2], [128, 160, 2, 1], [160, 128, 1, 2]]));
    checkTrue('red 128x160', eq((await offsets(S.Panel.RED_128X160))[0], [128, 160, 0, 0]));
    checkTrue('black 128x160', eq((await offsets(S.Panel.BLACK_128X160))[2], [128, 160, 0, 0]));
    checkTrue('green 128x128', eq(await offsets(S.Panel.GREEN_128X128),
        [[128, 128, 2, 1], [128, 128, 1, 2], [128, 128, 2, 3], [128, 128, 3, 2]]));
    checkTrue('mini 80x160', eq((await offsets(S.Panel.MINI_80X160))[0], [80, 160, 24, 0]));
    checkTrue('mini 80x160 ips', eq(await offsets(S.Panel.MINI_80X160_IPS),
        [[80, 160, 26, 1], [160, 80, 1, 26], [80, 160, 26, 1], [160, 80, 1, 26]]));
    checkTrue('custom size is centred', eq((await offsets(undefined, { width: 100, height: 100 }))[0], [100, 100, 16, 31]));
    checkTrue('explicit offsets', eq((await offsets(undefined, { xOffset: 0, yOffset: 0 }))[2], [128, 160, 4, 2]));
    for (const [panel, madctl, inv] of [['red_128x160', '36:08', '20'], ['black_128x160', '36:00', '20'],
                                        ['mini_80x160_ips', '36:08', '21'], ['mini_80x160', '36:00', '20']]) {
        const c = new DisplayConnectionMock();
        await new S.ST7735Minimal(c, { panel }).ready();
        checkTrue(`${panel} colour order and inversion`, stream(c).includes(`${madctl} ${inv}`));
    }
    for (const options of [{ width: 133 }, { height: 163 }, { width: 0 }, { xOffset: 5 }, { rotation: 4 }, { panel: 'blue' }]) {
        checkTrue(`${JSON.stringify(options)} rejected`, throws(() => new S.ST7735Minimal(new DisplayConnectionMock(), options)));
    }

    conn = new DisplayConnectionMock();
    d = new S.ST7735Full(conn);
    await d.ready();
    checkTrue('MADCTL values', await drawn(conn, async () => {
        await d.setRotation(2); await d.setColorOrder(false); await d.setRotation(3);
    }) === '36:c8 36:c0 36:a0');

    // --- drawing and clipping ---
    conn = new DisplayConnectionMock();
    d = new S.ST7735Full(conn, { panel: S.Panel.MINI_80X160_IPS });
    await d.ready();
    checkTrue('fillRect wire bytes', await drawn(conn, () => d.fillRect(1, 2, 3, 2, 0x1234))
        === '2a:001b001d 2b:00030004 W2c D:123412341234123412341234 E');
    checkTrue('fillRect clipped', (await drawn(conn, () => d.fillRect(-5, -5, 7, 7, 0))).startsWith('2a:001a001b 2b:00010002'));
    checkTrue('off screen sends nothing', await drawn(conn, async () => {
        await d.fillRect(80, 0, 5, 5, 0); await d.fillRect(0, 0, 0, 5, 0);
        await d.drawPixel(-1, 0, 1); await d.drawPixel(0, 160, 1);
    }) === '');
    checkTrue('color565', S.color565(255, 0, 0) === 0xF800 && S.color565(0, 255, 0) === 0x07E0
        && S.color565(0, 0, 255) === 0x001F && d.color565(255, 255, 255) === 0xFFFF);

    const bitmap = Buffer.from(Array.from({ length: 24 }, (_, i) => i));
    checkTrue('blit', await drawn(conn, () => d.blit(10, 20, 4, 3, bitmap))
        === `2a:00240027 2b:00150017 W2c D:${hex(bitmap)} E`);
    checkTrue('blit clipped rows', await drawn(conn, () => d.blit(78, -1, 4, 3, bitmap))
        === '2a:00680069 2b:00010002 W2c D:08090a0b D:10111213 E');
    checkTrue('blit clipped left', (await drawn(conn, () => d.blit(-2, 0, 4, 3, bitmap))).includes('D:04050607 D:0c0d0e0f D:14151617'));
    checkTrue('blit 16-bit values', (await drawn(conn, () => d.blit(0, 0, 2, 2, Uint16Array.from([0x0102, 0x0304, 0x0506, 0x0708]))))
        .includes('D:0102030405060708'));
    checkTrue('blit off screen', await drawn(conn, () => d.blit(200, 0, 4, 3, bitmap)) === '');
    checkTrue('blit short data rejected', await rejects(() => d.blit(0, 0, 4, 3, bitmap.subarray(0, 22))));

    // --- shapes ---
    checkTrue('hline', (await drawn(conn, () => d.drawHline(0, 0, 10, 0))).startsWith('2a:001a0023 2b:00010001'));
    checkTrue('vline', (await drawn(conn, () => d.drawVline(0, 0, 10, 0))).startsWith('2a:001a001a 2b:0001000a'));
    checkTrue('horizontal line is one window', (await drawn(conn, () => d.drawLine(9, 5, 0, 5, 1))).startsWith('2a:001a0023 2b:00060006 W2c D:'));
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
    }) === '2a:001b001c 2b:00020003 W2c D:00010002 D:00030004 E');
    for (const bad of [[-1, 0, 2, 2], [0, 0, 81, 1], [0, 159, 1, 2], [0, 0, 0, 1]]) {
        checkTrue(`beginPixels ${bad} rejected`, await rejects(() => d.beginPixels(...bad)));
    }

    // --- scroll and partial ---
    conn = new DisplayConnectionMock();
    d = new S.ST7735Full(conn);
    await d.ready();
    checkTrue('scroll area', await drawn(conn, () => d.setScrollArea(10, 30)) === '33:000b0078001f');
    checkTrue('scroll', await drawn(conn, () => d.scroll(5)) === '37:0010');
    checkTrue('scroll wraps', await drawn(conn, async () => { await d.scroll(125); await d.scroll(-1); }) === '37:0010 37:0082');
    checkTrue('scrollOff', await drawn(conn, () => d.scrollOff()) === '13 37:0000');
    checkTrue('partial', await drawn(conn, () => d.setPartialArea(0, 99)) === '30:00010064 12');
    checkTrue('partialOff', await drawn(conn, () => d.partialOff()) === '13');
    checkTrue('bad areas rejected', await rejects(() => d.setScrollArea(100, 60))
        && await rejects(() => d.setPartialArea(0, 160)) && await rejects(() => d.setPartialArea(5, 4)));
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
    checkTrue('sleep', await drawn(conn, () => d.sleep()) === 'B0 28 10 d120');
    checkTrue('wake', await drawn(conn, () => d.wake()) === '11 d120 29 B1');
    checkTrue('display off/on', await drawn(conn, async () => { await d.displayOff(); await d.displayOn(); }) === '28 29');
    checkTrue('raw command', await drawn(conn, () => d.sendCommand(0xAB, [1, 2])) === 'ab:0102');
    checkTrue('readId needs half duplex', await rejects(() => d.readId()));
    const rconn = new DisplayConnectionMock({ wireMode: WireMode.HALF_DUPLEX_PIN });
    const rd = new S.ST7735Full(rconn);
    await rd.ready();
    rconn.queueRead([0x7C, 0x89, 0xF0]);
    checkTrue('readId', eq(await rd.readId(), [0x7C, 0x89, 0xF0]));

    // --- ST7735 settings ---
    checkTrue('frame rate', await drawn(conn, async () => { await d.setFrameRate(1); await d.setFrameRate(15, 1, 63); })
        === 'b1:012c2d b1:0f013f');
    checkTrue('inversion control', await drawn(conn, async () => {
        await d.setInversionControl(true, true, true); await d.setInversionControl(false, true, false);
    }) === 'b4:07 b4:02');
    checkTrue('power control', await drawn(conn, () => d.setPowerControl(5, 2, 2)) === 'c0:a20284');
    checkTrue('gate voltage', await drawn(conn, () => d.setGateVoltage(3, 1, 1)) === 'c1:c5');
    checkTrue('vcom', await drawn(conn, () => d.setVcom(14)) === 'c5:0e');
    const table = Array.from({ length: 16 }, (_, i) => i);
    checkTrue('gamma table', await drawn(conn, () => d.setGammaTable(table, table))
        === 'e0:000102030405060708090a0b0c0d0e0f e1:000102030405060708090a0b0c0d0e0f');
    from = conn.events.length;
    const bad = [() => d.setFrameRate(16), () => d.setFrameRate(1, 0, 1), () => d.setFrameRate(1, 1, 64),
        () => d.setPowerControl(8, 0, 0), () => d.setPowerControl(0, 32, 0), () => d.setGateVoltage(0, 0, 3),
        () => d.setGateVoltage(0, 4, 0), () => d.setVcom(64), () => d.setGammaTable(table.slice(1), table)];
    let allRejected = true;
    for (const fn of bad) allRejected = (await rejects(fn)) && allRejected;
    checkTrue('out of range rejected', allRejected);
    checkTrue('rejected calls send nothing', conn.events.length === from);

    console.log(`${passed} passed, ${failed} failed`);
    process.exit(failed ? 1 : 0);
}

main();
