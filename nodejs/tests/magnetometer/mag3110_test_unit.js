'use strict';
const { I2CConnectionMock } = require('../../packages/periph/src/connection/i2c_mock');
const { MAG3110Minimal, MAG3110Full, MAG3110Error } = require('../../packages/periph/src/chips/magnetometer/mag3110');

let passed = 0;
let failed = 0;

function checkTrue(label, condition) {
    if (condition) { console.log('PASS', label); passed++; }
    else { console.log('FAIL', label); failed++; }
}

async function rejects(fn, cls = Error) {
    try { await fn(); } catch (e) { return e instanceof cls; }
    return false;
}

const close = (a, b, tol = 1e-9) => Math.abs(a - b) <= tol;
const eq = (a, b) => JSON.stringify(a) === JSON.stringify(b);
const writesTo = (c, reg) => c.writes.map((w) => [...w]).filter((w) => w.length >= 2 && w[0] === reg).map((w) => w.slice(1));
const reg = (c, r) => c.registers.get(r) || 0;

function make(cls, who = 0xC4) {
    const c = new I2CConnectionMock();
    c.setRegister(0x07, [who]);
    const s = new cls(c);
    s._delay = async () => {};
    return [c, s];
}

function put(c, x, y, z, status = 0x0F) {
    c.setRegister(0x00, [status]);
    c.setRegister(0x01, [(x >> 8) & 0xFF, x & 0xFF, (y >> 8) & 0xFF, y & 0xFF, (z >> 8) & 0xFF, z & 0xFF]);
}

