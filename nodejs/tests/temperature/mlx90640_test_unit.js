'use strict';
// Unit test for the MLX90640 — runs without hardware.
//
// The EEPROM holds the calibration words of datasheet Table 12 and every
// pixel word of pixel (12, 16); the RAM holds the input data of Table 11.
// The datasheet prints To = 80.36 °C for pixel (12, 16), but that number uses
// pix_OS_CP_SP1 = 21.63, an arithmetic slip (its formula gives 25.78); with the
// pixel's own subpage-0 compensation pixel the same steps give 80.153 °C.
const { MLX90640Minimal, MLX90640Full, MLX90640Error } = require('../../packages/periph/src/chips/temperature/mlx90640');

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

const near = (a, b, tol) => Math.abs(a - b) <= tol;

const CAL = [0x4210, 0xFFBB, 0x0202, 0xF202, 0xF2F2, 0xE2E2, 0xD1E1, 0xB1D1,
    0xF10F, 0xF00F, 0xE0EF, 0xE0EF, 0xE1E1, 0xF3F2, 0xF404, 0xE504,
    0x79A6, 0x2F44, 0xFFDD, 0x2210, 0x3333, 0x2233, 0xEF01, 0x9ACC,
    0xEEDC, 0x10FF, 0x2221, 0x3333, 0x2333, 0x0112, 0xEEFF, 0xBBDD,
    0x18EF, 0x2FF1, 0x5952, 0x9D68, 0x5454, 0x0994, 0x6956, 0x5354,
    0x2363, 0xE446, 0xFBB5, 0x044B, 0xF020, 0x9797, 0x9797, 0x2889];
const PIXEL_WORD = 0x08A0;
const FAILED = 5;
const OUTLIER = 100;
const EXAMPLE = 11 * 32 + 15;
const EXAMPLE_TO = 80.153;

/** MLX90640 model: 16-bit words at 16-bit addresses; clearing new_data makes the other subpage available. */
class WordConn {
    constructor() {
        this.words = new Map([[0x240C, 0x1901], [0x240F, 0xBE33], [0x800D, 0x1901], [0x8000, 0x0008]]);
        CAL.forEach((v, i) => this.words.set(0x2410 + i, v));
        for (let p = 0; p < 768; p++) { this.words.set(0x2440 + p, PIXEL_WORD); this.words.set(0x0400 + p, 609); }
        this.words.set(0x2440 + FAILED, 0);
        this.words.set(0x2440 + OUTLIER, PIXEL_WORD | 1);
        for (const [a, v] of [[0x0700, 0x4BF2], [0x0708, 0xFFCA], [0x070A, 0x1881], [0x0720, 0x06AF],
            [0x0728, 0xFFC8], [0x072A, 0xCCC5]]) this.words.set(a, v);
        this.autoNewData = true;
        this.maxRead = 0;
        this.wordWrites = [];
    }
    w(a) { return this.words.get(a) || 0; }
    ram() { return Array.from({ length: 832 }, (_, i) => { const v = this.w(0x0400 + i); return v & 0x8000 ? v - 0x10000 : v; }); }
    async readReg(reg, n) {
        this.maxRead = Math.max(this.maxRead, n);
        const out = Buffer.alloc(n);
        for (let i = 0; i < n / 2; i++) out.writeUInt16BE(this.w(reg + i), 2 * i);
        return out;
    }
    async writeReg(reg, data) {
        const v = (data[0] << 8) | data[1];
        this.wordWrites.push([reg, v]);
        if (reg === 0x8000) {
            const old = this.w(0x8000);
            if (!(v & 0x0008) && (old & 0x0008)) this.words.set(0x8000, ((old ^ 1) & 7) | (this.autoNewData ? 8 : 0));
            return;
        }
        this.words.set(reg, v);
    }
}

async function make(cls) {
    const c = new WordConn();
    const s = new cls(c);
    s._delay = async () => {};
    await s.init();
    return [c, s];
}

const eq = (a, b) => JSON.stringify(a) === JSON.stringify(b);

