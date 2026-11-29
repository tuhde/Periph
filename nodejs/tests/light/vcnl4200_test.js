'use strict';

const { I2CConnection } = require('../../packages/periph/src/connection/i2c');
const { VCNL4200Minimal, VCNL4200Full } = require('../../packages/periph/src/chips/light/vcnl4200');

const I2C_BUS = parseInt(process.env.I2C_BUS || '1', 10);
const I2C_ADDR = parseInt(process.env.I2C_ADDR || '0x51', 16);
const M = VCNL4200Minimal;

let passed = 0;
let failed = 0;

function checkTrue(label, condition) {
    if (condition) { console.log('PASS', label); passed++; }
    else { console.log('FAIL', label); failed++; }
}

async function main() {
    const connection = new I2CConnection(I2C_BUS, I2C_ADDR);
    const sensor = new VCNL4200Minimal(connection);
    await sensor.init();
    checkTrue('init', true);
    const prox = await sensor.readProximity();
    checkTrue('read proximity in range', prox >= 0 && prox <= 65535);
    const lx = await sensor.readLux();
    checkTrue('read lux in range', lx >= 0 && lx <= 1573);

    const full = new VCNL4200Full(connection);
    await full.init();
    checkTrue('device id', ((await full.deviceId()) & 0xF0FF) === 0x1058);
    checkTrue('read als in range', (await full.readAls()) <= 65535);
    await full.setAlsInterruptChannel(false);
    checkTrue('read white in range', (await full.readWhite()) <= 65535);
    await full.setAlsIntegrationTime(100);
    checkTrue('als integration roundtrip', (await full.getAlsIntegrationTime()) === 100);
    await full.setAlsIntegrationTime(50);
    await full.setAlsPersistence(2);
    await full.setAlsThresholds(100, 20000);
    const at = await full.getAlsThresholds();
    checkTrue('als thresholds roundtrip', at.low === 100 && at.high === 20000);
    await full.setPsResolution(16);
    await full.setPsDuty(160);
    await full.setPsIntegrationTime(1);
    await full.setPsPersistence(2);
    await full.setPsMultiPulse(1);
    await full.setLedCurrent(50);
    await full.setPsThresholds(300, 1000);
    const pt = await full.getPsThresholds();
    checkTrue('ps thresholds roundtrip', pt.low === 300 && pt.high === 1000);
    await full.setPsCancellation(0);
    await full.setPsSunlight(false);
    await full.setPsSmartPersistence(false);
    await full.setPsActiveForce(true);
    checkTrue('trigger ps in range', (await full.triggerPs()) <= 65535);
    await full.setPsActiveForce(false);
    await full.setPsLogicOutput(true);
    await full.setPsLogicOutput(false);
    await full.enableInterrupt(M.SOURCE_PS_CLOSE | M.SOURCE_ALS_HIGH);
    await full.pollInterrupt();
    checkTrue('status in range', (await full.status()) <= 0xFF);
    await full.disableInterrupt(M.SOURCE_PS_CLOSE | M.SOURCE_ALS_HIGH);
    await full.psDisable();
    await full.alsDisable();
    await full.psEnable();
    await full.alsEnable();
    checkTrue('power control', true);

    await connection.close();
    console.log(`===DONE: ${passed} passed, ${failed} failed===`);
    process.exit(failed === 0 ? 0 : 1);
}

main().catch((e) => {
    console.log('FAIL exception', e.message);
    console.log(`===DONE: ${passed} passed, ${failed + 1} failed===`);
    process.exit(1);
});