(async () => {
    {
        const [c, m] = make(MAG3110Minimal);
        checkTrue('constructor_no_bus_access', c.writes.length === 0);
        await m.init();
        checkTrue('init_ctrl2', eq(writesTo(c, 0x11), [[0x80]]));
        checkTrue('init_ctrl1', reg(c, 0x10) === 0x01);

        put(c, 4660, -1000, 10000);
        const r = await m.readField();
        checkTrue('read_converted', close(r.x, 466) && close(r.y, -100) && close(r.z, 1000));
        put(c, 32767, -32768, -1, 0x08);
        checkTrue('read_raw_limits', eq(await m.readRaw(), { x: 32767, y: -32768, z: -1 }));
        put(c, 0, 0, 0, 0x07);
        checkTrue('zyxdr_timeout', await rejects(() => m.readField(), MAG3110Error));
    }

    {
        const [, m] = make(MAG3110Minimal, 0x48);
        checkTrue('wrong_who_am_i', await rejects(() => m.init(), MAG3110Error));
    }

    {
        const [c, f] = make(MAG3110Full);
        await f.init();
        checkTrue('who_am_i', (await f.whoAmI()) === 0xC4);

        c.writes.length = 0;
        await f.setRate(0.63, 32);
        checkTrue('set_rate_standby_then_0xC9', eq(writesTo(c, 0x10), [[0x00], [0xC9]]));
        const rate = await f.getRate();
        checkTrue('get_rate', close(rate.odrHz, 0.625) && rate.oversampling === 32);
        checkTrue('rate_timeout', f._timeoutMs >= 3200);
        await f.setRate(5, 128);
        checkTrue('set_rate_nearest', reg(c, 0x10) === ((1 << 5) | (3 << 3) | 0x01));
        checkTrue('set_rate_bad_osr', await rejects(() => f.setRate(10, 48), RangeError));
        checkTrue('set_rate_bad_odr', await rejects(() => f.setRate(0), RangeError));
        await f.setRate(80);
        checkTrue('set_rate_80', reg(c, 0x10) === 0x01);

        await f.standby();
        checkTrue('standby', (reg(c, 0x10) & 0x01) === 0);
        await f.active();
        checkTrue('active', (reg(c, 0x10) & 0x01) === 1);

        put(c, 100, 200, 300, 0x08);
        c.writes.length = 0;
        const t = await f.trigger();
        const w = writesTo(c, 0x10);
        checkTrue('trigger_tm', eq(w[w.length - 1], [0x02]));
        checkTrue('trigger_value', close(t.x, 10) && close(t.y, 20) && close(t.z, 30));
        await f.active();

        await f.setFastRead(true);
        checkTrue('fast_read_bit', reg(c, 0x10) === 0x05);
        c.setRegister(0x00, [0x08]);
        c.setRegister(0x01, [0x12, 0xFE, 0x7F]); // FR: the burst skips the LSB registers
        checkTrue('fast_read_raw', eq(await f.readRaw(), { x: 0x12 * 256, y: -2 * 256, z: 0x7F * 256 }));
        await f.setFastRead(false);
        checkTrue('fast_read_off', reg(c, 0x10) === 0x01);

        await f.setRawMode(true);
        checkTrue('raw_on', reg(c, 0x11) === 0xA0);
        await f.setRawMode(false);
        checkTrue('raw_off', reg(c, 0x11) === 0x80);

        c.writes.length = 0;
        await f.setOffsets(1000, -1, -10000);
        checkTrue('set_offsets_bytes', eq([...c.writes[c.writes.length - 1]], [0x09, 0x07, 0xD0, 0xFF, 0xFE, 0xB1, 0xE0]));
        checkTrue('get_offsets', eq(await f.getOffsets(), { x: 1000, y: -1, z: -10000 }));
        checkTrue('set_offsets_range', await rejects(() => f.setOffsets(10001, 0, 0), RangeError));

        put(c, 300, -50, 21, 0x08);
        c.writes.length = 0;
        checkTrue('calibrate_offsets', eq(await f.calibrateOffsets(3), { x: 300, y: -50, z: 21 }));
        checkTrue('calibrate_raw_mode', eq(writesTo(c, 0x11), [[0xA0], [0x80]]));
        checkTrue('calibrate_stored', eq(await f.getOffsets(), { x: 300, y: -50, z: 21 }));
        checkTrue('calibrate_samples', await rejects(() => f.calibrateOffsets(0), RangeError));

        c.setRegister(0x0F, [0xF6]);
        checkTrue('temperature', (await f.readTemperature()) === -10);
        c.setRegister(0x00, [0x88]);
        checkTrue('read_status', (await f.readStatus()) === 0x88);
        checkTrue('poll_interrupt_true', (await f.pollInterrupt()) === true);
        c.setRegister(0x00, [0x07]);
        checkTrue('poll_interrupt_false', (await f.pollInterrupt()) === false);

        c.writes.length = 0;
        checkTrue('sensor_reset_timeout', await rejects(() => f.sensorReset(), MAG3110Error));
        checkTrue('sensor_reset_write', eq(writesTo(c, 0x11)[0], [0x90]));

        let hok = true;
        for (const [x, y, want] of [[100, 0, 0], [0, 100, 90], [-100, 0, 180], [0, -100, 270]]) {
            put(c, x, y, 0, 0x08);
            hok = hok && close(await f.heading(), want, 1e-6);
        }
        checkTrue('heading', hok);
    }

    {
        const [c, f] = make(MAG3110Full);
        let handler = null;
        c.intPin = {
            onEdge: async (h) => { handler = h; },
            offEdge: async () => { handler = null; },
        };
        await f.init();
        const got = [];
        await f.onInterrupt((x, y, z) => got.push([x, y, z]));
        checkTrue('interrupt_subscribed', handler !== null);
        put(c, 10, 20, 30, 0x08);
        await handler();
        checkTrue('interrupt_callback', got.length === 1 && close(got[0][0], 1) && close(got[0][2], 3));
        await f.offInterrupt();
        checkTrue('interrupt_off', handler === null);
    }

    {
        const [c, f] = make(MAG3110Full);
        await f.init();
        await f.setRate(80);
        put(c, 10, 20, 30, 0x08);
        const got = [];
        await f.onInterrupt((x, y, z) => got.push([x, y, z]));
        await new Promise((resolve) => setTimeout(resolve, 60));
        await f.offInterrupt();
        checkTrue('interrupt_polling', got.length >= 1 && close(got[0][1], 2));
    }

    console.log(`===DONE: ${passed} passed, ${failed} failed===`);
    process.exit(failed === 0 ? 0 : 1);
})().catch((err) => { console.error(err); process.exit(1); });