(async () => {
    {
        const c = new WordConn();
        const m = new MLX90640Minimal(c);
        checkTrue('constructor_no_bus_access', c.maxRead === 0 && c.wordWrites.length === 0);
        m._delay = async () => {};
        await m.init();
        checkTrue('init_chunked_no_writes', c.maxRead <= 64 && c.wordWrites.length === 0);
        const [vdd, ta] = m._vddTa(c.ram(), 0x1901);
        checkTrue('vdd_ta_example', near(vdd, 3.3186237, 1e-6) && near(ta, 39.184, 1e-3));
        checkTrue('vdd_ptat_params', m._kVdd === -3168 && m._vdd25 === -13056 && m._ktPtat === 42.25
            && m._vPtat25 === 12273 && m._alphaPtat === 9);
        const [off, alpha, kta, kv] = m._pixelParams(EXAMPLE);
        checkTrue('pixel_params_example', off === -75 && near(alpha, 1.26223312690854e-07, 1e-15) && kta === 0.005126953125 && kv === 0.5);
        checkTrue('gain_tgc_ksta', m._gainEe === 6383 && m._tgc === 1 && m._ksTa === -0.001953125 && m._resEe === 2);
        checkTrue('corner_temps', eq(m._ct, [-40, 0, 160, 320]) && near(m._ksTo[1], -0.00080108642578125, 1e-12));
        checkTrue('cp_params', eq(m._offsetCp, [-75, -77]) && near(m._alphaCp[0], 4.07453626394272e-09, 1e-18)
            && near(m._alphaCp[1], 3.85171006200835e-09, 1e-18) && m._ktaCp === 0.00457763671875 && m._kvCp === 0.5);
        checkTrue('il_chess', eq(m._ilChess, [1.25, 3, 0.125]) && m._calChess);

        const frame = await m.readFrame();
        checkTrue('frame_example_pixel', frame.length === 768 && near(frame[EXAMPLE], EXAMPLE_TO, 0.01));
        checkTrue('frame_failed_nan', Number.isNaN(frame[FAILED]) && frame.filter((t) => !Number.isNaN(t)).length === 767);
        checkTrue('frame_clears_new_data', c.wordWrites.filter(([r, v]) => r === 0x8000 && !(v & 8)).length === 2);
        checkTrue('frame_ram_chunked', c.maxRead <= 64);
        checkTrue('ambient', near(await m.readAmbient(), 39.184, 1e-3));
        c.autoNewData = false;
        c.words.set(0x8000, 0);
        checkTrue('new_data_timeout', await rejects(() => m.readFrame(), MLX90640Error));
    }

    {
        const [c, f] = await make(MLX90640Full);
        let r = await f.readSubpage();
        checkTrue('subpage0', r.subpage === 0 && Number.isNaN(r.values[EXAMPLE - 1]) && near(r.values[EXAMPLE], EXAMPLE_TO, 0.01));
        r = await f.readSubpage();
        checkTrue('subpage1', r.subpage === 1 && !Number.isNaN(r.values[EXAMPLE - 1]) && Number.isNaN(r.values[EXAMPLE]));
        checkTrue('read_pixel', near(await f.readPixel(11, 15), EXAMPLE_TO, 0.01));
        checkTrue('read_pixel_range', await rejects(() => f.readPixel(24, 0), RangeError));
        const raw = await f.readRaw();
        checkTrue('read_raw', raw.length === 832 && raw[810] === -13115 && raw[367] === 609);

        c.words.set(0x8000, 0x0009);
        checkTrue('data_ready_true', await f.dataReady());
        await f.clearDataReady();
        checkTrue('clear_data_ready', eq(c.wordWrites[c.wordWrites.length - 1], [0x8000, 0x0001]));
        c.words.set(0x8000, 0);
        checkTrue('data_ready_false', !(await f.dataReady()));

        await f.setRefreshRate(4);
        checkTrue('refresh_rate', c.w(0x800D) === 0x1981 && (await f.getRefreshRate()) === 4);
        checkTrue('refresh_rate_bad', await rejects(() => f.setRefreshRate(3), RangeError));
        await f.setRefreshRate(2);
        await f.setResolution(16);
        checkTrue('resolution', c.w(0x800D) === 0x1101 && (await f.getResolution()) === 16);
        checkTrue('resolution_correction', near(f._vddTa(c.ram(), c.w(0x800D))[0], (4 * -13115 + 13056) / -3168 + 3.3, 1e-9));
        checkTrue('resolution_bad', await rejects(() => f.setResolution(20), RangeError));
        await f.setResolution(18);
        await f.setChessMode(false);
        checkTrue('chess_off', c.w(0x800D) === 0x0901);
        await f.setChessMode(true);
        await f.setSubpageMode('subpage1');
        checkTrue('subpage1_mode', c.w(0x800D) === 0x1919);
        await f.setSubpageMode('subpage0');
        checkTrue('subpage0_mode', c.w(0x800D) === 0x1909);
        await f.setSubpageMode('alternate');
        checkTrue('alternate_mode', c.w(0x800D) === 0x1901);
        checkTrue('subpage_mode_bad', await rejects(() => f.setSubpageMode('both'), RangeError));

        checkTrue('emissivity_range', await rejects(async () => f.setEmissivity(0.05), RangeError)
            && await rejects(async () => f.setEmissivity(1.1), RangeError));
        f.setEmissivity(0.95);
        checkTrue('emissivity_get', f.getEmissivity() === 0.95);
        c.words.set(0x8000, 0x0008);
        r = await f.readSubpage();
        checkTrue('emissivity_raises_to', r.values[EXAMPLE] > EXAMPLE_TO + 0.5);
        f.setEmissivity(0.9);
        f.setReflectedTemperature(60);
        c.words.set(0x8000, 0x0008);
        const hot = (await f.readSubpage()).values[EXAMPLE];
        f.setReflectedTemperature(null);
        c.words.set(0x8000, 0x0008);
        const auto = (await f.readSubpage()).values[EXAMPLE];
        checkTrue('reflected_temperature', hot < auto);
        f.setEmissivity(1.0);

        c.words.set(0x8000, 0);
        await f.stepMeasurement();
        checkTrue('step_measurement', eq(c.wordWrites[c.wordWrites.length - 1], [0x8000, 0x0020]));

        checkTrue('bad_pixels', eq(f.badPixels(), [FAILED, OUTLIER]));
        c.words.set(0x8000, 0x0008);
        const plain = await f.readFrame();
        f.correctBadPixels(true);
        c.words.set(0x8000, 0x0008);
        const fixed = await f.readFrame();
        checkTrue('failed_corrected', near(fixed[FAILED], (plain[FAILED - 1] + plain[FAILED + 1] + plain[FAILED + 32]) / 3, 1e-9));
        checkTrue('outlier_corrected', !Number.isNaN(plain[OUTLIER])
            && near(fixed[OUTLIER], (plain[OUTLIER - 32] + plain[OUTLIER + 32] + plain[OUTLIER - 1] + plain[OUTLIER + 1]) / 4, 1e-9));
        f.correctBadPixels(false);

        checkTrue('i2c_address_guard', await rejects(() => f.setI2cAddress(0x34)));
        checkTrue('i2c_address_range', await rejects(() => f.setI2cAddress(0x80, true), RangeError));
        c.wordWrites.length = 0;
        await f.setI2cAddress(0x34, true);
        checkTrue('i2c_address_write', eq(c.wordWrites, [[0x240F, 0x0000], [0x240F, 0xBE34]]));

        checkTrue('read_register', (await f.readRegister(0x800D)) === 0x1901);
        await f.writeRegister(0x800D, 0x1981);
        checkTrue('write_register', c.w(0x800D) === 0x1981);
        checkTrue('write_register_eeprom', await rejects(() => f.writeRegister(0x2410, 0), RangeError));
        checkTrue('write_register_value', await rejects(() => f.writeRegister(0x800D, 0x10000), RangeError));
    }

    console.log(`===DONE: ${passed} passed, ${failed} failed===`);
    process.exit(failed === 0 ? 0 : 1);
})().catch((err) => { console.error(err); process.exit(1); });
