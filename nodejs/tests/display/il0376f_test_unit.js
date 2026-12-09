'use strict';
// Unit test for the IL0376F driver — mocked display connection, no hardware.
const { DisplayConnectionMock } = require('../../packages/periph/src/connection/display_mock');
const { WireMode } = require('../../packages/periph/src/connection/display');
const {
    IL0376FMinimal, IL0376FFull, BLACK, GRAY1, GRAY2, WHITE, RED, MODE_KW, MODE_KWR,
} = require('../../packages/periph/src/chips/display/il0376f');

let passed = 0;
let failed = 0;
function checkTrue(label, condition) {
    if (condition) { console.log('PASS', label); passed++; }
    else { console.log('FAIL', label); failed++; }
}
async function rejects(fn) { try { await fn(); return false; } catch (e) { return true; } }
function throwsSync(fn) { try { fn(); return false; } catch (e) { return true; } }
const isCmd = (conn, i, c, bytes) => conn.commands[i].cmd === c && Buffer.from(conn.commands[i].data).equals(Buffer.from(bytes));

// A recognisable test waveform: eight 15-byte LUTs, LUT i filled with i + 1
const LUTS = Array.from({ length: 8 }, (_, i) => Buffer.alloc(15, i + 1));
const WAVEFORM = Buffer.concat(LUTS);

