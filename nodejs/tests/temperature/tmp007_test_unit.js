'use strict';
const { I2CConnectionMock } = require('../../packages/periph/src/connection/i2c_mock');
const { TMP007Minimal, TMP007Full } = require('../../packages/periph/src/chips/temperature/tmp007');

let passed = 0;
let failed = 0;

function checkTrue(label, condition) {
    if (condition) { console.log('PASS', label); passed++; }
    else { console.log('FAIL', label); failed++; }
}

function near(a, b, tol = 1e-12) { return Math.abs(a - b) <= tol; }

async function rejects(label, fn, type) {
    try {
        await fn();
        checkTrue(label, false);
    } catch (e) {
        checkTrue(label, !type || e instanceof type);
    }
}

// Pointer-addressed 16-bit register file: the TMP007 registers are consecutive
// words, which would overlap in the shared byte-slot mock.
class PointerMock extends I2CConnectionMock {
    constructor() {
        super();
        this.words = new Map([[0x1F, 0x0078], [0x02, 0x1140], [0x04, 0x4000], [0x05, 0x0000]]);
    }

    async write(data) {
        const buf = Buffer.from(data);
        this.writes.push(buf);
        if (buf.length === 3) this.words.set(buf[0], (buf[1] << 8) | buf[2]);
    }

    async writeRead(data, n) {
        this.writes.push(Buffer.from(data));
        const w = this.words.get(data[0]) || 0;
        return Buffer.from([(w >> 8) & 0xFF, w & 0xFF]).subarray(0, n);
    }

    last(reg) {
        for (let i = this.writes.length - 1; i >= 0; i--) {
            const w = this.writes[i];
            if (w.length === 3 && w[0] === reg) return (w[1] << 8) | w[2];
        }
        return -1;
    }
}

