'use strict';

const { I2CConnection } = require('../../packages/periph/src/connection/i2c');
const { TMP007Minimal, TMP007Full } = require('../../packages/periph/src/chips/temperature/tmp007');

const I2C_BUS = parseInt(process.env.I2C_BUS || '1', 10);
const I2C_ADDR = parseInt(process.env.I2C_ADDR || '0x40', 16);

let passed = 0;
let failed = 0;

function checkTrue(label, condition) {
    if (condition) { console.log('PASS', label); passed++; }
    else { console.log('FAIL', label); failed++; }
}

const sleep = (ms) => new Promise((r) => setTimeout(r, ms));

async function main() {
    const connection = new I2CConnection(I2C_BUS, I2C_ADDR);
    const minimal = new TMP007Minimal(connection);
    await minimal.init();
    const full = new TMP007Full(connection);
    await full.init();

    checkTrue('device_id', (await full.deviceId()) === 0x0078);
    const obj = await minimal.objectTemperature();
    const die = await minimal.dieTemperature();
    checkTrue('object_temperature_plausible', obj >= -40 && obj <= 125);
    checkTrue('die_temperature_plausible', die >= -40 && die <= 125);
    checkTrue('raw_matches_temperature', Math.abs((await full.objectTemperatureRaw()) * 0.03125 - obj) < 2.0);
    checkTrue('data_valid', await full.dataValid());
    checkTrue('sensor_voltage_range', Math.abs(await full.sensorVoltage()) < 5.12e-3);
    checkTrue('status_readable', (await full.readStatus()) >= 0);

    await full.setConversionRate(0);
    checkTrue('conversion_time_fast', (await full.conversionTime()) === 0.26);
    await sleep(600);
    checkTrue('data_ready_after_conversion', await full.dataReady());
    await full.setConversionRate(2);
    checkTrue('conversion_time_default', (await full.conversionTime()) === 1.01);
    await full.setTransientCorrection(false);
    await full.setTransientCorrection(true);

    await full.setObjectLimits(20.0, 40.5);
    checkTrue('object_limits_roundtrip', JSON.stringify(await full.getObjectLimits()) === '[20,40.5]');
    await full.setDieLimits(-10.0, 85.0);
    checkTrue('die_limits_roundtrip', JSON.stringify(await full.getDieLimits()) === '[-10,85]');
    await full.setAlertMode(true);
    await full.setAlertMode(false);

    const co = await full.getCoefficients();
    checkTrue('coefficients_default_s0', Math.abs(co.S0 - 0x260E * 4.5475e-18) < 1e-15);

    await full.enableInterrupt(TMP007Full.SOURCE_CONVERSION_READY);
    await sleep(1200);
    checkTrue('conversion_ready_flag', ((await full.pollInterrupt()) & TMP007Full.SOURCE_CONVERSION_READY) !== 0);
    await full.disableInterrupt(TMP007Full.SOURCE_CONVERSION_READY);

    await full.powerDown();
    await full.powerUp();
    await full.reset();
    checkTrue('reset_restores_id', (await full.deviceId()) === 0x0078);
    const after = await minimal.objectTemperature();
    checkTrue('temperature_after_reset', after >= -40 && after <= 125);

    await connection.close();
    console.log(`===DONE: ${passed} passed, ${failed} failed===`);
    process.exit(failed === 0 ? 0 : 1);
}

main().catch((e) => { console.error(e); process.exit(1); });
