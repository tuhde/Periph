'use strict';

const { I2CConnection } = require('../../packages/periph/src/connection/i2c');
const { VEML6070Full } = require('../../packages/periph/src/chips/light/veml6070');

const I2C_BUS = parseInt(process.env.I2C_BUS || '1', 10);
const sleep = (ms) => new Promise(r => setTimeout(r, ms));

let passed = 0;
let failed = 0;

function checkTrue(label, condition) {
    if (condition) { console.log('PASS', label); passed++; }
    else           { console.log('FAIL', label); failed++; }
}

const inRange = (v) => v >= 0 && v <= 65535;

async function main() {
    const connection = new I2CConnection(I2C_BUS, 0x38);
    const connectionMsb = new I2CConnection(I2C_BUS, 0x39);
    const ara = new I2CConnection(I2C_BUS, 0x18);
    const sensor = new VEML6070Full(connection, connectionMsb, ara);
    await sensor.init();

    checkTrue('init_command', sensor.command() === 0x06);
    checkTrue('integration_time_default', sensor.getIntegrationTime() === 1);
    checkTrue('refresh_time_300k', Math.abs(sensor.refreshTime(300) - 0.125) < 1e-9);
    await sleep(250);
    checkTrue('read_uva_range', inRange(await sensor.readUva()));
    const irr = await sensor.readIrradiance(300);
    checkTrue('read_irradiance_range', irr >= 0 && irr <= 2000);
    for (const factor of [0.5, 2, 4, 1]) {
        await sensor.setIntegrationTime(factor);
        checkTrue(`integration_time_${factor}`, sensor.getIntegrationTime() === factor);
    }
    await sleep(250);
    checkTrue('read_uva_after_it', inRange(await sensor.readUva()));
    await sensor.shutdown();
    checkTrue('shutdown_bit', (sensor.command() & 0x01) === 0x01);
    await sensor.wake();
    checkTrue('wake_bit', sensor.command() === 0x06);
    await sensor.setAck(true, 145);
    checkTrue('set_ack_145', sensor.command() === 0x36);
    await sensor.disableInterrupt();
    checkTrue('disable_interrupt', sensor.command() === 0x16);
    await sensor.enableInterrupt(102);
    checkTrue('enable_interrupt_102', sensor.command() === 0x26);
    const p = await sensor.pollInterrupt();
    checkTrue('poll_interrupt_value', p === 0 || p === 1);
    await sensor.disableInterrupt();
    checkTrue('poll_interrupt_released', (await sensor.pollInterrupt()) === 0);
    await sleep(250);
    checkTrue('read_uva_final', inRange(await sensor.readUva()));

    connection.close();
    connectionMsb.close();
    ara.close();
    console.log(`===DONE: ${passed} passed, ${failed} failed===`);
    process.exit(failed === 0 ? 0 : 1);
}

main().catch((e) => { console.error(e); process.exit(1); });