async function main() {
    // Minimal
    let m = new PointerMock();
    let s = new TMP007Minimal(m);
    checkTrue('constructor makes no bus access', m.writes.length === 0);
    await s.init();
    checkTrue('init reads the device ID only', m.writes.length === 1 && m.writes[0][0] === 0x1F);
    m.words.set(0x03, 0x0C80);
    checkTrue('tobj 25 degC', near(await s.objectTemperature(), 25));
    m.words.set(0x03, 0x3200);
    checkTrue('tobj 100 degC', near(await s.objectTemperature(), 100));
    m.words.set(0x03, 0xE000);
    checkTrue('tobj negative', near(await s.objectTemperature(), -64));
    m.words.set(0x03, 0xFFFC);
    checkTrue('tobj minus one LSB', near(await s.objectTemperature(), -0.03125));
    m.words.set(0x03, 0x3201);
    await rejects('nDV throws', () => s.objectTemperature(), Error);
    m.words.set(0x01, 0x0C80);
    checkTrue('tdie 25 degC', near(await s.dieTemperature(), 25));
    m.words.set(0x01, 0xF300);
    checkTrue('tdie negative', near(await s.dieTemperature(), -26));
    const bad = new PointerMock();
    bad.words.set(0x1F, 0);
    await rejects('wrong device ID throws', () => new TMP007Minimal(bad).init(), Error);

    // Full
    m = new PointerMock();
    let f = new TMP007Full(m);
    await f.init();
    checkTrue('deviceId', (await f.deviceId()) === 0x0078);
    m.words.set(0x03, 0x3200);
    m.words.set(0x01, 0x1900);
    m.words.set(0x00, 0x0100);
    checkTrue('raw object', (await f.objectTemperatureRaw()) === 0x0C80);
    checkTrue('raw die', (await f.dieTemperatureRaw()) === 0x0640);
    checkTrue('sensor voltage', near(await f.sensorVoltage(), 256 * 156.25e-9));
    m.words.set(0x00, 0xFF00);
    checkTrue('sensor voltage negative', near(await f.sensorVoltage(), -256 * 156.25e-9));
    checkTrue('dataValid', await f.dataValid());
    m.words.set(0x03, 0x3201);
    checkTrue('data invalid', !(await f.dataValid()));
    checkTrue('dataReady set', await f.dataReady());
    m.words.set(0x04, 0x0000);
    checkTrue('dataReady clear', !(await f.dataReady()));
    m.words.set(0x04, 0xE200);
    checkTrue('readStatus', (await f.readStatus()) === 0xE200);

    m.words.set(0x02, 0x1140);
    await f.setConversionRate(3);
    checkTrue('rate 3 write', m.last(0x02) === (0x1140 | (3 << 9)));
    checkTrue('conversion time 2.01', (await f.conversionTime()) === 2.01);
    await f.setConversionRate(7);
    checkTrue('rate 7 replaces old bits', m.last(0x02) === (0x1140 | (7 << 9)));
    checkTrue('conversion time 4.0', (await f.conversionTime()) === 4.0);
    await rejects('rate 8 rejected', () => f.setConversionRate(8), RangeError);
    await f.setTransientCorrection(false);
    checkTrue('TC off keeps MOD', (m.last(0x02) & 0x0040) === 0 && (m.last(0x02) & 0x1000) !== 0);
    await f.setTransientCorrection(true);
    checkTrue('TC on', (m.last(0x02) & 0x0040) === 0x0040);
    await f.setAlertMode(true);
    checkTrue('comparator mode', (m.last(0x02) & 0x0020) === 0x0020);
    await f.setAlertMode(false);
    checkTrue('interrupt mode', (m.last(0x02) & 0x0020) === 0);
    await f.powerDown();
    checkTrue('power down clears MOD', (m.last(0x02) & 0x1000) === 0);
    await f.powerUp();
    checkTrue('power up sets MOD', (m.last(0x02) & 0x1000) === 0x1000);
    checkTrue('CONFIG write keeps ALRTEN', (m.last(0x02) & 0x0100) === 0x0100);
    m.writes.length = 0;
    await f.reset();
    checkTrue('reset writes RST', m.writes[0].toString('hex') === '028000');
    checkTrue('reset re-checks the ID', m.writes[m.writes.length - 1][0] === 0x1F);

    await f.setObjectLimits(20, 40);
    checkTrue('object limit encoding', m.last(0x07) === (40 << 6) && m.last(0x06) === (80 << 6));
    checkTrue('getObjectLimits', JSON.stringify(await f.getObjectLimits()) === '[20,40]');
    await f.setDieLimits(-10, 85.5);
    checkTrue('die limit encoding', m.last(0x09) === ((-20 & 0x3FF) << 6) && m.last(0x08) === (171 << 6));
    checkTrue('getDieLimits', JSON.stringify(await f.getDieLimits()) === '[-10,85.5]');
    await f.setObjectLimits(-300, 300);
    checkTrue('limits clamped', JSON.stringify(await f.getObjectLimits()) === '[-256,255.5]');
    await f.setObjectLimits(0.24, 0.26);
    checkTrue('limits rounded', JSON.stringify(await f.getObjectLimits()) === '[0,0.5]');

    for (const [r, v] of [[0x0A, 0x260E], [0x0B, 0x0106], [0x0C, 0xFF9B], [0x0D, 0xFF3A], [0x0E, 0xFF71],
        [0x0F, 0x0553], [0x10, 0x0000], [0x11, 0x0034], [0x12, 0x0000]]) m.words.set(r, v);
    let co = await f.getCoefficients();
    checkTrue('coefficient keys', Object.keys(co).sort().join() === 'A1,A2,B0,B1,B2,C2,S0,TC0,TC1');
    checkTrue('coef S0', near(co.S0, 0x260E * 4.5475e-18, 1e-24));
    checkTrue('coef A2 signed', near(co.A2, -101 * 5.96e-08, 1e-15));
    checkTrue('coef B0 signed', near(co.B0, -198 * 1.5625e-07, 1e-15));
    checkTrue('coef TC0', near(co.TC0, 52 * 5e-06, 1e-15));
    m.words.set(0x10, 0xFFF0);
    co = await f.getCoefficients();
    checkTrue('coef C2 12-bit signed', near(co.C2, -4.768e-02, 1e-12));
    await f.setCoefficients({ A1: 0.001, C2: -0.0477 });
    checkTrue('set A1', m.last(0x0B) === Math.round(0.001 / 3.815e-06));
    checkTrue('set C2 in bits 15:4', m.last(0x10) === ((-1 & 0xFFF) << 4));
    await rejects('unknown coefficient rejected', () => f.setCoefficients({ X1: 1 }), RangeError);

    m.words.set(0x05, 0x0000);
    await f.enableInterrupt(TMP007Full.SOURCE_OBJECT_HIGH);
    checkTrue('enable sets ALRTEN and source', m.last(0x05) === 0xA000);
    await f.enableInterrupt(TMP007Full.SOURCE_OBJECT_LOW | TMP007Full.SOURCE_DATA_INVALID);
    checkTrue('enable combination', m.last(0x05) === 0xB200);
    await f.disableInterrupt(TMP007Full.SOURCE_OBJECT_HIGH);
    checkTrue('disable clears the source only', m.last(0x05) === 0x9200);
    for (const bad2 of [0, 0x0001, 0x8000]) {
        await rejects(`bad source ${bad2} rejected`, () => f.enableInterrupt(bad2), RangeError);
    }
    m.words.set(0x04, 0xA000);
    checkTrue('pollInterrupt', (await f.pollInterrupt()) === 0xA000);

    const handlers = [];
    m.intPin = { onEdge: async (h, edge) => handlers.push([h, edge]), offEdge: async () => handlers.pop() };
    let got = -1;
    await f.onInterrupt((st) => { got = st; });
    checkTrue('onInterrupt subscribes on the falling edge', handlers.length === 1 && handlers[0][1] === 'falling');
    await handlers[0][0]();
    checkTrue('edge handler delivers the status', got === 0xA000);
    await f.offInterrupt();
    checkTrue('offInterrupt unsubscribes', handlers.length === 0);

    checkTrue('I2C_ADDRESS', TMP007Minimal.I2C_ADDRESS === 0x40);

    console.log(`===DONE: ${passed} passed, ${failed} failed===`);
    process.exit(failed === 0 ? 0 : 1);
}

main().catch((e) => { console.error(e); process.exit(1); });
