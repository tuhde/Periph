'use strict';

const { I2CConnection } = require('../../packages/periph/src/connection/i2c');
const { MLX90632Minimal, MLX90632Full } = require('../../packages/periph/src/chips/temperature/mlx90632');

const I2C_BUS  = parseInt(process.env.I2C_BUS  || '1', 10);
const I2C_ADDR = parseInt(process.env.I2C_ADDR || '0x3A', 16);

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

async function main() {
    const connection = new I2CConnection(I2C_BUS, I2C_ADDR, null, null, 2);
    const minimal = new MLX90632Minimal(connection);
    await minimal.init();
    let r = await minimal.read();
    checkTrue('minimal_read', r.ambientC > -20 && r.ambientC < 85 && r.objectC > -40 && r.objectC < 200);

    const sensor = new MLX90632Full(connection);
    await sensor.init();
    const status = await sensor.readRegister(0x3FFF);
    checkTrue('brown_out_set', (status & 0x0100) !== 0);
    checkTrue('eeprom_idle', (status & 0x0200) === 0);
    const code = await sensor.productCode();
    checkTrue('product_code', code !== 0 && code !== 0xFFFF);
    const id = await sensor.chipId();
    checkTrue('chip_id', id.length === 3 && id.some((w) => w !== 0 && w !== 0xFFFF));
    const o = await sensor.readObject();
    checkTrue('read_object', o > -40 && o < 200);
    const a = await sensor.readAmbient();
    checkTrue('read_ambient', a > -20 && a < 85);
    checkTrue('read_raw', (await sensor.readRaw()).length === 6);
    checkTrue('cycle_position', [1, 2].includes(await sensor.cyclePosition()));
    await sensor.clearNewData();
    checkTrue('new_data_cleared', (await sensor.newData()) === false);
    await sleep(2500);
    checkTrue('new_data_set', (await sensor.newData()) === true);

    sensor.setEmissivity(0.95);
    checkTrue('emissivity_set', sensor.getEmissivity() === 0.95);
    sensor.setEmissivity(1.0);
    let threw = false;
    try { sensor.setEmissivity(0); } catch (e) { threw = e instanceof RangeError; }
    checkTrue('emissivity_range', threw);

    await sensor.setMode('step');
    checkTrue('mode_step', ((await sensor.readRegister(0x3001)) & 6) === 4);
    r = await sensor.measureOnce();
    checkTrue('measure_once', r.objectC > -40 && r.objectC < 200 && r.ambientC > -20 && r.ambientC < 85);
    await sensor.setMode('continuous');
    const control = await sensor.readRegister(0x3001);
    checkTrue('mode_continuous', (control & 6) === 6);
    checkTrue('mode_invalid', await rejects(() => sensor.setMode('fast'), RangeError));

    checkTrue('refresh_rate', [0.5, 1, 2, 4, 8, 16, 32, 64].includes(await sensor.getRefreshRate()));
    checkTrue('refresh_rate_guard', await rejects(() => sensor.setRefreshRate(2)));
    checkTrue('write_register_eeprom', await rejects(() => sensor.writeRegister(0x24D5, 0), RangeError));
    await sensor.writeRegister(0x3001, control);
    checkTrue('write_register', (await sensor.readRegister(0x3001)) === control);

    await sensor.softReset();
    checkTrue('soft_reset', ((await sensor.readRegister(0x3FFF)) & 0x0100) !== 0);
    const after = await sensor.readAmbient();
    checkTrue('after_reset', after > -20 && after < 85);

    await connection.close();
    console.log(`===DONE: ${passed} passed, ${failed} failed===`);
    process.exit(failed === 0 ? 0 : 1);
}

main().catch(err => { console.error(err); process.exit(1); });
