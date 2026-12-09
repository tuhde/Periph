'use strict';
// Unit test for the IL91874 driver — mocked display connection, no hardware.
const { DisplayConnectionMock } = require('../../packages/periph/src/connection/display_mock');
const { WireMode } = require('../../packages/periph/src/connection/display');
const {
    IL91874Minimal, IL91874Full, BLACK, WHITE, RED, MODE_KW, MODE_KWR,
} = require('../../packages/periph/src/chips/display/il91874');

let passed = 0;
let failed = 0;
function checkTrue(label, condition) {
    if (condition) { console.log('PASS', label); passed++; }
    else { console.log('FAIL', label); failed++; }
}
async function rejects(fn) { try { await fn(); return false; } catch (e) { return true; } }
function throwsSync(fn) { try { fn(); return false; } catch (e) { return true; } }
const cmd = (conn, i) => ({ cmd: conn.commands[i].cmd, data: Buffer.from(conn.commands[i].data) });
const isCmd = (conn, i, c, bytes) => conn.commands[i].cmd === c && Buffer.from(conn.commands[i].data).equals(Buffer.from(bytes));

async function main() {
    // --- initialisation ---
    let conn = new DisplayConnectionMock();
    let d = new IL91874Minimal(conn);
    await d.ready();
    checkTrue('init: reset then wait BUSY_N (active low)',
        conn.events[0].type === 'reset' && conn.events[1].type === 'waitBusy'
        && conn.events[1].busyActiveHigh === false && conn.events[1].timeoutMs === 30000);
    checkTrue('init: PSR 0x1F, TRES 320x300, CDI 0x97',
        conn.commands.length === 3 && isCmd(conn, 0, 0x00, [0x1F]) && isCmd(conn, 1, 0x61, [0x01, 0x40, 0x01, 0x2C])
        && isCmd(conn, 2, 0x50, [0x97]));

    conn = new DisplayConnectionMock();
    await new IL91874Minimal(conn, { width: 200, height: 100 }).ready();
    checkTrue('init: TRES for a smaller panel', isCmd(conn, 1, 0x61, [0x00, 0xC8, 0x00, 0x64]));

    checkTrue('odd width', throwsSync(() => new IL91874Minimal(new DisplayConnectionMock(), { width: 101 })));
    checkTrue('width above 320', throwsSync(() => new IL91874Minimal(new DisplayConnectionMock(), { width: 322 })));
    checkTrue('height above 300', throwsSync(() => new IL91874Minimal(new DisplayConnectionMock(), { height: 301 })));
    const bad = new DisplayConnectionMock();
    bad.ready = false;
    checkTrue('init timeout rejects', await rejects(() => new IL91874Minimal(bad).ready()));

    // --- framebuffer ---
    conn = new DisplayConnectionMock();
    d = new IL91874Full(conn, { width: 16, height: 2 });
    await d.ready();
    checkTrue('white after init', d.getPixel(0, 0) === WHITE);
    d.setPixel(0, 0, BLACK);
    checkTrue('black pixel', d.getPixel(0, 0) === BLACK);
    checkTrue('bw byte 0 bit 7 cleared', d._bw[0] === 0x7F);
    d.setPixel(9, 1, RED);
    checkTrue('RED is drawn as black in MODE_KW', d.getPixel(9, 1) === BLACK && d._red === null);
    d.setPixel(-1, 0); d.setPixel(16, 0); d.setPixel(0, 2);
    checkTrue('out of range ignored', d.getPixel(0, 0) === BLACK);
    d.setPixel(0, 0, WHITE);
    checkTrue('white overwrites', d.getPixel(0, 0) === WHITE);
    await d.setMode(MODE_KWR);
    d.setPixel(9, 1, RED);
    checkTrue('red pixel in MODE_KWR', d.getPixel(9, 1) === RED);
    checkTrue('red plane bit for x=9', d._red[3] === 0x40 && d._bw[3] === 0xBF);

    // --- show sequence ---
    conn = new DisplayConnectionMock();
    d = new IL91874Minimal(conn, { width: 16, height: 2 });
    await d.ready();
    let n = conn.events.length;
    d.setPixel(0, 0, BLACK);
    await d.show();
    let tail = conn.events.slice(n);
    checkTrue('show (KW): DTM1 = OLD = NOT NEW',
        tail[0].type === 'command' && tail[0].cmd === 0x10 && tail[1].type === 'data'
        && tail[1].data.equals(Buffer.from([0x80, 0x00, 0x00, 0x00])));
    checkTrue('show (KW): DTM2 = NEW',
        tail[2].cmd === 0x13 && tail[3].data.equals(Buffer.from([0x7F, 0xFF, 0xFF, 0xFF])));
    checkTrue('show: PON wait DRF wait POF wait',
        [tail[4].cmd, tail[5].type, tail[6].cmd, tail[7].type, tail[8].cmd, tail[9].type].join()
        === '4,waitBusy,18,waitBusy,2,waitBusy');

    conn = new DisplayConnectionMock();
    d = new IL91874Full(conn, { width: 16, height: 2 });
    await d.ready();
    await d.setMode(MODE_KWR);
    d.setPixel(0, 0, RED);
    n = conn.events.length;
    await d.show();
    tail = conn.events.slice(n);
    checkTrue('show (KWR): DTM1 = B/W plane', tail[1].data.equals(Buffer.from([0x7F, 0xFF, 0xFF, 0xFF])));
    checkTrue('show (KWR): DTM2 = red plane', tail[3].data.equals(Buffer.from([0x80, 0, 0, 0])));

    conn = new DisplayConnectionMock();
    d = new IL91874Full(conn, { width: 16, height: 2 });
    await d.ready();
    await d.setMode(MODE_KWR);
    n = conn.events.length;
    await d.show();
    checkTrue('show (KWR) without red sends zeros', conn.events[n + 3].data.equals(Buffer.alloc(4)));

    // --- sleep / wake ---
    conn = new DisplayConnectionMock();
    d = new IL91874Minimal(conn);
    await d.sleep();
    checkTrue('sleep: DSLP 0xA5 without POF when powered off',
        isCmd(conn, conn.commands.length - 1, 0x07, [0xA5]) && !conn.commands.some((c) => c.cmd === 0x02));
    const resets = conn.resetCount;
    await d.show();
    checkTrue('show after sleep resets and re-initialises', conn.resetCount === resets + 1);

    // --- timeouts ---
    conn = new DisplayConnectionMock();
    d = new IL91874Minimal(conn, { width: 16, height: 2 });
    await d.ready();
    conn.ready = false;
    checkTrue('show timeout rejects', await rejects(() => d.show()));

    // --- settings ---
    conn = new DisplayConnectionMock();
    d = new IL91874Full(conn, { width: 16, height: 2 });
    await d.ready();
    const base = conn.commands.length;
    await d.setMode(MODE_KWR);
    checkTrue('setMode KWR clears PSR.BWR and writes CDI 0xD7',
        isCmd(conn, base, 0x00, [0x0F]) && isCmd(conn, base + 1, 0x50, [0xD7]));
    await d.setMode(MODE_KW);
    checkTrue('setMode KW sets PSR.BWR and writes CDI 0x97',
        isCmd(conn, base + 2, 0x00, [0x1F]) && isCmd(conn, base + 3, 0x50, [0x97]));
    await d.setFlip(true, false);
    checkTrue('setFlip clears SHL, keeps UD', isCmd(conn, base + 4, 0x00, [0x1B]));
    await d.setPower(10.0, 10.0, 3.0, 16.0);
    checkTrue('setPower layout', isCmd(conn, base + 5, 0x01, [0x03, 0x00, 0x26, 0x26, 0x03]));
    await d.setPower(2.4, 15.0, 5.0, 13.0);
    checkTrue('setPower gate level and clamps', isCmd(conn, base + 6, 0x01, [0x03, 0x03, 0x00, 0x2B, 0x0D]));
    await d.setPower(11.0, 11.0, -3.0);
    checkTrue('setPower negative VSHR sets the sign bit', isCmd(conn, base + 7, 0x01, [0x03, 0x00, 0x2B, 0x2B, 0x43]));
    await d.setVcomDc(-1.0);
    checkTrue('setVcomDc code', isCmd(conn, base + 8, 0x82, [0x12]));
    await d.setOsc(0, 60);
    await d.setOsc(2, 63);
    checkTrue('setOsc POR value', isCmd(conn, base + 9, 0x30, [0x3C]));
    checkTrue('setOsc div 2 / f 63', isCmd(conn, base + 10, 0x30, [0xBF]));
    await d.setSoftStart(0x17, 0x17, 0x17);
    await d.setPowerOffDelays(5, 10, 40);
    await d.setInterval(7);
    checkTrue('soft start', isCmd(conn, base + 11, 0x06, [0x17, 0x17, 0x17]));
    checkTrue('setPowerOffDelays codes', isCmd(conn, base + 12, 0x03, [0x07]));
    checkTrue('setInterval default = 0x97', isCmd(conn, base + 13, 0x50, [0x97]));
    await d.writeLut(2, Buffer.alloc(42));
    checkTrue('writeLut sends the table then PSR.REG',
        conn.commands[base + 14].cmd === 0x22 && isCmd(conn, base + 15, 0x00, [0x3B]));
    checkTrue('writeLut length checked', await rejects(() => d.writeLut(0, Buffer.alloc(42))));
    checkTrue('writeLut table out of range', await rejects(() => d.writeLut(5, [])));
    await d.sendCommand(0xAB, [0x01]);
    checkTrue('raw command', isCmd(conn, conn.commands.length - 1, 0xAB, [0x01]));

    // --- drawing ---
    d.clear(WHITE);
    d.drawLine(0, 0, 1, 1);
    checkTrue('line diagonal', d.getPixel(0, 0) === BLACK && d.getPixel(1, 1) === BLACK);
    d.drawRect(4, 0, 4, 2, BLACK, true);
    checkTrue('filled rect', d.getPixel(4, 0) === BLACK && d.getPixel(7, 1) === BLACK);
    d.clear(WHITE);
    d.drawRect(0, 0, 4, 2);
    checkTrue('outline rect', d.getPixel(0, 0) === 0 && d.getPixel(3, 1) === 0 && d.getPixel(4, 0) === 1);
    d.clear(WHITE);
    d.blit(8, 0, [0xA0], 4, 1);
    checkTrue('blit 1010', d.getPixel(8, 0) === 0 && d.getPixel(9, 0) === 1 && d.getPixel(10, 0) === 0 && d.getPixel(11, 0) === 1);
    d.clear(BLACK);
    checkTrue('clear black', d.getPixel(5, 1) === BLACK);
    d.clear(RED);
    checkTrue('clear red is black in MODE_KW', d.getPixel(5, 1) === BLACK);
    await d.setMode(MODE_KWR);
    d.clear(RED);
    checkTrue('clear red in MODE_KWR', d.getPixel(5, 1) === RED);

    // --- partial window ---
    conn = new DisplayConnectionMock();
    d = new IL91874Full(conn, { width: 32, height: 4 });
    await d.ready();
    n = conn.events.length;
    await d.showRegion(9, 1, 6, 2);
    tail = conn.events.slice(n);
    const win = Buffer.from([0, 8, 0, 1, 0, 8, 0, 2]);
    checkTrue('showRegion: PON first', tail[0].cmd === 0x04 && tail[1].type === 'waitBusy');
    checkTrue('showRegion: PDTM1 window widened to byte columns, OLD = NOT NEW',
        tail[2].cmd === 0x14 && Buffer.from(tail[2].data).equals(win)
        && tail[3].data.equals(Buffer.from([0x00])) && tail[4].data.equals(Buffer.from([0x00])));
    checkTrue('showRegion: PDTM2 NEW rows',
        tail[5].cmd === 0x15 && Buffer.from(tail[5].data).equals(win) && tail[6].data.equals(Buffer.from([0xFF])));
    checkTrue('showRegion: PDRF window', tail[8].cmd === 0x16 && Buffer.from(tail[8].data).equals(win));
    checkTrue('showRegion ends with BUSY wait and POF',
        tail[9].type === 'waitBusy' && tail[10].cmd === 0x02 && tail[11].type === 'waitBusy');
    conn = new DisplayConnectionMock();
    d = new IL91874Full(conn, { width: 32, height: 4 });
    await d.ready();
    await d.showRegion(0, 0, 8, 1, true);
    checkTrue('showRegion: DFV_EN in PDRF byte 0',
        conn.commands.some((c) => c.cmd === 0x16 && Buffer.from(c.data).equals(Buffer.from([0x80, 0, 0, 0, 0, 8, 0, 1]))));
    checkTrue('showRegion empty window', await rejects(() => d.showRegion(0, 0, 0, 1)));
    checkTrue('showRegion outside panel', await rejects(() => d.showRegion(40, 0, 4, 4)));

    // --- temperature sensor ---
    conn = new DisplayConnectionMock();
    d = new IL91874Full(conn, { width: 16, height: 2 });
    await d.ready();
    await d.setTemperatureSensor(true, -3);
    checkTrue('setTemperatureSensor sends nothing before PON', !conn.commands.some((c) => c.cmd === 0x41));
    await d.show();
    const cs = conn.commands.map((c) => c.cmd);
    checkTrue('TSE is sent right after PON, external offset -3',
        cs[cs.indexOf(0x04) + 1] === 0x41 && conn.commands.some((c) => c.cmd === 0x41 && Buffer.from(c.data).equals(Buffer.from([0x8B]))));

    // --- waitBusy ---
    conn = new DisplayConnectionMock();
    d = new IL91874Full(conn, { width: 16, height: 2 });
    const waited = await d.waitBusy(10);
    const last = conn.events[conn.events.length - 1];
    checkTrue('waitBusy delegates with BUSY_N polarity',
        waited === true && last.type === 'waitBusy' && last.busyActiveHigh === false && last.timeoutMs === 10);

    // --- reads ---
    conn = new DisplayConnectionMock({ wireMode: WireMode.HALF_DUPLEX_PIN });
    d = new IL91874Full(conn, { width: 16, height: 2 });
    await d.ready();
    conn.queueRead([0x05]);
    checkTrue('readStatus', (await d.readStatus()) === 5 && conn.commands[conn.commands.length - 1].cmd === 0x71);
    conn.queueRead([0xE7, 0x00]);
    checkTrue('readTemperature signed, powers on around the read', (await d.readTemperature()) === -25
        && conn.commands.slice(-3).map((c) => c.cmd).join() === '4,64,2');
    conn.queueRead([0x2A]);
    checkTrue('readRevision', (await d.readRevision()) === 0x2A && conn.commands[conn.commands.length - 1].cmd === 0x70);
    conn.queueRead([0x0A]);
    checkTrue('readVcom', Math.abs((await d.readVcom()) - (-0.60)) < 1e-9);
    conn.queueRead([0x00]);
    checkTrue('readLowPower true when LPD = 0', (await d.readLowPower()) === true);
    conn.queueRead([0xFF, 0x11, 0x22]);
    checkTrue('readOtp drops the dummy byte', (await d.readOtp(2)).equals(Buffer.from([0x11, 0x22])));

    conn = new DisplayConnectionMock({ wireMode: WireMode.SIMPLEX });
    d = new IL91874Full(conn, { width: 16, height: 2 });
    checkTrue('reads fail in SIMPLEX', await rejects(() => d.readStatus()));

    console.log(`${passed} passed, ${failed} failed`);
    process.exit(failed ? 1 : 0);
}

main();
