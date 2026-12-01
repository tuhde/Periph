'use strict';

const { I2CConnection } = require('../../packages/periph/src/connection/i2c');
const { VEML7700Minimal, VEML7700Full } = require('../../packages/periph/src/chips/light/veml7700');

const I2C_BUS = parseInt(process.env.I2C_BUS || '1', 10);
const I2C_ADDR = parseInt(process.env.I2C_ADDR || '0x10', 16);

let passed = 0;
let failed = 0;

function checkTrue(label, condition) {
    if (condition) { console.log('PASS', label); passed++; }
    else { console.log('FAIL', label); failed++; }
}

const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
const near = (a, b) => Math.abs(a - b) < 1e-6;

async function main() {
    const connection = new I2CConnection(I2C_BUS, I2C_ADDR);
    const sensor = new VEML7700Minimal(connection);
    await sensor.init();
    checkTrue('init', true);
    const lux = await sensor.readLux();
    checkTrue('read lux in range', lux >= 0 && lux <= 4405);

    const full = new VEML7700Full(connection);
    await full.init();
    checkTrue('read id', ((await full.readId()) & 0xFF) === 0x81);
    checkTrue('read raw in range', (await full.readRaw()) <= 65535);
    checkTrue('read white in range', (await full.readWhite()) <= 65535);
    checkTrue('resolution default', near(full.resolution(), 0.0672));

    await full.setGain(2);
    checkTrue('gain roundtrip', full.getGain() === 2);
    await full.setIntegrationTime(200);
    checkTrue('integration roundtrip', full.getIntegrationTime() === 200);
    checkTrue('resolution changed', near(full.resolution(), 0.0168));
    await full.setGain(1);
    await full.setIntegrationTime(100);

    await full.setPersistence(4);
    await full.setThresholds(100, 20000);
    const t = await full.getThresholds();
    checkTrue('thresholds roundtrip', t.low === 100 && t.high === 20000);
    await full.enableThresholdFlags(true);
    await sleep(250);
    checkTrue('interrupt flags mask', ((await full.readInterruptFlags()) & ~0xC000) === 0);
    await full.enableThresholdFlags(false);
    await full.setPersistence(1);

    await full.setPowerSaving(1);
    await full.setPowerSaving(1, false);

    await full.shutdown();
    await full.wake();
    checkTrue('wake reads', (await full.readRaw()) <= 65535);

    const autoLux = await full.autoRange();
    const raw = await full.readRaw();
    const atLimit = (full.getGain() === 0.125 && full.getIntegrationTime() === 25)
        || (full.getGain() === 2 && full.getIntegrationTime() === 800);
    checkTrue('auto range lux', autoLux >= 0);
    checkTrue('auto range window', (raw >= 1000 && raw <= 30000) || atLimit);

    await connection.close();
    console.log(`===DONE: ${passed} passed, ${failed} failed===`);
    process.exit(failed === 0 ? 0 : 1);
}

main().catch((e) => {
    console.log('FAIL exception', e.message);
    console.log(`===DONE: ${passed} passed, ${failed + 1} failed===`);
    process.exit(1);
});
