'use strict';
// Unit test for the SSD1351 driver — mocked display connection, no hardware.
const { DisplayConnectionMock } = require('../../packages/periph/src/connection/display_mock');
const S = require('../../packages/periph/src/chips/display/ssd1351');

let passed = 0;
let failed = 0;
function checkTrue(label, condition) {
    if (condition) { console.log('PASS', label); passed++; }
    else { console.log('FAIL', label); failed++; }
}
const eq = (a, b) => JSON.stringify(a) === JSON.stringify(b);

// Commands as [cmd, [params]]; data events as ['D', n]; resets/delays as strings/arrays.
function stream(conn, start = 0) {
    const out = [];
    for (const e of conn.events.slice(start)) {
        if (e.type === 'command') out.push([e.cmd, Array.from(e.data)]);
        else if (e.type === 'data') out.push(['D', e.data.length]);
        else if (e.type === 'delay') out.push(['d', e.ms]);
        else if (e.type === 'reset') out.push('R');
    }
    return out;
}
function ramBytes(conn, start = 0) {
    let n = 0;
    for (const e of conn.events.slice(start)) {
        if (e.type === 'data' || (e.type === 'command' && e.cmd === 0x5C)) n += e.data.length;
    }
    return n;
}

async function main() {
    // --- initialisation ---
    let conn = new DisplayConnectionMock();
    let d = new S.SSD1351Minimal(conn);
    await d.ready();
    let s = stream(conn);
    checkTrue('init head', eq(s.slice(0, 15), [
        'R', ['d', 100], [0xFD, [0x12]], [0xFD, [0xB1]], [0xAE, []], [0xCA, [0x7F]], [0xA1, [0]], [0xA2, [0]],
        [0xA0, [0x44]], [0xB9, []], [0xC1, [0x8A, 0x51, 0x8A]], [0xC7, [0x0F]], [0xA6, []],
        [0x15, [0, 0x7F]], [0x75, [0, 0x7F]]]));
    checkTrue('init clears 32768 bytes after 0x5C', s[15][0] === 0x5C && ramBytes(conn) === 32768);
    checkTrue('init ends with display on and 200 ms', eq(s[s.length - 2], [0xAF, []]) && eq(s[s.length - 1], ['d', 200]));
    checkTrue('geometry', d.width === 128 && d.height === 128);
    checkTrue('framebuffer 32768 bytes zero', d._fb.length === 32768 && d._fb.every((b) => b === 0));

    conn = new DisplayConnectionMock();
    d = new S.SSD1351Minimal(conn, 128, 96, 0x74);
    await d.ready();
    s = stream(conn);
    checkTrue('init height and remap options', s.some((e) => eq(e, [0xCA, [0x5F]])) && s.some((e) => eq(e, [0xA0, [0x74]])));
    for (const args of [[0, 128], [129, 128], [128, 15], [128, 129]]) {
        let threw = false;
        try { new S.SSD1351Minimal(new DisplayConnectionMock(), ...args); } catch (e) { threw = e instanceof RangeError; }
        checkTrue(`invalid size ${args} rejected`, threw);
    }

    // --- framebuffer ---
    conn = new DisplayConnectionMock();
    d = new S.SSD1351Full(conn);
    await d.ready();
    d.setPixel(0, 0, S.RED);
    checkTrue('pixel RGB565 high byte first', d._fb[0] === 0xF8 && d._fb[1] === 0x00);
    d.setPixel(127, 127, S.BLUE);
    checkTrue('last pixel position', d._fb[32766] === 0x00 && d._fb[32767] === 0x1F);
    d.setPixel(1, 2, 0x1234);
    checkTrue('index and readback', d._fb[(2 * 128 + 1) * 2] === 0x12 && d.getPixel(1, 2) === 0x1234);
    d.setPixel(-1, 0); d.setPixel(0, -1); d.setPixel(128, 0); d.setPixel(0, 128);
    checkTrue('out of range ignored', d._fb[0] === 0xF8 && d.getPixel(200, 200) === 0);
    d.clear(S.GREEN);
    checkTrue('clear fills', d.getPixel(0, 0) === S.GREEN && d.getPixel(127, 127) === S.GREEN);
    d.fill(S.WHITE);
    checkTrue('fill', d.getPixel(50, 30) === S.WHITE && d._fb.length === 32768);
    checkTrue('rgb packing', S.rgb(255, 0, 0) === 0xF800 && S.rgb(0, 255, 0) === 0x07E0
        && S.rgb(0, 0, 255) === 0x001F && S.rgb(255, 255, 255) === 0xFFFF);
    d.clear();
    d.drawLine(0, 0, 4, 4, S.WHITE);
    checkTrue('line diagonal', d.getPixel(0, 0) === S.WHITE && d.getPixel(2, 2) === S.WHITE
        && d.getPixel(4, 4) === S.WHITE && d.getPixel(4, 0) === 0);
    d.clear();
    d.drawRect(2, 2, 4, 3, S.WHITE);
    checkTrue('rect outline', d.getPixel(2, 2) === S.WHITE && d.getPixel(5, 4) === S.WHITE
        && d.getPixel(3, 3) === 0 && d.getPixel(6, 2) === 0);
    d.drawRect(10, 10, 3, 3, S.RED, true);
    checkTrue('rect filled', d.getPixel(11, 11) === S.RED && d.getPixel(13, 13) === 0);
    d.blit(20, 20, [0, 1, 0, 2, 0, 3, 0, 4], 2, 2);
    checkTrue('blit', eq([d.getPixel(20, 20), d.getPixel(21, 20), d.getPixel(20, 21), d.getPixel(21, 21)], [1, 2, 3, 4]));

    // --- show / showRegion ---
    conn = new DisplayConnectionMock();
    d = new S.SSD1351Full(conn);
    await d.ready();
    d.clear(S.RED);
    let n = conn.events.length;
    await d.show();
    s = stream(conn, n);
    checkTrue('show window then one Write RAM', s.length === 3 && eq(s[0], [0x15, [0, 0x7F]]) && eq(s[1], [0x75, [0, 0x7F]])
        && s[2][0] === 0x5C && s[2][1].length === 32768);
    checkTrue('show first data byte', conn.events[n + 2].data[0] === 0xF8);
    conn = new DisplayConnectionMock();
    d = new S.SSD1351Full(conn, 128, 96);
    await d.ready();
    n = conn.events.length;
    await d.show();
    s = stream(conn, n);
    checkTrue('show 128 x 96', eq(s[0], [0x15, [0, 0x7F]]) && eq(s[1], [0x75, [0, 0x5F]]) && s[2][1].length === 24576);
    conn = new DisplayConnectionMock();
    d = new S.SSD1351Full(conn);
    await d.ready();
    d.setPixel(10, 20, 0x1234);
    d.setPixel(13, 21, 0x5678);
    n = conn.events.length;
    await d.showRegion(10, 20, 4, 2);
    s = stream(conn, n);
    checkTrue('showRegion window', eq(s.slice(0, 2), [[0x15, [10, 13]], [0x75, [20, 21]]]));
    const data = conn.events[n + 2].data;
    checkTrue('showRegion data', data.length === 16 && data[0] === 0x12 && data[1] === 0x34 && data[14] === 0x56 && data[15] === 0x78);
    n = conn.events.length;
    await d.showRegion(120, 120, 20, 20);
    s = stream(conn, n);
    checkTrue('showRegion clipped', eq(s[0], [0x15, [120, 127]]) && eq(s[1], [0x75, [120, 127]]) && s[2][1].length === 128);
    n = conn.events.length;
    await d.showRegion(200, 0, 5, 5);
    checkTrue('showRegion off panel no-op', conn.events.length === n);

    // --- settings ---
    conn = new DisplayConnectionMock();
    d = new S.SSD1351Full(conn);
    await d.ready();
    async function run(label, fn, expect) {
        const start = conn.events.length;
        await fn();
        checkTrue(label, eq(stream(conn, start), expect));
    }
    await run('contrast', () => d.setContrast(1, 2, 3), [[0xC1, [1, 2, 3]]]);
    await run('master contrast 16', () => d.setMasterContrast(16), [[0xC7, [0x0F]]]);
    await run('master contrast clamped low', () => d.setMasterContrast(0), [[0xC7, [0]]]);
    await run('mode off', () => d.setDisplayMode(S.MODE_OFF), [[0xA4, []]]);
    await run('mode on', () => d.setDisplayMode(S.MODE_ON), [[0xA5, []]]);
    await run('mode normal', () => d.setDisplayMode(S.MODE_NORMAL), [[0xA6, []]]);
    await run('mode inverse', () => d.setDisplayMode(S.MODE_INVERSE), [[0xA7, []]]);
    await run('remap raw', () => d.setRemap(0x74), [[0xA0, [0x74]]]);
    await run('flip none keeps other bits', () => d.setFlip(false, false), [[0xA0, [0x64]]]);
    await run('flip both', () => d.setFlip(true, true), [[0xA0, [0x76]]]);
    await run('color order false', () => d.setColorOrder(false), [[0xA0, [0x72]]]);
    await run('color order true', () => d.setColorOrder(true), [[0xA0, [0x76]]]);
    await run('start line masked', () => d.setStartLine(0xFF), [[0xA1, [0x7F]]]);
    await run('display offset', () => d.setDisplayOffset(32), [[0xA2, [0x20]]]);
    await run('multiplex', () => d.setMultiplex(96), [[0xCA, [0x5F]]]);
    await run('multiplex clamped', () => d.setMultiplex(4), [[0xCA, [0x0F]]]);
    await run('clock', () => d.setClock(1, 13), [[0xB3, [0xD1]]]);
    await run('phase length', () => d.setPhaseLength(2, 8), [[0xB1, [0x82]]]);
    await run('second precharge', () => d.setSecondPrecharge(8), [[0xB6, [8]]]);
    await run('precharge voltage masked', () => d.setPrechargeVoltage(0xFF), [[0xBB, [0x1F]]]);
    await run('vcomh', () => d.setVcomh(5), [[0xBE, [5]]]);
    await run('gray table null is linear', () => d.setGrayTable(null), [[0xB9, []]]);
    const table = Array.from({ length: 63 }, (_, i) => 2 * i);
    await run('gray table 63 values', () => d.setGrayTable(table), [[0xB8, table]]);
    for (const [label, bad] of [['short', table.slice(0, 62)], ['non-increasing', [0, 1, ...table.slice(2)]],
        ['too large', [...table.slice(0, 62), 200]]]) {
        let threw = false;
        try { await d.setGrayTable(bad); } catch (e) { threw = e instanceof RangeError; }
        checkTrue(`gray table ${label} rejected`, threw);
    }
    await run('vsl internal', () => d.setVsl(true), [[0xB4, [0xA2, 0xB5, 0x55]]]);
    await run('vsl external', () => d.setVsl(false), [[0xB4, [0xA0, 0xB5, 0x55]]]);
    await run('vdd regulator external', () => d.setVddRegulator(false), [[0xAB, [0]]]);
    await run('gpio', () => d.setGpio(2, 3), [[0xB5, [0x0E]]]);
    await run('command lock', () => d.setCommandLock(true), [[0xFD, [0x16]]]);
    await run('command unlock', () => d.setCommandLock(false), [[0xFD, [0x12]]]);
    await run('scroll right', () => d.scrollHorizontal(true, 1, 0, 128, 1), [[0x96, [1, 0, 0x80, 0, 1]]]);
    await run('scroll left', () => d.scrollHorizontal(false, 2, 8, 16, 3), [[0x96, [0x82, 8, 16, 0, 3]]]);
    await run('scroll start', () => d.scrollStart(), [[0x9F, []]]);
    n = conn.events.length;
    await d.scrollStop();
    s = stream(conn, n);
    checkTrue('scrollStop rewrites the RAM', eq(s[0], [0x9E, []]) && s[1][0] === 0x15 && s[3][0] === 0x5C);
    await run('display off/on', async () => { await d.displayOff(); await d.displayOn(); }, [[0xAE, []], [0xAF, []]]);
    await run('sleep shallow', () => d.sleep(), [[0xAE, []]]);
    await run('wake shallow', () => d.wake(), [[0xAF, []], ['d', 200]]);
    await run('sleep deep', () => d.sleep(true), [[0xAE, []], [0xAB, [0]]]);
    await run('wake deep', () => d.wake(), [[0xAB, [1]], ['d', 1], [0xAF, []], ['d', 200]]);
    await run('raw command params', () => d.sendCommand(0xAA, [0x12, 0x34]), [[0xAA, [0x12, 0x34]]]);

    console.log(`${passed} passed, ${failed} failed`);
    process.exit(failed ? 1 : 0);
}
main();
