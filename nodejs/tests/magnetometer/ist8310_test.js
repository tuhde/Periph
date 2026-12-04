'use strict';

const { I2CConnection } = require('../../packages/periph/src/connection/i2c');
const { IST8310Full } = require('../../packages/periph/src/chips/magnetometer/ist8310');

const I2C_BUS  = parseInt(process.env.I2C_BUS  || '1', 10);
const I2C_ADDR = parseInt(process.env.I2C_ADDR || '0x0E', 16);

let passed = 0;
let failed = 0;

function checkTrue(label, condition) {
    if (condition) { console.log('PASS', label); passed++; }
    else { console.log('FAIL', label); failed++; }
}

async function main() {
    const connection = new I2CConnection(I2C_BUS, I2C_ADDR);
    const sensor = new IST8310Full(connection);
    await sensor.init();

    checkTrue('who_am_i', (await sensor.whoAmI()) === 0x10);
    const { x, y, z } = await sensor.readField();
    checkTrue('read_field', Math.abs(x) < 1600 && Math.abs(y) < 1600 && Math.abs(z) < 2500);
    const mag = Math.hypot(x, y, z);
    checkTrue('field_magnitude', mag > 5 && mag < 200);
    const raw = await sensor.readRaw();
    checkTrue('read_raw', raw.x >= -32768 && raw.x <= 32767);
    const h = await sensor.heading(0);
    checkTrue('heading', h >= 0 && h < 360);
    checkTrue('data_ready_cleared', (await sensor.dataReady()) === false);
    checkTrue('data_overrun', (await sensor.dataOverrun()) === false);
    await sensor.setAveraging(1, 1);
    checkTrue('averaging_1x', (await sensor.readField()) !== undefined);
    let threw = false;
    try { await sensor.setAveraging(3, 1); } catch (e) { threw = e instanceof RangeError; }
    checkTrue('averaging_invalid', threw);
    sensor.setOffset(1, 2, 3);
    checkTrue('offset', JSON.stringify(sensor.getOffset()) === '[1,2,3]');
    sensor.setOffset(0, 0, 0);
    await sensor.softReset();
    checkTrue('soft_reset', (await sensor.whoAmI()) === 0x10);

    await connection.close();
    console.log(`===DONE: ${passed} passed, ${failed} failed===`);
    process.exit(failed === 0 ? 0 : 1);
}

main().catch(err => { console.error(err); process.exit(1); });
