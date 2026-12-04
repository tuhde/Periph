'use strict';
const { MLX90632Minimal, MLX90632Full, MLX90632Error } = require('../../packages/periph/src/chips/temperature/mlx90632');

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

const near = (a, b, tol) => Math.abs(a - b) < tol;

/** MLX90632 model: 16-bit words at 16-bit addresses, status/control side effects, EEPROM unlock. */
class WordConn {
    constructor() {
        this.words = new Map();
        this.unlocked = false;
        this.eeWrites = [];
        this.violation = false;
        this.resets = 0;
        this.socCount = 0;
        this.autoNewData = true;
        const s32 = [[0x240C, 0x00587F5B], [0x240E, 0x04A10289], [0x2410, -432392], [0x2412, 0x1E0F],
            [0x2424, 4859535], [0x2426, 5686508], [0x2428, 53855361], [0x242A, 42874149], [0x242C, -14556410]];
        for (const [a, v] of s32) this.s32(a, v);
        for (const [a, v] of [[0x242E, 9728], [0x242F, 10752], [0x2481, 16384], [0x2482, 0], [0x2405, 0x1111],
            [0x2406, 0x2222], [0x2407, 0x3333], [0x2409, 0x0105], [0x24E1, 0x820D], [0x24E2, 0x821D],
            [0x3001, 0x0006], [0x3FFF, 0]]) this.words.set(a, v);
    }
    s32(a, v) { this.words.set(a, v & 0xFFFF); this.words.set(a + 1, (v >>> 16) & 0xFFFF); }
    w(a) { return this.words.get(a) || 0; }
    setRam(n, vals) { vals.forEach((v, i) => this.words.set(0x4000 + n - 1 + i, v & 0xFFFF)); }
    async readReg(reg, n) {
        const out = Buffer.alloc(n);
        for (let i = 0; i < n / 2; i++) out.writeUInt16BE(this.w(reg + i), 2 * i);
        return out;
    }
    async writeReg(reg, data) {
        let v = (data[0] << 8) | data[1];
        if (reg === 0x3005) {
            if (v === 0x0006) { this.resets++; this.words.set(0x3001, 0x0006); this.words.set(0x3FFF, this.w(0x3FFF) & ~0x0100); }
            else if (v === 0x554C) this.unlocked = true;
            return;
        }
        if (reg >= 0x2400 && reg <= 0x24FF) {
            if (!this.unlocked || (this.w(0x3001) & 6)) this.violation = true;
            this.unlocked = false;
            this.eeWrites.push([reg, v]);
        } else if (reg === 0x3001 && (v & 0x0008)) {
            this.socCount++;
            v &= ~0x0008;
            if (this.autoNewData) this.words.set(0x3FFF, this.w(0x3FFF) | 1);
        }
        this.words.set(reg, v);
    }
}

const RAM6 = 19874;
const RAM9 = 23030;
const pre = (num, amb, ref, k) => ((num / 12) / (ref + k * amb / 12)) * 2 ** 19;
const AMB = pre(RAM6, RAM6, RAM9, 9.5);
const PR = 0x00587F5B / 256;
const TA_EXP = 0x1E0F / 256 + (AMB - PR) / (0x04A10289 / 2 ** 20) + (-432392 / 2 ** 44) * (AMB - PR) ** 2;
const TA_DUT = (AMB - 5686508 / 256) / (4859535 / 65536) + 25;
const FA = 53855361 / 2 ** 46;
function rawS(to, eps, fa) {
    const alpha = eps * fa * (1 + (-14556410 / 2 ** 36) * (to - 25) + (42874149 / 2 ** 36) * (TA_DUT - 25));
    const sto = alpha * ((to + 273.15) ** 4 - (TA_DUT + 273.15) ** 4);
    return sto / 2 ** 19 * 12 * (RAM9 + 10.5 * RAM6 / 12);
}

