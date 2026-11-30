'use strict';

const { I2CConnection } = require('../../packages/periph/src/connection/i2c');
const { MAX31341Full } = require('../../packages/periph/src/chips/rtc/max31341');

const I2C_BUS = parseInt(process.env.I2C_BUS || '1', 10);
const I2C_ADDR = parseInt(process.env.I2C_ADDR || '0x69', 16);

const sleep = (ms) => new Promise((r) => setTimeout(r, ms));

let passed = 0;
let failed = 0;

function checkTrue(label, condition) {
    if (condition) { console.log('PASS', label); passed++; }
    else { console.log('FAIL', label); failed++; }
}

async function main() {
    const connection = new I2CConnection(I2C_BUS, I2C_ADDR);
    const rtc = new MAX31341Full(connection);
    await rtc.init();
    checkTrue('init', true);

    await rtc.setDatetime(2027, 1, 1, 5, 12, 0, 0);
    await sleep(1200);
    const dt = await rtc.getDatetime();
    checkTrue('datetime_roundtrip_date', dt.year === 2027 && dt.month === 1 && dt.day === 1 && dt.weekday === 5);
    checkTrue('datetime_roundtrip_time', dt.hour === 12 && dt.minute === 0 && dt.second <= 3);

    await rtc.setDatetime(2105, 2, 28, 4, 23, 59, 59);
    await sleep(1200);
    const late = await rtc.getDatetime();
    checkTrue('datetime_century', late.year === 2105 && ((late.month === 2 && late.day === 28) || (late.month === 3 && late.day === 1)));

    checkTrue('revision', (await rtc.revision()) === 0x1);
    await rtc.clearFlags();
    checkTrue('oscillator_running_after_set', !(await rtc.oscillatorStopped()));

    await rtc.writeRam(0, [0x12, 0x34, 0x56]);
    await rtc.writeRam(60, [0xCA, 0xFE, 0x42, 0x99]);
    const r0 = await rtc.readRam(0, 3);
    const r60 = await rtc.readRam(60, 4);
    checkTrue('ram_roundtrip', r0.equals(Buffer.from([0x12, 0x34, 0x56])) && r60.equals(Buffer.from([0xCA, 0xFE, 0x42, 0x99])));

    await rtc.setAlarm(2, { minute: 30, hour: 6, day: 3 });
    const a = await rtc.getAlarm(2);
    checkTrue('alarm_roundtrip', a.second === null && a.minute === 30 && a.hour === 6 && a.day === 3 && a.date === null);
    await rtc.disableAlarm(2);

    await rtc.setAlarm(1);                                    // once per second
    await sleep(1200);
    checkTrue('alarm_flag_set', await rtc.alarmFlag(1));
    await rtc.disableAlarm(1);

    await rtc.setTimer(16, 16);                               // 1 s
    await sleep(1300);
    checkTrue('timer_flag_set', ((await rtc.clearFlags()) & MAX31341Full.SOURCE_TIMER) !== 0);
    await rtc.stopTimer();
    const count = await rtc.readTimer();
    checkTrue('timer_stopped', count === 0 || count === 16);

    await connection.close();

    console.log(`===DONE: ${passed} passed, ${failed} failed===`);
    process.exit(failed === 0 ? 0 : 1);
}

main();
