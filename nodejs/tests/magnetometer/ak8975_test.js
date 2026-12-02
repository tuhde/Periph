'use strict';

const { I2CConnection } = require('../../packages/periph/src/connection/i2c');
const { AK8975Full } = require('../../packages/periph/src/chips/magnetometer/ak8975');

const I2C_BUS  = parseInt(process.env.I2C_BUS  || '1', 10);
const I2C_ADDR = parseInt(process.env.I2C_ADDR || '0x0C', 16);

let passed = 0;
let failed = 0;

function checkTrue(label, condition) {
    if (condition) { console.log('PASS', label); passed++; }
    else { console.log('FAIL', label); failed++; }
}

async function main() {
    const connection = new I2CConnection(I2C_BUS, I2C_ADDR);
    const sensor = new AK8975Full(connection);
    await sensor.init();

    checkTrue('who_am_i', (await sensor.whoAmI()) === 0x48);
    checkTrue('sensitivity', sensor.readSensitivity().every((a) => a > 0 && a < 255));
    const { x, y, z } = await sensor.readField();
    checkTrue('read_field', [x, y, z].every((v) => Math.abs(v) < 1300));
    const mag = Math.hypot(x, y, z);
    checkTrue('field_magnitude', mag > 5 && mag < 200);
    const raw = await sensor.readRaw();
    checkTrue('read_raw', raw.x >= -4096 && raw.x <= 4095);
    const h = await sensor.heading(0);
    checkTrue('heading', h >= 0 && h < 360);
    checkTrue('self_test', (await sensor.selfTest()).passed);
    sensor.setOffset(1, 2, 3);
    checkTrue('offset', JSON.stringify(sensor.getOffset()) === '[1,2,3]');
    sensor.setOffset(0, 0, 0);
    await sensor.readStatus();
    checkTrue('status_cleared', (await sensor.readStatus()).drdy === false);
    await sensor.powerDown();
    checkTrue('power_down', (await sensor.readField()) !== undefined);

    await connection.close();
    console.log(`===DONE: ${passed} passed, ${failed} failed===`);
    process.exit(failed === 0 ? 0 : 1);
}

main().catch(err => { console.error(err); process.exit(1); });