function make(cls, c) {
    const s = new cls(c);
    s._delay = async () => {};
    return s;
}

const setStatus = (c, pos) => c.words.set(0x3FFF, (c.w(0x3FFF) & ~0x7C) | 1 | (pos << 2));

(async () => {
    checkTrue('worked_example_amb', near(pre(22500, 22500, 23000, 9.5), 24086.738, 0.001));
    {
        const c = new WordConn();
        c.s32(0x240C, 0); c.s32(0x240E, 1 << 20); c.s32(0x2410, 0); c.s32(0x2412, 0);
        c.setRam(4, [0, 0, 22500, 0, 0, 23000]);
        const m = make(MLX90632Minimal, c);
        checkTrue('constructor_no_bus_access', c.w(0x3FFF) === 0);
        await m.init();
        c.words.set(0x3FFF, c.w(0x3FFF) | 5);
        checkTrue('worked_example_ambient', near((await m.read()).ambientC, 24086.738, 0.001));
    }

    const c = new WordConn();
    c.words.set(0x3FFF, 1);
    const m = make(MLX90632Minimal, c);
    await m.init();
    checkTrue('init_status', (c.w(0x3FFF) & 0x0100) !== 0 && (c.w(0x3FFF) & 1) === 0);
    checkTrue('constants_signed', near(m._pT, -432392 / 2 ** 44, 1e-20) && near(m._ga, -14556410 / 2 ** 36, 1e-15) && m._gb === 9.5 && m._ka === 10.5);
    const s1 = Math.trunc(rawS(36.6, 1, FA));
    const s2 = Math.trunc(rawS(60, 1, FA));
    c.setRam(4, [s1, s1 + 1, RAM6, s2, s2 + 1, RAM9]);
    setStatus(c, 1);
    let r = await m.read();
    checkTrue('object_round_trip_pos1', near(r.objectC, 36.6, 0.02));
    checkTrue('ambient_polynomial', near(r.ambientC, TA_EXP, 1e-9));
    checkTrue('read_clears_new_data', (c.w(0x3FFF) & 1) === 0);
    setStatus(c, 2);
    checkTrue('object_round_trip_pos2', near((await m.read()).objectC, 60, 0.02));
    c.autoNewData = false;
    checkTrue('new_data_timeout', await rejects(() => m.read(), MLX90632Error));
    {
        const b = new WordConn();
        b.words.set(0x3FFF, 0x0200);
        checkTrue('eeprom_busy_timeout', await rejects(() => make(MLX90632Minimal, b).init(), MLX90632Error));
    }

    const d = new WordConn();
    const f = make(MLX90632Full, d);
    await f.init();
    d.setRam(4, [s1, s1 + 1, RAM6, s1, s1 + 1, RAM9]);
    setStatus(d, 1);
    checkTrue('read_object', near(await f.readObject(), 36.6, 0.02));
    setStatus(d, 1);
    checkTrue('read_ambient', near(await f.readAmbient(), TA_EXP, 1e-9));
    const raw = await f.readRaw();
    checkTrue('read_raw', raw.length === 6 && raw[2] === RAM6 && raw[0] === s1);
    d.setRam(4, [-5]);
    checkTrue('read_raw_signed', (await f.readRaw())[0] === -5);
    setStatus(d, 2);
    checkTrue('new_data', (await f.newData()) === true);
    checkTrue('cycle_position', (await f.cyclePosition()) === 2);
    await f.clearNewData();
    checkTrue('clear_new_data', (await f.newData()) === false && (d.w(0x3FFF) & 0x0100) !== 0);

    checkTrue('emissivity_default', f.getEmissivity() === 1.0);
    let threw = false;
    try { f.setEmissivity(0.05); } catch (e) { threw = e instanceof RangeError; }
    checkTrue('emissivity_low', threw);
    f.setEmissivity(0.95);
    const se = Math.trunc(rawS(36.6, 0.95, FA));
    d.setRam(4, [se, se, RAM6, se, se, RAM9]);
    setStatus(d, 1);
    checkTrue('emissivity_applied', near(await f.readObject(), 36.6, 0.03));
    f.setEmissivity(1.0);

    for (const [name, bits] of [['halt', 0], ['sleep_step', 2], ['step', 4], ['continuous', 6]]) {
        await f.setMode(name);
        checkTrue(`mode_${name}`, (d.w(0x3001) & 6) === bits);
    }
    checkTrue('mode_invalid', await rejects(() => f.setMode('burst'), RangeError));

    await f.setMode('step');
    d.setRam(4, [s1, s1 + 1, RAM6, s1, s1 + 1, RAM9]);
    d.socCount = 0;
    r = await f.measureOnce();
    checkTrue('measure_once', d.socCount === 2 && near(r.objectC, 36.6, 0.02) && near(r.ambientC, TA_EXP, 1e-9) && (d.w(0x3001) & 6) === 4);

    await f.setMode('continuous');
    d.resets = 0;
    await f.setMeasurementType(true);
    checkTrue('ext_control', d.resets === 1 && ((d.w(0x3001) >> 4) & 0x1F) === 0x11 && (d.w(0x3001) & 6) === 6 && (d.w(0x3FFF) & 0x0100) !== 0);
    const sx = rawS(36.6, 1, FA / 2);
    const half = Math.trunc(sx / 2);
    d.setRam(52, [200, 100, RAM6, 50, 150, RAM9, half, Math.trunc(sx) - half - 100, 0]);
    d.words.set(0x3FFF, d.w(0x3FFF) | 1);
    r = await f.read();
    checkTrue('ext_read', near(r.objectC, 36.6, 0.02) && near(r.ambientC, TA_EXP, 1e-9));
    checkTrue('ext_read_raw', (await f.readRaw()).length === 9);
    await f.setMeasurementType(false);
    checkTrue('medical_type', ((d.w(0x3001) >> 4) & 0x1F) === 0 && (await f.readRaw()).length === 6);

    checkTrue('get_refresh_rate', (await f.getRefreshRate()) === 2);
    checkTrue('refresh_guard', await rejects(() => f.setRefreshRate(8)) && d.eeWrites.length === 0);
    checkTrue('refresh_invalid', await rejects(() => f.setRefreshRate(3, true), RangeError));
    await f.setRefreshRate(8, true);
    checkTrue('refresh_erase_then_write', JSON.stringify(d.eeWrites) === JSON.stringify([[0x24E1, 0], [0x24E1, 0x840D], [0x24E2, 0], [0x24E2, 0x841D]]) && !d.violation);
    checkTrue('refresh_after', (await f.getRefreshRate()) === 8 && (d.w(0x3001) & 6) === 6);
    d.eeWrites = [];
    await f.setRefreshRate(8, true);
    checkTrue('refresh_unchanged', d.eeWrites.length === 0);

    checkTrue('product_code', (await f.productCode()) === 0x0105);
    checkTrue('chip_id', JSON.stringify(await f.chipId()) === JSON.stringify([0x1111, 0x2222, 0x3333]));
    d.resets = 0;
    d.words.set(0x3001, 0x0116);
    await f.softReset();
    checkTrue('soft_reset', d.resets === 1 && d.w(0x3001) === 0x0006 && (d.w(0x3FFF) & 0x0100) !== 0);
    checkTrue('read_register', (await f.readRegister(0x2409)) === 0x0105);
    checkTrue('write_register_eeprom', await rejects(() => f.writeRegister(0x24C0, 1), RangeError));
    await f.writeRegister(0x25C0, 0x1234);
    checkTrue('write_register', d.w(0x25C0) === 0x1234);

    console.log(`===DONE: ${passed} passed, ${failed} failed===`);
    process.exit(failed === 0 ? 0 : 1);
})().catch((err) => { console.error(err); process.exit(1); });
