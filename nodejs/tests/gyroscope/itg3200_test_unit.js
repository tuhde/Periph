'use strict';
const { I2CConnectionMock } = require('../../packages/periph/src/connection/i2c_mock');
const { ITG3200Minimal, ITG3200Full } = require('../../packages/periph/src/chips/gyroscope/itg3200');

let passed = 0;
let failed = 0;

function checkTrue(label, condition) {
    if (condition) { console.log('PASS', label); passed++; }
    else { console.log('FAIL', label); failed++; }
}

function near(a, b, tol = 1e-6) { return Math.abs(a - b) <= tol; }

async function rejects(label, fn, type) {
    try {
        await fn();
        checkTrue(label, false);
    } catch (e) {
        checkTrue(label, !type || e instanceof type);
    }
}

function lastWrite(m, reg) {
    for (let i = m.writes.length - 1; i >= 0; i--) {
        if (m.writes[i].length === 2 && m.writes[i][0] === reg) return m.writes[i][1];
    }
    return -1;
}

function put16(m, reg, value) {
    const v = value & 0xFFFF;
    m.setRegister(reg, [v >> 8, v & 0xFF]);
}

async function main() {
    // init and readGyro
    let m = new I2CConnectionMock();
    let g = new ITG3200Minimal(m);
    checkTrue('constructor makes no bus access', m.writes.length === 0);
    await g.init();
    checkTrue('init DLPF_FS = 0x18', lastWrite(m, 0x16) === 0x18);
    checkTrue('init SMPLRT_DIV = 7', lastWrite(m, 0x15) === 7);
    checkTrue('init PWR_MGM = 0x01', lastWrite(m, 0x3E) === 0x01);
    put16(m, 0x1D, 14375);
    put16(m, 0x1F, -14375);
    put16(m, 0x21, 0);
    let [x, y, z] = await g.readGyro();
    checkTrue('readGyro X = +1000 deg/s', near(x, 1000));
    checkTrue('readGyro Y = -1000 deg/s', near(y, -1000));
    checkTrue('readGyro Z = 0', near(z, 0));
    put16(m, 0x1D, -32768);
    checkTrue('readGyro full negative', near((await g.readGyro())[0], -32768 / 14.375));

    // Full
    m = new I2CConnectionMock();
    m.setRegister(0x00, [0x68]);
    let f = new ITG3200Full(m);
    await f.init();
    put16(m, 0x1B, -13200);
    checkTrue('temperature raw -13200 = 35 degC', near(await f.readTemperature(), 35));
    put16(m, 0x1B, 280);
    checkTrue('temperature +280', near(await f.readTemperature(), 35 + (280 + 13200) / 280));
    put16(m, 0x1D, 1438);
    put16(m, 0x1F, 0);
    put16(m, 0x21, -1438);
    checkTrue('readRaw', JSON.stringify(await f.readRaw()) === '[1438,0,-1438]');
    const [t, r] = await f.readAll();
    checkTrue('readAll', near(t, 35 + (280 + 13200) / 280) && near(r[0], 1438 / 14.375) && near(r[2], -1438 / 14.375));
    checkTrue('whoAmI', (await f.whoAmI()) === 0x68);

    // sample rate / DLPF
    checkTrue('default sample rate 1 kHz', f.getSampleRate() === 1000);
    await f.setSampleRate(100);
    checkTrue('setSampleRate(100) -> SMPLRT_DIV 79', lastWrite(m, 0x15) === 79);
    checkTrue('getSampleRate = 100', f.getSampleRate() === 100);
    await f.setDlpf(42);
    checkTrue('setDlpf(42) -> DLPF_FS 0x1B', lastWrite(m, 0x16) === 0x1B);
    checkTrue('divider recomputed to keep 100 Hz', lastWrite(m, 0x15) === 9);
    await f.setSampleRate(1000);
    checkTrue('1 kHz at 42 Hz low-pass -> div 0', lastWrite(m, 0x15) === 0);
    await f.setDlpf(256);
    checkTrue('setDlpf(256) keeps 1 kHz (div 7)', lastWrite(m, 0x16) === 0x18 && lastWrite(m, 0x15) === 7);
    await rejects('setSampleRate(10) unreachable at 8 kHz', () => f.setSampleRate(10), RangeError);
    await rejects('setDlpf(99) rejected', () => f.setDlpf(99), RangeError);
    await f.setDlpf(5);
    checkTrue('FS_SEL stays 3 at 5 Hz', lastWrite(m, 0x16) === 0x1E);

    // PWR_MGM read-modify-write
    m = new I2CConnectionMock();
    f = new ITG3200Full(m);
    await f.init();
    await f.setClockSource(3);
    checkTrue('CLK_SEL = 3', lastWrite(m, 0x3E) === 0x03);
    await f.setStandby(true, false, true);
    checkTrue('standby X and Z keeps CLK_SEL', lastWrite(m, 0x3E) === 0x2B);
    await f.sleep();
    checkTrue('sleep sets bit 6', lastWrite(m, 0x3E) === 0x6B);
    await f.wake();
    checkTrue('wake clears bit 6', lastWrite(m, 0x3E) === 0x2B);
    await f.setStandby(false, false, false);
    checkTrue('standby cleared', lastWrite(m, 0x3E) === 0x03);
    await rejects('setClockSource(6) rejected', () => f.setClockSource(6), RangeError);
    m.writes.length = 0;
    await f.reset();
    checkTrue('reset writes H_RESET first', m.writes[0].toString('hex') === '3e80');
    checkTrue('reset re-applies the defaults', lastWrite(m, 0x16) === 0x18 && lastWrite(m, 0x15) === 7 && lastWrite(m, 0x3E) === 0x01);

    // offset and calibration
    m = new I2CConnectionMock();
    f = new ITG3200Full(m);
    await f.init();
    f.setOffset(1, 2, -3);
    checkTrue('getOffset', JSON.stringify(f.getOffset()) === '[1,2,-3]');
    put16(m, 0x1D, 0);
    put16(m, 0x1F, 0);
    put16(m, 0x21, 0);
    [x, y, z] = await f.readGyro();
    checkTrue('offset subtracted', x === -1 && y === -2 && z === 3);
    put16(m, 0x1D, 144);
    put16(m, 0x1F, -72);
    put16(m, 0x21, 29);
    const off = await f.calibrate(3);
    checkTrue('calibrate stores the mean rate', near(off[0], 144 / 14.375) && near(off[1], -72 / 14.375) && near(off[2], 29 / 14.375));
    checkTrue('calibrated rate reads zero', (await f.readGyro()).every((v) => near(v, 0)));
    checkTrue('readRaw ignores the offset', JSON.stringify(await f.readRaw()) === '[144,-72,29]');
    await rejects('calibrate(0) rejected', () => f.calibrate(0), RangeError);

    // interrupt
    m = new I2CConnectionMock();
    f = new ITG3200Full(m);
    await f.init();
    await f.configureInterrupt(true, true, false, false);
    checkTrue('ACTL | OPEN', lastWrite(m, 0x17) === 0xC0);
    await f.configureInterrupt();
    checkTrue('defaults: latch + any-read clear', lastWrite(m, 0x17) === 0x30);
    await f.enableInterrupt(ITG3200Full.SOURCE_DATA_READY);
    checkTrue('RAW_RDY_EN set, pin config kept', lastWrite(m, 0x17) === 0x31);
    await f.enableInterrupt(ITG3200Full.SOURCE_PLL_READY);
    checkTrue('ITG_RDY_EN set', lastWrite(m, 0x17) === 0x35);
    await f.disableInterrupt(ITG3200Full.SOURCE_DATA_READY);
    checkTrue('RAW_RDY_EN cleared', lastWrite(m, 0x17) === 0x34);
    await f.configureInterrupt(false, false, true, false);
    checkTrue('enable bits survive configureInterrupt', lastWrite(m, 0x17) === 0x24);
    m.setRegister(0x1A, [0x05]);
    checkTrue('pollInterrupt mask', (await f.pollInterrupt()) === 0x05);
    m.setRegister(0x1A, [0x00]);
    checkTrue('pollInterrupt clear', (await f.pollInterrupt()) === 0);
    await rejects('enableInterrupt rejects other bits', () => f.enableInterrupt(0x02), RangeError);

    // onInterrupt with a fake pin
    const handlers = [];
    m.intPin = { onEdge: async (h, edge) => handlers.push([h, edge]), offEdge: async () => handlers.pop() };
    let got = -1;
    await f.onInterrupt((s) => { got = s; });
    checkTrue('onInterrupt subscribes on the rising edge', handlers.length === 1 && handlers[0][1] === 'rising');
    checkTrue('onInterrupt enables data ready with push-pull active-high latch', (lastWrite(m, 0x17) & 0xF1) === 0x31);
    m.setRegister(0x1A, [0x01]);
    await handlers[0][0]();
    checkTrue('edge handler delivers the status', got === 0x01);
    await f.offInterrupt();
    checkTrue('offInterrupt unsubscribes and disables', handlers.length === 0 && (lastWrite(m, 0x17) & 0x05) === 0);

    checkTrue('I2C_ADDRESS', ITG3200Minimal.I2C_ADDRESS === 0x68);

    console.log(`===DONE: ${passed} passed, ${failed} failed===`);
    process.exit(failed === 0 ? 0 : 1);
}

main().catch((e) => { console.error(e); process.exit(1); });
