'use strict';

const { I2CConnection } = require('../../packages/periph/src/connection/i2c');
const { SGP40Full } = require('../../packages/periph/src/chips/gas/sgp40');

const I2C_BUS  = parseInt(process.env.I2C_BUS  || '1',  10);
const I2C_ADDR = parseInt(process.env.I2C_ADDR || '0x59', 16);
const sleep = (ms) => new Promise(r => setTimeout(r, ms));

let passed = 0;
let failed = 0;

function checkTrue(label, condition) {
    if (condition) { console.log('PASS', label); passed++; }
    else           { console.log('FAIL', label); failed++; }
}

async function main() {
    const connection = new I2CConnection(I2C_BUS, I2C_ADDR);
    const sensor = new SGP40Full(connection);
    await sensor.init();
    const serial = await sensor.serialNumber();
    checkTrue('serial_number', serial > 0 && serial < 2 ** 48);
    checkTrue('self_test', await sensor.selfTest());
    const r = await sensor.read();
    checkTrue('read', r.voc_raw > 0 && r.voc_raw < 0xFFFF && r.voc_index === 0);
    await sleep(1000);
    let raw = await sensor.readRaw();
    checkTrue('read_raw', raw > 0 && raw < 0xFFFF);
    await sleep(1000);
    raw = await sensor.readRaw(45.0, 22.5);
    checkTrue('read_raw_compensated', raw > 0 && raw < 0xFFFF);
    await sleep(1000);
    const idx = await sensor.readVocIndex();
    checkTrue('read_voc_index', idx >= 0 && idx <= 500);
    sensor.setCompensation(45.0, 22.5);
    await sleep(1000);
    checkTrue('set_compensation', (await sensor.read()).voc_raw > 0);
    sensor.setCompensation(null, null);
    sensor.resetAlgorithm();
    checkTrue('reset_algorithm', (await sensor.readVocIndex()) === 0);
    await sleep(1000);
    checkTrue('read_word', (await sensor.readWord(0x3682)) === Math.floor((await sensor.serialNumber()) / 2 ** 32));
    await sensor.writeCommand(0x260F, [0x80, 0x00, 0x66, 0x66]);
    await sleep(50);
    await sensor.heaterOff();
    await sleep(1000);
    raw = await sensor.readRaw();
    checkTrue('after_heater_off', raw > 0 && raw < 0xFFFF);
    await connection.close();
    console.log(`===DONE: ${passed} passed, ${failed} failed===`);
    process.exit(failed === 0 ? 0 : 1);
}

main().catch(err => { console.error(err); process.exit(1); });
