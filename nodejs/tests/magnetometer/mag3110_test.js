'use strict';

const { I2CConnection } = require('../../packages/periph/src/connection/i2c');
const { MAG3110Full } = require('../../packages/periph/src/chips/magnetometer/mag3110');

const I2C_BUS  = parseInt(process.env.I2C_BUS  || '1', 10);
const I2C_ADDR = parseInt(process.env.I2C_ADDR || '0x0E', 16);

let passed = 0;
let failed = 0;

function checkTrue(label, condition) {
    if (condition) { console.log('PASS', label); passed++; }
    else { console.log('FAIL', label); failed++; }
}

async function rejects(fn) {
    try { await fn(); } catch (e) { return true; }
    return false;
}

async function main() {
    const connection = new I2CConnection(I2C_BUS, I2C_ADDR);
    const sensor = new MAG3110Full(connection);
    await sensor.init();

    checkTrue('who_am_i', (await sensor.whoAmI()) === 0xC4);
    const { x, y, z } = await sensor.readField();
    checkTrue('read_field', Math.abs(x) <= 1000 && Math.abs(y) <= 1000 && Math.abs(z) <= 1000);
    const mag = Math.hypot(x, y, z);
    checkTrue('field_magnitude', mag > 5 && mag < 200);
    const raw = await sensor.readRaw();
    checkTrue('read_raw', raw.x >= -30000 && raw.x <= 30000);
    const h = await sensor.heading();
    checkTrue('heading', h >= 0 && h < 360);
    const t = await sensor.readTemperature();
    checkTrue('temperature', t >= -40 && t <= 125);
    await sensor.setRate(10, 32);
    const rate = await sensor.getRate();
    checkTrue('rate', Math.abs(rate.odrHz - 10) < 0.01 && rate.oversampling === 32);
    checkTrue('rate_read', (await sensor.readField()) !== null);
    checkTrue('rate_invalid', await rejects(() => sensor.setRate(10, 48)));
    await sensor.setRate(80);
    await sensor.setOffsets(100, -200, 300);
    const off = await sensor.getOffsets();
    checkTrue('offsets', off.x === 100 && off.y === -200 && off.z === 300);
    await sensor.setOffsets(0, 0, 0);
    await sensor.setRawMode(true);
    checkTrue('raw_mode', (await sensor.readField()) !== null);
    await sensor.setRawMode(false);
    await sensor.setFastRead(true);
    const fr = await sensor.readRaw();
    checkTrue('fast_read', fr.x % 256 === 0 && fr.y % 256 === 0 && fr.z % 256 === 0);
    await sensor.setFastRead(false);
    await sensor.trigger();
    checkTrue('trigger', ((await sensor.readStatus()) & 0x08) === 0);
    await sensor.active();
    await sensor.sensorReset();
    checkTrue('sensor_reset', (await sensor.whoAmI()) === 0xC4);
    checkTrue('poll_interrupt', typeof (await sensor.pollInterrupt()) === 'boolean');

    await connection.close();
    console.log(`===DONE: ${passed} passed, ${failed} failed===`);
    process.exit(failed === 0 ? 0 : 1);
}

main().catch(err => { console.error(err); process.exit(1); });
