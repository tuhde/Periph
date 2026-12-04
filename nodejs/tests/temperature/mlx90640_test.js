'use strict';

const { I2CConnection } = require('../../packages/periph/src/connection/i2c');
const { MLX90640Minimal, MLX90640Full } = require('../../packages/periph/src/chips/temperature/mlx90640');

const I2C_BUS  = parseInt(process.env.I2C_BUS  || '1', 10);
const I2C_ADDR = parseInt(process.env.I2C_ADDR || '0x33', 16);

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

const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
const plausible = (v) => v.every((t) => Number.isNaN(t) || (t >= -40 && t <= 300));
const validCount = (v) => v.filter((t) => !Number.isNaN(t)).length;

async function main() {
    const connection = new I2CConnection(I2C_BUS, I2C_ADDR, null, null, 2);
    const minimal = new MLX90640Minimal(connection);
    await minimal.init();
    let frame = await minimal.readFrame();
    checkTrue('frame', frame.length === 768 && plausible(frame) && validCount(frame) >= 760);
    const amb = await minimal.readAmbient();
    checkTrue('ambient', amb > -40 && amb < 85);

    const sensor = new MLX90640Full(connection);
    await sensor.init();
    const control = await sensor.readRegister(0x800D);
    checkTrue('control_chess', (control & 0x1000) !== 0);
    const a = await sensor.readSubpage();
    const b = await sensor.readSubpage();
    checkTrue('subpages_alternate', a.subpage !== b.subpage);
    const n = validCount(a.values);
    checkTrue('subpage_half_valid', n >= 380 && n <= 384);
    const px = await sensor.readPixel(12, 16);
    checkTrue('read_pixel', px > -40 && px < 300);
    checkTrue('read_pixel_range', await rejects(() => sensor.readPixel(0, 32), RangeError));
    const raw = await sensor.readRaw();
    checkTrue('read_raw', raw.length === 832 && raw[778] !== 0);

    await sensor.clearDataReady();
    checkTrue('data_ready_cleared', !(await sensor.dataReady()));
    await sleep(1200);
    checkTrue('data_ready_set', await sensor.dataReady());

    await sensor.setRefreshRate(4);
    checkTrue('refresh_rate', (await sensor.getRefreshRate()) === 4);
    checkTrue('refresh_rate_invalid', await rejects(() => sensor.setRefreshRate(3), RangeError));
    await sensor.setResolution(19);
    checkTrue('resolution', (await sensor.getResolution()) === 19);
    checkTrue('frame_19bit', plausible(await sensor.readFrame()));
    await sensor.setResolution(18);
    await sensor.setSubpageMode('subpage1');
    checkTrue('subpage_mode_reg', ((await sensor.readRegister(0x800D)) & 0x0079) === 0x0019);
    await sensor.clearDataReady();
    await sleep(600);
    checkTrue('subpage_repeat', (await sensor.readSubpage()).subpage === 1 && (await sensor.readSubpage()).subpage === 1);
    await sensor.setSubpageMode('alternate');
    await sensor.setChessMode(false);
    checkTrue('interleaved', ((await sensor.readRegister(0x800D)) & 0x1000) === 0);
    await sensor.setChessMode(true);

    sensor.setEmissivity(0.95);
    checkTrue('emissivity_get', sensor.getEmissivity() === 0.95);
    checkTrue('emissivity_range', await rejects(async () => sensor.setEmissivity(0), RangeError));
    sensor.setEmissivity(1.0);
    sensor.setReflectedTemperature(20);
    checkTrue('reflected_frame', plausible(await sensor.readFrame()));
    sensor.setReflectedTemperature(null);

    checkTrue('bad_pixels_few', sensor.badPixels().length <= 8);
    sensor.correctBadPixels(true);
    frame = await sensor.readFrame();
    checkTrue('corrected_frame_valid', validCount(frame) === 768);
    sensor.correctBadPixels(false);

    checkTrue('i2c_address_guard', await rejects(() => sensor.setI2cAddress(0x34)));
    checkTrue('write_register_eeprom', await rejects(() => sensor.writeRegister(0x240C, 0x1901), RangeError));
    await sensor.writeRegister(0x800D, control);
    checkTrue('write_register', (await sensor.readRegister(0x800D)) === control);

    await connection.close();
    console.log(`===DONE: ${passed} passed, ${failed} failed===`);
    process.exit(failed === 0 ? 0 : 1);
}

main().catch((err) => { console.error(err); process.exit(1); });
