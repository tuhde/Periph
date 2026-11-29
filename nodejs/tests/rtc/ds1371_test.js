'use strict';

const { I2CConnection } = require('../../packages/periph/src/connection/i2c');
const { DS1371Full } = require('../../packages/periph/src/chips/rtc/ds1371');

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
    const rtc = new DS1371Full(connection);
    await rtc.init();
    checkTrue('init', true);

    await rtc.setSeconds(1798761600);
    const seconds = await rtc.getSeconds();
    checkTrue('seconds_roundtrip', seconds >= 1798761600 && seconds <= 1798761602);

    await rtc.setDatetime(2027, 1, 1, 5, 12, 0, 0);
    const dt = await rtc.getDatetime();
    checkTrue('datetime_roundtrip_date', dt.year === 2027 && dt.month === 1 && dt.day === 1 && dt.weekday === 5);
    checkTrue('datetime_roundtrip_time', dt.hour === 12 && dt.minute === 0);
    checkTrue('oscillator_running_after_set', !(await rtc.oscillatorStopped()));

    await rtc.setSquareWave(1);
    checkTrue('square_wave_1hz', ((await rtc.getControl()) & 0x0E) === 0x00);

    await rtc.disableAlarm();
    await rtc.writeRam([0x12, 0x34, 0x56]);
    const ram = await rtc.readRam();
    checkTrue('ram_roundtrip', ram[0] === 0x12 && ram[1] === 0x34 && ram[2] === 0x56);

    await rtc.setAlarm(1, true);
    checkTrue('alarm_control_bits', ((await rtc.getControl()) & 0x69) === 0x49);
    await new Promise((r) => setTimeout(r, 2200));
    checkTrue('alarm_flag_set', await rtc.alarmFlag());
    await rtc.clearAlarmFlag();
    await rtc.disableInterrupt(DS1371Full.SOURCE_ALARM);
    checkTrue('alarm_flag_cleared', !(await rtc.alarmFlag()));

    await connection.close();

    console.log(`===DONE: ${passed} passed, ${failed} failed===`);
    process.exit(failed === 0 ? 0 : 1);
}

main();
