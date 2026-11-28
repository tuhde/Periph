'use strict';

const { I2CConnection } = require('../../packages/periph/src/connection/i2c');
const { BQ32000Full } = require('../../packages/periph/src/chips/rtc/bq32000');

const I2C_BUS = parseInt(process.env.I2C_BUS || '1', 10);
const I2C_ADDR = parseInt(process.env.I2C_ADDR || '0x68', 16);

let passed = 0;
let failed = 0;

function checkTrue(label, condition) {
    if (condition) { console.log('PASS', label); passed++; }
    else { console.log('FAIL', label); failed++; }
}

async function main() {
    const connection = new I2CConnection(I2C_BUS, I2C_ADDR);
    const rtc = new BQ32000Full(connection);
    await rtc.init();
    checkTrue('init', true);

    await rtc.setDatetime(2026, 11, 28, 6, 12, 0, 0);
    let dt = await rtc.getDatetime();
    checkTrue('datetime_roundtrip_date', dt.year === 2026 && dt.month === 11 && dt.day === 28 && dt.weekday === 6);
    checkTrue('datetime_roundtrip_time', dt.hour === 12 && dt.minute === 0 && dt.second <= 2);
    checkTrue('oscillator_fail_cleared_by_set_datetime', !(await rtc.oscillatorFailed()));

    await rtc.setCentury(true, 1);
    const cent = await rtc.getCentury();
    checkTrue('century_roundtrip', cent.enabled && cent.century === 1);
    dt = await rtc.getDatetime();
    checkTrue('century_keeps_hour', dt.hour === 12);
    await rtc.setCentury(false, 0);

    await rtc.setCalibration(12.2);
    checkTrue('calibration_positive', Math.abs((await rtc.getCalibration()) - 12.207) < 0.01);
    await rtc.setCalibration(-20);
    checkTrue('calibration_negative', Math.abs((await rtc.getCalibration()) + 20.345) < 0.01);
    await rtc.setCalibration(0);

    await rtc.setIrq(false);
    checkTrue('irq_low', ((await rtc.readRegister(0x07)) & 0xC0) === 0x00);
    await rtc.setIrq(true);
    checkTrue('irq_high', ((await rtc.readRegister(0x07)) & 0xC0) === 0x80);

    await rtc.disableTrickleCharge();
    checkTrue('trickle_disabled', ((await rtc.readRegister(0x09)) & 0x0F) === 0x0A
        && ((await rtc.readRegister(0x08)) & 0x20) === 0);

    await connection.close();
    console.log(`===DONE: ${passed} passed, ${failed} failed===`);
    process.exit(failed === 0 ? 0 : 1);
}

main().catch((e) => {
    console.log('FAIL exception', e.message);
    console.log(`===DONE: ${passed} passed, ${failed + 1} failed===`);
    process.exit(1);
});
