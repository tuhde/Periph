'use strict';

const { I2CConnection } = require('../../packages/periph/src/connection/i2c');
const { PCF8573Full } = require('../../packages/periph/src/chips/rtc/pcf8573');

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
    const rtc = new PCF8573Full(connection);
    await rtc.init();
    checkTrue('init', true);

    await rtc.setTime(9, 23, 12, 0);
    const t = await rtc.getTime();
    checkTrue('time roundtrip', t.month === 9 && t.day === 23 && t.hour === 12 && t.minute === 0);
    checkTrue('power failed clear after setTime', !(await rtc.powerFailed()));

    await rtc.setAlarm(12, 31, 6, 15);
    const a = await rtc.getAlarm();
    checkTrue('alarm roundtrip', a.month === 12 && a.day === 31 && a.hour === 6 && a.minute === 15);
    await rtc.setCompareDate(false);
    checkTrue('noda set', (await rtc.readFlags()).noda);
    await rtc.setCompareDate(true);
    checkTrue('noda reset', !(await rtc.readFlags()).noda);
    await rtc.clearAlarmFlag();
    checkTrue('alarm flag clear', !(await rtc.alarmFlag()));

    await rtc.setDay(29);
    checkTrue('set day', (await rtc.getTime()).day === 29);
    await rtc.clearPowerFailed();
    const k = await rtc.getTime();
    checkTrue('time kept after clearPowerFailed', k.month === 9 && k.day === 29);
    await rtc.resetPrescaler();

    await connection.close();

    console.log(`===DONE: ${passed} passed, ${failed} failed===`);
    process.exit(failed === 0 ? 0 : 1);
}

main();
