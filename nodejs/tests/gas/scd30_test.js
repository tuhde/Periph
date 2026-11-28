'use strict';

const { I2CConnection } = require('../../packages/periph/src/connection/i2c');
const { SCD30Full } = require('../../packages/periph/src/chips/gas/scd30');

const I2C_BUS  = parseInt(process.env.I2C_BUS  || '1',  10);
const I2C_ADDR = parseInt(process.env.I2C_ADDR || '0x61', 16);
const sleep = (ms) => new Promise(r => setTimeout(r, ms));

let passed = 0;
let failed = 0;

function checkTrue(label, condition) {
    if (condition) { console.log('PASS', label); passed++; }
    else           { console.log('FAIL', label); failed++; }
}

async function main() {
    const connection = new I2CConnection(I2C_BUS, I2C_ADDR);
    const sensor = new SCD30Full(connection);
    await sensor.init();
    checkTrue('firmware_version', (await sensor.firmwareVersion()).length === 2);
    const r = await sensor.read();
    checkTrue('read_co2', r.co2_ppm >= 0 && r.co2_ppm <= 40000);
    checkTrue('read_temperature', r.temperature_c >= -20 && r.temperature_c <= 60);
    checkTrue('read_humidity', r.humidity_rh >= 0 && r.humidity_rh <= 100);
    const co2 = await sensor.readCo2();
    checkTrue('read_co2_single', co2 >= 0 && co2 <= 40000);
    const t = await sensor.readTemperature();
    checkTrue('read_temperature_single', t >= -20 && t <= 60);
    const h = await sensor.readHumidity();
    checkTrue('read_humidity_single', h >= 0 && h <= 100);
    checkTrue('data_ready', typeof (await sensor.dataReady()) === 'boolean');
    while (!(await sensor.dataReady())) await sleep(100);
    checkTrue('read_measurement', (await sensor.readMeasurement()).length === 3);
    const interval = await sensor.getInterval();
    await sensor.setInterval(3);
    checkTrue('interval', (await sensor.getInterval()) === 3);
    await sensor.setInterval(interval);
    const asc = await sensor.getAutoCalibration();
    await sensor.setAutoCalibration(!asc);
    checkTrue('auto_calibration', (await sensor.getAutoCalibration()) === !asc);
    await sensor.setAutoCalibration(asc);
    const frc = await sensor.getForcedCalibration();
    checkTrue('forced_calibration', frc >= 400 && frc <= 2000);
    const offset = await sensor.getTemperatureOffset();
    await sensor.setTemperatureOffset(1.23);
    checkTrue('temperature_offset', Math.abs((await sensor.getTemperatureOffset()) - 1.23) < 0.005);
    await sensor.setTemperatureOffset(offset);
    const altitude = await sensor.getAltitude();
    await sensor.setAltitude(321);
    checkTrue('altitude', (await sensor.getAltitude()) === 321);
    await sensor.setAltitude(altitude);
    checkTrue('read_word', (await sensor.readWord(0x4600)) === (await sensor.getInterval()));
    await sensor.writeWord(0x4600, interval);
    checkTrue('write_word', (await sensor.getInterval()) === interval);
    await sensor.stop();
    await sensor.start(101300);
    checkTrue('start_pressure_read', 'co2_ppm' in (await sensor.read()));
    await sensor.start();
    await sensor.softReset();
    checkTrue('soft_reset_read', 'co2_ppm' in (await sensor.read()));

    await connection.close();
    console.log('===DONE: ' + passed + ' passed, ' + failed + ' failed===');
    process.exit(failed === 0 ? 0 : 1);
}

main().catch((e) => { console.error(e); process.exit(1); });
