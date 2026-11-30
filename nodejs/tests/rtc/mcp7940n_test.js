'use strict';

const { I2CConnection } = require('../../packages/periph/src/connection/i2c');
const { MCP7940NFull } = require('../../packages/periph/src/chips/rtc/mcp7940n');

const I2C_BUS = parseInt(process.env.I2C_BUS || '1', 10);
const I2C_ADDR = parseInt(process.env.I2C_ADDR || '0x6F', 16);

const sleep = (ms) => new Promise((r) => setTimeout(r, ms));

let passed = 0;
let failed = 0;

function checkTrue(label, condition) {
    if (condition) { console.log('PASS', label); passed++; }
    else { console.log('FAIL', label); failed++; }
}

async function main() {
    const connection = new I2CConnection(I2C_BUS, I2C_ADDR);
    const rtc = new MCP7940NFull(connection);
    await rtc.init();
    checkTrue('init', true);

    await rtc.setDatetime(2027, 1, 1, 5, 12, 0, 0);
    await sleep(1200);
    const dt = await rtc.getDatetime();
    checkTrue('datetime_roundtrip_date', dt.year === 2027 && dt.month === 1 && dt.day === 1 && dt.weekday === 5);
    checkTrue('datetime_roundtrip_time', dt.hour === 12 && dt.minute === 0 && dt.second >= 1 && dt.second <= 3);

    checkTrue('oscillator_running', await rtc.oscillatorRunning());
    await rtc.enableBattery(true);
    checkTrue('battery_keeps_weekday', (await rtc.getDatetime()).weekday === 5);

    await rtc.setDatetime(2028, 2, 29, 2, 23, 59, 59);
    checkTrue('leap_year', await rtc.isLeapYear());

    await rtc.writeSram(0, [0x12, 0x34, 0x56]);
    await rtc.writeSram(60, [0xCA, 0xFE, 0x42, 0x99]);
    const r0 = await rtc.readSram(0, 3);
    const r60 = await rtc.readSram(60, 4);
    checkTrue('sram_roundtrip', r0.equals(Buffer.from([0x12, 0x34, 0x56])) && r60.equals(Buffer.from([0xCA, 0xFE, 0x42, 0x99])));

    await rtc.setAlarm(0, { second: 0, minute: 30, hour: 6, weekday: 3, date: 15, month: 7 });
    const a = await rtc.getAlarm(0);
    checkTrue('alarm_roundtrip', a.second === 0 && a.minute === 30 && a.hour === 6 && a.weekday === 3
        && a.date === 15 && a.month === 7 && a.match === 'all' && a.enabled);
    await rtc.disableAlarm(0);

    const now = await rtc.getDatetime();
    await rtc.setAlarm(1, { second: (now.second + 1) % 60, match: 'seconds' });
    await sleep(1500);
    checkTrue('alarm_flag_set', ((await rtc.pollInterrupt()) & MCP7940NFull.SOURCE_ALARM1) !== 0);
    checkTrue('alarm_flag_cleared', !(await rtc.alarmFlag(1)));
    await rtc.disableAlarm(1);

    await rtc.setTrim(10.0);
    checkTrue('trim_roundtrip', Math.abs((await rtc.getTrim()) - 10.17) < 0.1);
    await rtc.setTrim(0);

    await connection.close();

    console.log(`===DONE: ${passed} passed, ${failed} failed===`);
    process.exit(failed === 0 ? 0 : 1);
}

main();
