'use strict';
const { I2CConnectionMock } = require('../../packages/periph/src/connection/i2c_mock');
const { IST8310Minimal, IST8310Full, IST8310Error } = require('../../packages/periph/src/chips/magnetometer/ist8310');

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
const regWrites = (c) => c.writes.map((w) => [...w]).filter((w) => w.length === 2);
const last = (c) => [...c.writes[c.writes.length - 1]];

function make(cls, wai = 0x10, pin = null) {
    const c = new I2CConnectionMock();
    c.setRegister(0x00, [wai]);
    const s = new cls(c, pin);
    s._delay = async (ms) => { s._elapsed += ms; };
    return [c, s];
}

function put(c, x, y, z, stat1 = 0x01) {
    c.setRegister(0x02, [stat1]);
    c.setRegister(0x03, [x & 0xFF, (x >> 8) & 0xFF, y & 0xFF, (y >> 8) & 0xFF, z & 0xFF, (z >> 8) & 0xFF]);
}

(async () => {
    {
        const [c, m] = make(IST8310Minimal);
        checkTrue('constructor_no_bus_access', c.writes.length === 0);
        await m.init();
        checkTrue('init_defaults', eq(regWrites(c), [[0x41, 0x24], [0x42, 0xC0]]));

        put(c, 330, -660, 3300);
        c.writes.length = 0;
        const r = await m.readField();
        checkTrue('read_starts_single', eq([...c.writes[0]], [0x0A, 0x01]));
        checkTrue('read_converted', close(r.x, 100) && close(r.y, -200) && close(r.z, 1000));
        put(c, 32767, -32768, -1);
        const l = await m.readField();
        checkTrue('read_limits', close(l.x, 32767 / 3.3) && close(l.y, -32768 / 3.3) && close(l.z, -1 / 3.3));
        put(c, 0, 0, 0, 0x00);
        checkTrue('drdy_timeout', await rejects(() => m.readField(), IST8310Error));
    }

    {
        const [, m] = make(IST8310Minimal, 0x48);
        checkTrue('wrong_wai', await rejects(() => m.init(), IST8310Error));
    }

    {
        const [c, f] = make(IST8310Full);
        await f.init();
        checkTrue('who_am_i', (await f.whoAmI()) === 0x10);
        put(c, 10, 20, -30);
        checkTrue('read_raw', eq(await f.readRaw(), { x: 10, y: 20, z: -30 }));
        f.setOffset(1, 2, -3);
        checkTrue('get_offset', eq(f.getOffset(), [1, 2, -3]));
        put(c, 330, 330, 330);
        const r = await f.readField();
        checkTrue('offset_subtracted', close(r.x, 99) && close(r.y, 98) && close(r.z, 103));
        f.setOffset(0, 0, 0);

        c.setRegister(0x02, [0x00]);
        checkTrue('data_ready_false', (await f.dataReady()) === false && (await f.dataOverrun()) === false);
        c.setRegister(0x02, [0x02]);
        checkTrue('data_overrun_only', (await f.dataReady()) === false && (await f.dataOverrun()) === true);
        c.setRegister(0x02, [0x03]);
        checkTrue('data_ready_true', (await f.dataReady()) === true);

        await f.setAveraging(1, 1);
        checkTrue('avg_1_1', eq(last(c), [0x41, 0x00]));
        await f.setAveraging(16, 2);
        checkTrue('avg_16_2', eq(last(c), [0x41, 0x0C]));
        await f.setAveraging(4, 8);
        checkTrue('avg_4_8', eq(last(c), [0x41, 0x1A]));
        checkTrue('avg_invalid_xz', await rejects(() => f.setAveraging(3, 1), RangeError));
        checkTrue('avg_invalid_y', await rejects(() => f.setAveraging(1, 32), RangeError));

        c.writes.length = 0;
        await f.softReset();
        checkTrue('soft_reset', eq(regWrites(c), [[0x0B, 0x01], [0x41, 0x24], [0x42, 0xC0]]));
        checkTrue('reset_pin_missing', await rejects(() => f.resetPin()));

        const cases = [[100, 0, 0, 0], [0, 100, 0, 90], [-100, 0, 0, 180], [0, -100, 0, 270], [0, -100, 10, 280], [100, 0, -10, 350]];
        for (const [x, y, decl, want] of cases) {
            put(c, x, y, 0);
            checkTrue(`heading_${x}_${y}_${decl}`, close(await f.heading(decl), want, 1e-6));
        }

        put(c, 99, 33, 66);
        const off = await f.calibrate(0.05);
        checkTrue('calibrate_offset', close(off[0], 30, 1e-6) && close(off[1], 10, 1e-6) && close(off[2], 20, 1e-6));
        checkTrue('calibrate_stored', eq(f.getOffset(), off));
    }

    {
        const log = [];
        const pin = { set: async (v) => { log.push(v); } };
        const [c, f] = make(IST8310Full, 0x10, pin);
        await f.init();
        checkTrue('rst_pin_idle_high', eq(log, [true]));
        c.writes.length = 0;
        await f.resetPin();
        checkTrue('reset_pin_pulse', eq(log, [true, false, true]));
        checkTrue('reset_pin_defaults', eq(regWrites(c), [[0x41, 0x24], [0x42, 0xC0]]));
    }

    console.log(`===DONE: ${passed} passed, ${failed} failed===`);
    process.exit(failed === 0 ? 0 : 1);
})().catch((err) => { console.error(err); process.exit(1); });
