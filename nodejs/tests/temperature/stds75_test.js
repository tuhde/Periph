'use strict';

const { I2CConnection } = require('../../packages/periph/src/connection/i2c');
const { STDS75Minimal, STDS75Full } = require('../../packages/periph/src/chips/temperature/stds75');

const I2C_BUS = parseInt(process.env.I2C_BUS || '1', 10);
const I2C_ADDR = parseInt(process.env.I2C_ADDR || '0x48', 16);

let passed = 0;
let failed = 0;

function checkTrue(label, condition) {
    if (condition) { console.log('PASS', label); passed++; }
    else { console.log('FAIL', label); failed++; }
}

const sleep = (ms) => new Promise((r) => setTimeout(r, ms));

async function main() {
    const connection = new I2CConnection(I2C_BUS, I2C_ADDR);
    const minimal = new STDS75Minimal(connection);
    await minimal.init();
    const full = new STDS75Full(connection);
    await full.init();
    await full.writeConfig(0x00);
    await sleep(150);
    const t = await minimal.readTemperature();
    checkTrue('temperature_plausible', t >= -40 && t <= 125);
    checkTrue('raw_matches_temperature', Math.abs((await full.readRaw()) / 256 - t) < 1.0);
    checkTrue('default_config', (await full.readConfig()) === 0x00);
    checkTrue('default_limits', (await full.getTos()) === 80.0 && (await full.getThys()) === 75.0);

    await full.setTos(40.5);
    checkTrue('tos_roundtrip', (await full.getTos()) === 40.5);
    await full.setThys(-10.5);
    checkTrue('thys_roundtrip', (await full.getThys()) === -10.5);
    await full.setTos(80.0);
    await full.setThys(75.0);

    await full.setResolution(12);
    checkTrue('resolution', (await full.getResolution()) === 12 && full.conversionTime() === 1.2);
    await full.setResolution(9);
    await full.setFaultTolerance(4);
    checkTrue('fault_tolerance', (((await full.readConfig()) >> 3) & 3) === 2);
    await full.setFaultTolerance(1);
    await full.setPolarity(true);
    checkTrue('polarity', ((await full.readConfig()) & 0x04) !== 0);
    await full.setPolarity(false);
    await full.setThermostatMode(true);
    checkTrue('thermostat_mode', ((await full.readConfig()) & 0x02) !== 0);
    await full.setThermostatMode(false);
    checkTrue('config_restored', (await full.readConfig()) === 0x00);

    await full.shutdown();
    checkTrue('shutdown', await full.isShutdown());
    await full.wake();
    checkTrue('wake', !(await full.isShutdown()));
    await sleep(150);

    // TOS below ambient makes the alert model active; restoring the defaults clears it.
    await full.setThys(t - 21.0);
    await full.setTos(t - 20.0);
    checkTrue('poll_interrupt_active', await full.pollInterrupt());
    await full.setTos(80.0);
    await full.setThys(75.0);
    checkTrue('poll_interrupt_clear', !(await full.pollInterrupt()));

    await connection.close();
    console.log(`===DONE: ${passed} passed, ${failed} failed===`);
    process.exit(failed === 0 ? 0 : 1);
}

main().catch((err) => { console.error(err); process.exit(1); });
