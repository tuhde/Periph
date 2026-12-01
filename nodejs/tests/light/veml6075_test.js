'use strict';

const { I2CConnection } = require('../../packages/periph/src/connection/i2c');
const { VEML6075Minimal, VEML6075Full } = require('../../packages/periph/src/chips/light/veml6075');

const I2C_BUS = parseInt(process.env.I2C_BUS || '1', 10);
const I2C_ADDR = parseInt(process.env.I2C_ADDR || '0x10', 16);

let passed = 0;
let failed = 0;

function checkTrue(label, condition) {
    if (condition) { console.log('PASS', label); passed++; }
    else { console.log('FAIL', label); failed++; }
}

const sleep = (ms) => new Promise((r) => setTimeout(r, ms));

async function main() {
    const connection = new I2CConnection(I2C_BUS, I2C_ADDR);
    const sensor = new VEML6075Minimal(connection);
    await sensor.init();
    checkTrue('init', true);
    const r = await sensor.read();
    checkTrue('read uva in range', r.uva >= 0 && r.uva <= 65535);
    checkTrue('read uvb in range', r.uvb >= 0 && r.uvb <= 65535);
    checkTrue('read uv index is a number', Number.isFinite(r.uvIndex));

    const full = new VEML6075Full(connection);
    await full.init();
    checkTrue('device id', ((await full.deviceId()) & 0x0FFF) === 0x0026);
    const all = await full.readAll();
    checkTrue('read all', all.uvcomp1 <= 65535 && all.uvcomp2 <= 65535);
    checkTrue('irradiance non-negative', (await full.readUvaIrradiance()) >= 0 && (await full.readUvbIrradiance()) >= 0);
    await full.setIntegrationTime(200);
    checkTrue('integration roundtrip', (await full.getIntegrationTime()) === 200);
    await full.setIntegrationTime(100);
    await full.setHighDynamic(true);
    await full.setHighDynamic(false);
    checkTrue('integration kept', (await full.getIntegrationTime()) === 100);
    await full.shutdown();
    await full.powerOn();
    await sleep(150);
    checkTrue('power on reads', (await full.readUva()) <= 65535);
    await full.setActiveForce(true);
    const t = await full.trigger();
    checkTrue('trigger', t.uva <= 65535 && t.uvb <= 65535);
    await full.setActiveForce(false);

    await connection.close();
    console.log(`===DONE: ${passed} passed, ${failed} failed===`);
    process.exit(failed === 0 ? 0 : 1);
}

main().catch((e) => {
    console.log('FAIL exception', e.message);
    console.log(`===DONE: ${passed} passed, ${failed + 1} failed===`);
    process.exit(1);
});
