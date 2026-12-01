'use strict';

const { I2CConnection } = require('../../packages/periph/src/connection/i2c');
const { SGP30Full } = require('../../packages/periph/src/chips/gas/sgp30');

const I2C_BUS  = parseInt(process.env.I2C_BUS  || '1',  10);
const I2C_ADDR = parseInt(process.env.I2C_ADDR || '0x58', 16);
const sleep = (ms) => new Promise(r => setTimeout(r, ms));

let passed = 0;
let failed = 0;

function checkTrue(label, condition) {
    if (condition) { console.log('PASS', label); passed++; }
    else           { console.log('FAIL', label); failed++; }
}

async function main() {
    const connection = new I2CConnection(I2C_BUS, I2C_ADDR);
    const sensor = new SGP30Full(connection);
    await sensor.init();
    const serial = await sensor.serialId();
    checkTrue('serial_id', serial > 0 && serial < 2 ** 48);
    checkTrue('feature_set', ((await sensor.featureSet()) & 0xF000) === 0);
    checkTrue('self_test', await sensor.selfTest());
    await sensor.initAirQuality();
    const r = await sensor.read();
    checkTrue('read_init_phase', r.co2eq_ppm === 400 && r.tvoc_ppb === 0);
    await sleep(1000);
    const co2eq = await sensor.readCo2eq();
    checkTrue('read_co2eq', co2eq >= 400 && co2eq <= 60000);
    await sleep(1000);
    const tvoc = await sensor.readTvoc();
    checkTrue('read_tvoc', tvoc >= 0 && tvoc <= 60000);
    const [h2, ethanol] = await sensor.readRaw();
    checkTrue('read_raw', h2 > 0 && h2 < 0xFFFF && ethanol > 0 && ethanol < 0xFFFF);
    const [co2eqBase, tvocBase] = await sensor.getBaseline();
    checkTrue('get_baseline', co2eqBase <= 0xFFFF && tvocBase <= 0xFFFF);
    await sensor.setBaseline(co2eqBase, tvocBase);
    checkTrue('set_baseline', 'co2eq_ppm' in (await sensor.read()));
    await sensor.setHumidity(11.57);
    const ah = await sensor.setHumidityFromRh(50.0, 25.0);
    checkTrue('set_humidity_from_rh', ah > 11 && ah < 12);
    checkTrue('read_word', (await sensor.readWord(0x202F)) === (await sensor.featureSet()));
    await sensor.writeCommand(0x2061, [0x0B, 0x92]);
    checkTrue('write_command', 'tvoc_ppb' in (await sensor.read()));
    await connection.close();
    console.log(`===DONE: ${passed} passed, ${failed} failed===`);
    process.exit(failed === 0 ? 0 : 1);
}

main().catch(err => { console.error(err); process.exit(1); });
