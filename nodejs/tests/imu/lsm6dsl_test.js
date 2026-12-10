'use strict';

const { I2CConnection } = require('../../packages/periph/src/connection/i2c');
const { LSM6DSLFull }  = require('../../packages/periph/src/chips/imu/lsm6dsl');

const I2C_BUS  = parseInt(process.env.I2C_BUS  || '1',  10);
const I2C_ADDR = parseInt(process.env.I2C_ADDR  || '0x6A', 16);

let passed = 0;
let failed = 0;

function checkTrue(label, condition) {
    if (condition) { console.log('PASS', label); passed++; }
    else           { console.log('FAIL', label); failed++; }
}

const sleep = (ms) => new Promise((r) => setTimeout(r, ms));

async function main() {
    const connection = new I2CConnection(I2C_BUS, I2C_ADDR);
    const imu = new LSM6DSLFull(connection);
    await imu.init();                       // rejects on a WHO_AM_I mismatch

    checkTrue('who_am_i', (await connection.readReg(0x0F, 1))[0] === 0x6A);

    const [ax, ay, az] = await imu.accel();
    const mag = Math.sqrt(ax * ax + ay * ay + az * az);
    checkTrue('accel magnitude ~1 g', mag > 7.0 && mag < 12.6);
    const [gx, gy, gz] = await imu.gyro();
    checkTrue('gyro finite', Math.abs(gx) < 10 && Math.abs(gy) < 10 && Math.abs(gz) < 10);

    const [, , t] = await imu.readAll();
    checkTrue('temperature range', t > -40.0 && t < 85.0);
    checkTrue('temperature matches', Math.abs((await imu.temperature()) - t) < 5.0);
    const [rax] = await imu.accelRaw();
    checkTrue('accel_raw range', rax >= -32768 && rax <= 32767);
    const [rgx] = await imu.gyroRaw();
    checkTrue('gyro_raw range', rgx >= -32768 && rgx <= 32767);

    await imu.enableTimestamp(true);
    const ts1 = await imu.timestamp();
    await sleep(200);
    checkTrue('timestamp advances', (await imu.timestamp()) !== ts1);

    await imu.configureAccel(1, 5);
    await imu.configureGyro(2, 5);
    await sleep(200);
    const [bx, by, bz] = await imu.accel();
    const mag2 = Math.sqrt(bx * bx + by * by + bz * bz);
    checkTrue('accel after reconfig', mag2 > 7.0 && mag2 < 12.6);
    await imu.configureAccel();
    await imu.configureGyro();
    await imu.configureGyroFilters(true, 1);
    await sleep(200);

    await imu.configureFifo(6, 4, 1, 1, 30);
    await sleep(500);
    checkTrue('fifo_count non-zero', (await imu.fifoCount()) > 0);
    const data = await imu.readFifo();
    checkTrue('read_fifo returns whole words', data.length > 0 && data.length % 2 === 0);
    await imu.resetFifo();
    await imu.configureFifo(0);
    await sleep(100);

    await imu.configurePedometer();
    await imu.enablePedometer(true);
    await sleep(100);
    checkTrue('step_count readable', (await imu.stepCount()) < 100);
    await imu.enablePedometer(false);

    await imu.configureTap();
    await imu.configureFreeFall();
    await imu.configureOrientation();
    checkTrue('poll_interrupt callable', (await imu.pollInterrupt()) <= 0xFFFF);

    console.log('===DONE: ' + passed + ' passed, ' + failed + ' failed===');
    await connection.close();
    process.exit(failed === 0 ? 0 : 1);
}

main().catch((err) => { console.error(err); process.exit(1); });
