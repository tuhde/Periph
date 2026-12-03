'use strict';

const { I2CConnection } = require('../../packages/periph/src/connection/i2c');
const { LM75BMinimal, LM75BFull } = require('../../packages/periph/src/chips/temperature/lm75b');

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
    const minimal = new LM75BMinimal(connection);
    await minimal.init();
    const full = new LM75BFull(connection);
    await full.init();
    await full.writeConfig(0x00);
    await sleep(150);
    const t = await minimal.readTemperature();
    checkTrue('temperature_plausible', t >= -40 && t <= 125);
    checkTrue('raw_matches_temperature', Math.abs((await full.readRaw()) * 0.125 - t) < 1.0);
    checkTrue('default_config', (await full.readConfig()) === 0x00);
    checkTrue('default_limits', (await full.getTos()) === 80.0 && (await full.getThyst()) === 75.0);

    await full.setTos(40.5);
    checkTrue('tos_roundtrip', (await full.getTos()) === 40.5);
    await full.setThyst(-10.5);
    checkTrue('thyst_roundtrip', (await full.getThyst()) === -10.5);
    await full.setTos(80.0);
    await full.setThyst(75.0);

    await full.setFaultQueue(4);
    checkTrue('fault_queue', (((await full.readConfig()) >> 3) & 3) === 2);
    await full.setFaultQueue(1);
    await full.setOsPolarity(true);
    checkTrue('os_polarity', ((await full.readConfig()) & 0x04) !== 0);
    await full.setOsPolarity(false);
    await full.setOsMode(true);
    checkTrue('os_mode', ((await full.readConfig()) & 0x02) !== 0);
    await full.setOsMode(false);
    checkTrue('config_restored', (await full.readConfig()) === 0x00);

    await full.shutdown();
    checkTrue('shutdown', await full.isShutdown());
    await full.wake();
    checkTrue('wake', !(await full.isShutdown()));
    await sleep(150);

    // Tos below ambient makes the OS model active; restoring the defaults clears it.
    await full.setThyst(t - 21.0);
    await full.setTos(t - 20.0);
    checkTrue('poll_interrupt_active', await full.pollInterrupt());
    await full.setTos(80.0);
    await full.setThyst(75.0);
    checkTrue('poll_interrupt_clear', !(await full.pollInterrupt()));

    await connection.close();
    console.log(`===DONE: ${passed} passed, ${failed} failed===`);
    process.exit(failed === 0 ? 0 : 1);
}

main().catch((err) => { console.error(err); process.exit(1); });