async function main() {
    // --- initialisation ---
    let conn = new DisplayConnectionMock();
    let d = new IL0376FMinimal(conn, WAVEFORM);
    await d.ready();
    checkTrue('init: reset then wait BUSY_N (active low)',
        conn.events[0].type === 'reset' && conn.events[1].type === 'waitBusy'
        && conn.events[1].busyActiveHigh === false && conn.events[1].timeoutMs === 30000);
    checkTrue('init: PSR 0xDF, PWR, TRES 200x300, CDI 0x17, TSE 0x80',
        conn.commands.length === 13 && isCmd(conn, 0, 0x00, [0xDF]) && isCmd(conn, 1, 0x01, [0x0F, 0x00, 0x08, 0x08])
        && isCmd(conn, 2, 0x61, [0xC8, 0x01, 0x2C]) && isCmd(conn, 3, 0x50, [0x17]) && isCmd(conn, 4, 0x41, [0x80]));
    checkTrue('init: eight LUTs 0x20..0x27 follow',
        LUTS.every((lut, i) => isCmd(conn, 5 + i, 0x20 + i, lut)));

    conn = new DisplayConnectionMock();
    await new IL0376FMinimal(conn, LUTS, { width: 200, height: 200 }).ready();
    checkTrue('init: TRES for a smaller panel, LUTs as an array', isCmd(conn, 2, 0x61, [0xC8, 0x00, 0xC8])
        && isCmd(conn, 12, 0x27, LUTS[7]));

    const mk = (opts, wf = WAVEFORM) => () => new IL0376FMinimal(new DisplayConnectionMock(), wf, opts);
    checkTrue('odd width', throwsSync(mk({ width: 101 })));
    checkTrue('width above 200', throwsSync(mk({ width: 202 })));
    checkTrue('height above 300', throwsSync(mk({ height: 301 })));
    checkTrue('waveform length', throwsSync(mk({}, Buffer.alloc(119))));
    checkTrue('waveform LUT length', throwsSync(mk({}, [...LUTS.slice(0, 7), Buffer.alloc(14)])));
    checkTrue('waveform missing', throwsSync(mk({}, null)));
    const bad = new DisplayConnectionMock();
    bad.ready = false;
    checkTrue('init timeout rejects', await rejects(() => new IL0376FMinimal(bad, WAVEFORM).ready()));

    // --- framebuffer ---
    conn = new DisplayConnectionMock();
    d = new IL0376FFull(conn, WAVEFORM, { width: 16, height: 2 });
    await d.ready();
    checkTrue('white after init', d.getPixel(0, 0) === WHITE);
    d.setPixel(0, 0, BLACK);
    checkTrue('black pixel', d.getPixel(0, 0) === BLACK);
    checkTrue('bw byte 0 = 0x3F (pixel 1 in D7:D6)', d._bw[0] === 0x3F);
    d.setPixel(1, 0, GRAY1);
    d.setPixel(2, 0, GRAY2);
    checkTrue('gray levels in D5:D4 / D3:D2', d._bw[0] === 0x1B && d.getPixel(1, 0) === GRAY1 && d.getPixel(2, 0) === GRAY2);
    d.setPixel(9, 1, RED);
    checkTrue('RED is drawn as black in MODE_KW', d.getPixel(9, 1) === BLACK && d._red === null);
    d.setPixel(-1, 0); d.setPixel(16, 0); d.setPixel(0, 2);
    checkTrue('out of range ignored', d.getPixel(0, 0) === BLACK);
    d.setPixel(0, 0, WHITE);
    checkTrue('white overwrites', d.getPixel(0, 0) === WHITE);
    await d.setMode(MODE_KWR);
    d.setPixel(9, 1, RED);
    checkTrue('red pixel in MODE_KWR', d.getPixel(9, 1) === RED);
    checkTrue('red plane bit (row 1, byte 1, bit 6), white under red', d._red[3] === 0x40 && d._bw[6] === 0xFF);
    d.setPixel(9, 1, BLACK);
    checkTrue('drawing over red clears the red bit', d._red[3] === 0 && d.getPixel(9, 1) === BLACK);

    // --- show sequence ---
    conn = new DisplayConnectionMock();
    d = new IL0376FMinimal(conn, WAVEFORM, { width: 16, height: 2 });
    await d.ready();
    let n = conn.events.length;
    d.setPixel(0, 0, BLACK);
    await d.show();
    let tail = conn.events.slice(n);
    checkTrue('show: DTM1 = 2 bpp plane',
        tail[0].type === 'command' && tail[0].cmd === 0x10 && tail[1].type === 'data'
        && tail[1].data.equals(Buffer.from([0x3F, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF])));
    checkTrue('show: DTM2 = zeros without red', tail[2].cmd === 0x13 && tail[3].data.equals(Buffer.alloc(4)));
    checkTrue('show: PON wait DRF wait POF wait',
        [tail[4].cmd, tail[5].type, tail[6].cmd, tail[7].type, tail[8].cmd, tail[9].type].join()
        === '4,waitBusy,18,waitBusy,2,waitBusy');

    conn = new DisplayConnectionMock();
    d = new IL0376FFull(conn, WAVEFORM, { width: 16, height: 2 });
    await d.ready();
    await d.setMode(MODE_KWR);
    d.setPixel(0, 0, RED);
    n = conn.events.length;
    await d.show();
    tail = conn.events.slice(n);
    checkTrue('show (KWR): DTM1 white under red', tail[1].data.equals(Buffer.alloc(8, 0xFF)));
    checkTrue('show (KWR): DTM2 = red plane', tail[3].data.equals(Buffer.from([0x80, 0, 0, 0])));

    conn = new DisplayConnectionMock();
    d = new IL0376FFull(conn, WAVEFORM, { width: 16, height: 2 });
    await d.ready();
    await d.setInterval(7, false, 0);
    d.setPixel(0, 0, BLACK);
    n = conn.events.length;
    await d.show();
    checkTrue('DDX = 0 inverts the black/white stream', conn.events[n + 1].data.equals(Buffer.from([0xC0, 0, 0, 0, 0, 0, 0, 0])));

    // --- sleep / wake ---
    conn = new DisplayConnectionMock();
    d = new IL0376FMinimal(conn, WAVEFORM);
    await d.sleep();
    checkTrue('sleep without power-on sends nothing', conn.commands[conn.commands.length - 1].cmd === 0x27
        && !conn.commands.some((c) => c.cmd === 0x02));
    const resets = conn.resetCount;
    await d.show();
    checkTrue('show after sleep resets and re-initialises (LUTs rewritten)',
        conn.resetCount === resets + 1 && conn.commands.filter((c) => c.cmd === 0x20).length === 2);

    // --- timeouts ---
    conn = new DisplayConnectionMock();
    d = new IL0376FMinimal(conn, WAVEFORM, { width: 16, height: 2 });
    await d.ready();
    conn.ready = false;
    checkTrue('show timeout rejects', await rejects(() => d.show()));

    // --- settings ---
    conn = new DisplayConnectionMock();
    d = new IL0376FFull(conn, WAVEFORM, { width: 16, height: 2 });
    await d.ready();
    const base = conn.commands.length;
    await d.setMode(MODE_KWR);
    checkTrue('setMode KWR clears PSR.KWR', isCmd(conn, base, 0x00, [0xCF]));
    await d.setMode(MODE_KW);
    checkTrue('setMode KW sets PSR.KWR', isCmd(conn, base + 1, 0x00, [0xDF]));
    await d.setFlip(true, false);
    checkTrue('setFlip clears SHL, keeps UD', isCmd(conn, base + 2, 0x00, [0xDB]));
    await d.setFlip(false, true);
    checkTrue('setFlip clears UD', isCmd(conn, base + 3, 0x00, [0xD7]));
    await d.setPower(3, 20, 4.0, -4.0);
    checkTrue('setPower default layout', isCmd(conn, base + 4, 0x01, [0x0F, 0x00, 0x08, 0x08]));
    await d.setPower(0, 17, 8.0, -2.4);
    checkTrue('setPower gate level and range', isCmd(conn, base + 5, 0x01, [0x03, 0x03, 0x1C, 0x00]));
    await d.setPower(2, 18, 2.4, -8.0);
    checkTrue('setPower RVSHLS = 2', isCmd(conn, base + 6, 0x01, [0x0B, 0x02, 0x00, 0x1C]));
    await d.setVcomDc(-1.0);
    checkTrue('setVcomDc code', isCmd(conn, base + 7, 0x82, [0x0A]));
    await d.setVcomDc(-9.0);
    checkTrue('setVcomDc clamps at -6.3 V', isCmd(conn, base + 8, 0x82, [0x3F]));
    await d.setFrameRate(50);
    await d.setFrameRate(137);
    await d.setFrameRate(3);
    checkTrue('setFrameRate 50 Hz = M5 N2', isCmd(conn, base + 9, 0x30, [0x2A]));
    checkTrue('setFrameRate 137 Hz = M7 N1, 3 Hz = M1 N6', isCmd(conn, base + 10, 0x30, [0x39]) && isCmd(conn, base + 11, 0x30, [0x0E]));
    await d.setSoftStart(0x17, 0x17, 0x17);
    checkTrue('soft start', isCmd(conn, base + 12, 0x06, [0x17, 0x17, 0x17]));
    await d.setInterval(7);
    await d.setInterval(2, true, 1);
    checkTrue('setInterval default = 0x17, border floating = 0x32',
        isCmd(conn, base + 13, 0x50, [0x17]) && isCmd(conn, base + 14, 0x50, [0x32]));
    await d.setTemperatureSensor(false);
    checkTrue('setTemperatureSensor internal = 0x00', isCmd(conn, base + 15, 0x41, [0x00]));
    const next = Array.from({ length: 8 }, (_, i) => Buffer.alloc(15, 0x40 + i));
    await d.setWaveform(next);
    checkTrue('setWaveform writes all eight LUTs', next.every((lut, i) => isCmd(conn, base + 16 + i, 0x20 + i, lut)));
    checkTrue('setWaveform length checked', await rejects(() => d.setWaveform(Buffer.alloc(10))));
    await d.sendCommand(0xAB, [0x01]);
    checkTrue('raw command', isCmd(conn, conn.commands.length - 1, 0xAB, [0x01]));
    const resets2 = conn.resetCount;
    await d.wake();
    const after = conn.commands.slice(base + 25);
    checkTrue('wake keeps the settings and the new waveform',
        conn.resetCount === resets2 + 1 && after.some((c) => c.cmd === 0x20 && Buffer.from(c.data).equals(next[0]))
        && after.some((c) => c.cmd === 0x41 && c.data[0] === 0x00) && after.some((c) => c.cmd === 0x50 && c.data[0] === 0x32));

    // --- drawing ---
    d.clear(WHITE);
    d.drawLine(0, 0, 1, 1);
    checkTrue('line diagonal', d.getPixel(0, 0) === BLACK && d.getPixel(1, 1) === BLACK);
    d.drawRect(4, 0, 4, 2, GRAY1, true);
    checkTrue('filled rect', d.getPixel(4, 0) === GRAY1 && d.getPixel(7, 1) === GRAY1);
    d.clear(WHITE);
    d.drawRect(0, 0, 4, 2);
    checkTrue('outline rect', d.getPixel(0, 0) === 0 && d.getPixel(3, 1) === 0 && d.getPixel(4, 0) === 3);
    d.clear(WHITE);
    d.blit(8, 0, [0xA0], 4, 1);
    checkTrue('blit 1010', d.getPixel(8, 0) === 0 && d.getPixel(9, 0) === 3 && d.getPixel(10, 0) === 0 && d.getPixel(11, 0) === 3);
    d.clear(BLACK);
    checkTrue('clear black', d.getPixel(5, 1) === BLACK);
    d.clear(GRAY2);
    checkTrue('clear gray2', d.getPixel(5, 1) === GRAY2 && d._bw[0] === 0xAA);
    d.clear(RED);
    checkTrue('clear red is black in MODE_KW', d.getPixel(5, 1) === BLACK);
    await d.setMode(MODE_KWR);
    d.clear(RED);
    checkTrue('clear red in MODE_KWR', d.getPixel(5, 1) === RED);

    // --- waitBusy ---
    conn = new DisplayConnectionMock();
    d = new IL0376FFull(conn, WAVEFORM, { width: 16, height: 2 });
    const waited = await d.waitBusy(10);
    const last = conn.events[conn.events.length - 1];
    checkTrue('waitBusy delegates with BUSY_N polarity',
        waited === true && last.type === 'waitBusy' && last.busyActiveHigh === false && last.timeoutMs === 10);

    // --- reads ---
    conn = new DisplayConnectionMock({ wireMode: WireMode.HALF_DUPLEX_PIN });
    d = new IL0376FFull(conn, WAVEFORM, { width: 16, height: 2 });
    await d.ready();
    conn.queueRead([0x05]);
    checkTrue('readStatus', (await d.readStatus()) === 5 && conn.commands[conn.commands.length - 1].cmd === 0x71);
    conn.queueRead([0xE7, 0x00]);
    checkTrue('readTemperature (external, signed), powers on around the read', (await d.readTemperature()) === -25
        && conn.commands.slice(-3).map((c) => c.cmd).join() === '4,64,2');
    conn.queueRead([0x19, 0x00]);
    checkTrue('readTemperature external positive', (await d.readTemperature()) === 25);
    await d.setTemperatureSensor(false);
    conn.queueRead([0x1B, 0x00]);
    checkTrue('readTemperature internal = TS[3:0]', (await d.readTemperature()) === 0x0B);
    conn.queueRead([0x2A]);
    checkTrue('readRevision', (await d.readRevision()) === 0x2A && conn.commands[conn.commands.length - 1].cmd === 0x70);
    conn.queueRead([0x14]);
    checkTrue('readVcom', Math.abs((await d.readVcom()) - (-2.0)) < 1e-9);
    conn.queueRead([0x00]);
    checkTrue('readLowPower true when LPD = 0', (await d.readLowPower()) === true);
    conn.queueRead([0x01]);
    checkTrue('readLowPower false when LPD = 1', (await d.readLowPower()) === false);

    conn = new DisplayConnectionMock({ wireMode: WireMode.SIMPLEX });
    d = new IL0376FFull(conn, WAVEFORM, { width: 16, height: 2 });
    checkTrue('reads fail in SIMPLEX', await rejects(() => d.readStatus()));

    console.log(`${passed} passed, ${failed} failed`);
    process.exit(failed ? 1 : 0);
}

main();
