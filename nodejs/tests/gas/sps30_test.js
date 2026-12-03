'use strict';

const { I2CConnection } = require('../../packages/periph/src/connection/i2c');
const { SPS30Full } = require('../../packages/periph/src/chips/gas/sps30');

const I2C_BUS  = parseInt(process.env.I2C_BUS  || '1',  10);
const I2C_ADDR = parseInt(process.env.I2C_ADDR || '0x69', 16);
const sleep = (ms) => new Promise(r => setTimeout(r, ms));

let passed = 0;
let failed = 0;

function checkTrue(label, condition) {
    if (condition) { console.log('PASS', label); passed++; }
    else           { console.log('FAIL', label); failed++; }
}

async function main() {
    const connection = new I2CConnection(I2C_BUS, I2C_ADDR);
    const sensor = new SPS30Full(connection);
    await sensor.init();
    checkTrue('article_code', (await sensor.articleCode()).length > 0);
    checkTrue('serial_number', (await sensor.serialNumber()).length > 0);
    const interval = await sensor.getCleaningInterval();
    checkTrue('get_cleaning_interval', interval >= 0 && interval <= 0xFFFFFFFF);
    const r = await sensor.read();
    checkTrue('read', [r.pm1_0, r.pm2_5, r.pm4_0, r.pm10].every((v) => v >= 0 && v <= 1000));
    checkTrue('read_order', r.pm1_0 <= r.pm2_5 && r.pm2_5 <= r.pm4_0 && r.pm4_0 <= r.pm10);
    const a = await sensor.readAll();
    checkTrue('read_all', Object.keys(a).length === 10 && a.typical_size_um >= 0 && a.typical_size_um <= 10);
    const n = await sensor.readNumberConcentration();
    checkTrue('read_number_concentration', n.nc0_5 >= 0 && n.nc0_5 <= n.nc1_0 && n.nc1_0 <= n.nc10 && n.nc10 <= 3000);
    checkTrue('data_ready_after_read', !(await sensor.dataReady()));
    await sleep(1500);
    checkTrue('data_ready', await sensor.dataReady());
    checkTrue('read_word', (await sensor.readWord(0x0202)).length === 2);
    await sensor.stop();
    await sleep(1500);
    checkTrue('stop', !(await sensor.dataReady()));
    await sensor.writeCommand(0x0010, [0x03, 0x00]);
    checkTrue('write_command', Object.keys(await sensor.read()).length === 4);
    await sensor.reset();
    await sensor.start();
    checkTrue('reset_start', Object.keys(await sensor.read()).length === 4);
    await sensor.stop();
    await connection.close();
    console.log(`===DONE: ${passed} passed, ${failed} failed===`);
    process.exit(failed === 0 ? 0 : 1);
}

main().catch(err => { console.error(err); process.exit(1); });
