'use strict';

const { I2CConnection } = require('../../packages/periph/src/connection/i2c');
const { SCD41Full } = require('../../packages/periph/src/chips/gas/scd41');

const I2C_BUS  = parseInt(process.env.I2C_BUS  || '1',  10);
const I2C_ADDR = parseInt(process.env.I2C_ADDR || '0x62', 16);
const sleep = (ms) => new Promise(r => setTimeout(r, ms));

let passed = 0;
let failed = 0;

function checkTrue(label, condition) {
    if (condition) { console.log('PASS', label); passed++; }
    else           { console.log('FAIL', label); failed++; }
}

async function main() {
    const connection = new I2CConnection(I2C_BUS, I2C_ADDR);
    const sensor = new SCD41Full(connection);
    await sensor.init();
    checkTrue('serial_number', (await sensor.serialNumber()) > 0);
    const r = await sensor.read();
    checkTrue('read_co2', r.co2_ppm >= 0 && r.co2_ppm <= 40000);
    checkTrue('read_temperature', r.temperature_c >= -20 && r.temperature_c <= 60);
    checkTrue('read_humidity', r.humidity_rh >= 0 && r.humidity_rh <= 100);
    const co2 = await sensor.readCo2();
    checkTrue('read_co2_single', co2 >= 0 && co2 <= 40000);
    const t = await sensor.readTemperature();
    checkTrue('read_temperature_single', t >= -20 && t <= 60);
    const rh = await sensor.readHumidity();
    checkTrue('read_humidity_single', rh >= 0 && rh <= 100);
    checkTrue('data_ready', typeof (await sensor.dataReady()) === 'boolean');
    for (let i = 0; i < 60 && !(await sensor.dataReady()); i++) await sleep(100);
    checkTrue('read_measurement', (await sensor.readMeasurement()).length === 3);
    const offset = await sensor.getTemperatureOffset();
    await sensor.setTemperatureOffset(5.4);
    checkTrue('temperature_offset', Math.abs((await sensor.getTemperatureOffset()) - 5.4) < 0.01);
    await sensor.setTemperatureOffset(offset);
    const altitude = await sensor.getAltitude();
    await sensor.setAltitude(321);
    checkTrue('altitude', (await sensor.getAltitude()) === 321);
    await sensor.setAltitude(altitude);
    await sensor.setAmbientPressure(101300);
    checkTrue('ambient_pressure_read', 'co2_ppm' in (await sensor.read()));
    const asc = await sensor.getAutoCalibration();
    await sensor.setAutoCalibration(!asc);
    checkTrue('auto_calibration', (await sensor.getAutoCalibration()) === !asc);
    await sensor.setAutoCalibration(asc);
    checkTrue('read_word', (await sensor.readWord(0xE4B8)) <= 0xFFFF);
    await sensor.writeWord(0xE000, 1013);
    checkTrue('write_word', 'co2_ppm' in (await sensor.read()));
    await sensor.stopPeriodic();
    await sensor.startLowPowerPeriodic();
    checkTrue('low_power_read', 'co2_ppm' in (await sensor.read()));
    await sensor.stopPeriodic();
    await sensor.measureSingleShot();               // discard the first single shot after idle
    const ss = await sensor.measureSingleShot();
    checkTrue('single_shot', ss.length === 3 && ss[0] >= 0 && ss[0] <= 40000 && ss[1] >= -20 && ss[1] <= 60);
    const rht = await sensor.measureSingleShotRhtOnly();
    checkTrue('single_shot_rht_only', rht.length === 2 && rht[0] >= -20 && rht[0] <= 60 && rht[1] >= 0 && rht[1] <= 100);
    await sensor.startPeriodic();
    checkTrue('self_test', await sensor.selfTest());
    await sensor.reinit();
    checkTrue('reinit_read', 'co2_ppm' in (await sensor.read()));

    await connection.close();
    console.log('===DONE: ' + passed + ' passed, ' + failed + ' failed===');
    process.exit(failed === 0 ? 0 : 1);
}

main().catch((e) => { console.error(e); process.exit(1); });
