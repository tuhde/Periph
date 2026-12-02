'use strict';
const { I2CConnectionMock } = require('../../packages/periph/src/connection/i2c_mock');
const { AK8975Minimal, AK8975Full, AK8975Error } = require('../../packages/periph/src/chips/magnetometer/ak8975');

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
const writes = (c) => c.writes.map((w) => [...w]);

function make(cls, asa = [128, 128, 128], wia = 0x48) {
    const c = new I2CConnectionMock();
    c.setRegister(0x00, [wia]);
    c.setRegister(0x10, asa);
    const s = new cls(c);
    s._delay = async (ms) => { s._elapsed += ms; };
    return [c, s];
}

function put(c, x, y, z, st1 = 0x01, st2 = 0x00) {
    c.setRegister(0x02, [st1]);
    c.setRegister(0x03, [x & 0xFF, (x >> 8) & 0xFF, y & 0xFF, (y >> 8) & 0xFF, z & 0xFF, (z >> 8) & 0xFF, st2]);
}

(async () => {
    {
        const [c, m] = make(AK8975Minimal, [128, 160, 96]);
        checkTrue('constructor_no_bus_access', c.writes.length === 0);
        await m.init();
        checkTrue('init_sequence', eq(writes(c).filter((w) => w.length === 2 && w[0] === 0x0A), [[0x0A, 0x00], [0x0A, 0x0F], [0x0A, 0x00]]));

        put(c, 100, -200, 1000);
        c.writes.length = 0;
        const r = await m.readField();
        checkTrue('read_starts_single', eq([...c.writes[0]], [0x0A, 0x01]));
        checkTrue('read_adjusted', close(r.x, 30) && close(r.y, -200 * 1.125 * 0.3) && close(r.z, 1000 * 0.875 * 0.3));
        put(c, 0x0FFF, 1, -1);
        checkTrue('datasheet_max', close((await m.readField()).x, 4095 * 0.3));
        put(c, 0, 0, 0, 1, 0x08);
        checkTrue('hofl_rejects', await rejects(() => m.readField(), AK8975Error));
        put(c, 0, 0, 0, 1, 0x04);
        checkTrue('derr_rejects', await rejects(() => m.readField(), AK8975Error));
        put(c, 0, 0, 0, 0, 0);
        checkTrue('drdy_timeout', await rejects(() => m.readField(), AK8975Error));
    }

    {
        const [, m] = make(AK8975Minimal, [128, 128, 128], 0x49);
        checkTrue('wrong_wia', await rejects(() => m.init(), AK8975Error));
    }

    {
        const [c, f] = make(AK8975Full, [130, 128, 126]);
        await f.init();
        checkTrue('sensitivity', eq(f.readSensitivity(), [130, 128, 126]));
        c.setRegister(0x01, [0x5A]);
        checkTrue('identity', (await f.whoAmI()) === 0x48 && (await f.info()) === 0x5A);
        put(c, 10, 20, 30);
        checkTrue('read_raw', eq(await f.readRaw(), { x: 10, y: 20, z: 30 }));
        f.setOffset(1, 2, -3);
        checkTrue('offset_roundtrip', eq(f.getOffset(), [1, 2, -3]));
        put(c, 100, 100, 100);
        const r = await f.readField();
        checkTrue('offset_subtracted', close(r.x, 100 * (1 + 2 * 0.5 / 128) * 0.3 - 1) && close(r.y, 100 * 0.3 - 2) && close(r.z, 100 * (1 - 2 * 0.5 / 128) * 0.3 + 3));
        f.setOffset(0, 0, 0);

        put(c, 0, 0, 0, 1, 0x0C);
        checkTrue('status_all', eq(await f.readStatus(), { drdy: true, hofl: true, derr: true }));
        put(c, 0, 0, 0, 0, 0);
        checkTrue('status_idle', eq(await f.readStatus(), { drdy: false, hofl: false, derr: false }) && !(await f.pollInterrupt()));
        put(c, 0, 0, 0);
        checkTrue('poll_interrupt', (await f.pollInterrupt()) === true);
    }

    {
        const [c, f] = make(AK8975Full);
        await f.init();
        for (const [x, y, d, want] of [[100, 0, 0, 0], [0, 100, 0, 90], [-100, 0, 0, 180], [0, -100, 0, 270], [0, -100, 10, 280], [100, 0, -10, 350]]) {
            put(c, x, y, 0);
            checkTrue(`heading_${x}_${y}_${d}`, close(await f.heading(d), want));
        }

        put(c, 10, -20, -500);
        c.writes.length = 0;
        const st = await f.selfTest();
        checkTrue('self_test_pass', st.passed && st.x === 10 && st.z === -500);
        checkTrue('self_test_sequence', eq(writes(c).filter((w) => w.length === 2 && (w[0] === 0x0A || w[0] === 0x0C)), [[0x0A, 0x00], [0x0C, 0x40], [0x0A, 0x08], [0x0C, 0x00]]));
        put(c, 10, -20, -200);
        checkTrue('self_test_z_fail', (await f.selfTest()).passed === false);
        put(c, 101, 0, -500);
        checkTrue('self_test_x_fail', (await f.selfTest()).passed === false);
        put(c, 0, 0, -500, 1, 0x08);
        checkTrue('self_test_overflow', await rejects(() => f.selfTest(), AK8975Error));
        checkTrue('self_test_clears_astc', eq([...c.writes[c.writes.length - 1]], [0x0C, 0x00]));

        c.writes.length = 0;
        await f.powerDown();
        checkTrue('power_down', eq(writes(c), [[0x0A, 0x00]]));
        checkTrue('disable_requires_confirm', await rejects(() => f.disableI2c(false)));
        await f.disableI2c(true);
        checkTrue('disable_i2c', eq([...c.writes[c.writes.length - 1]], [0x0F, 0x1B]));

        put(c, 100, 50, 20);
        const off = await f.calibrate(0.05);
        checkTrue('calibrate_constant', close(off[0], 30) && close(off[1], 15) && close(off[2], 6) && eq(f.getOffset(), off));
        f.setOffset(0, 0, 0);
    }

    {
        const [c, f] = make(AK8975Full);
        await f.init();
        const got = [];
        f._callback = (x, y, z) => got.push([x, y, z]);
        put(c, 100, 0, 0);
        c.writes.length = 0;
        await f._handle();
        checkTrue('interrupt_delivers', got.length === 1 && close(got[0][0], 30));
        checkTrue('interrupt_restarts', eq([...c.writes[c.writes.length - 1]], [0x0A, 0x01]));
        f._callback = null;
    }

    console.log(`===DONE: ${passed} passed, ${failed} failed===`);
    process.exit(failed === 0 ? 0 : 1);
})().catch((err) => { console.error(err); process.exit(1); });
