'use strict';

const { I2CConnection } = require('../../packages/periph/src/connection/i2c');
const { DS1307Full } = require('../../packages/periph/src/chips/rtc/ds1307');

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
    const rtc = new DS1307Full(connection);
    await rtc.init();
    checkTrue('init', true);

    await rtc.setDatetime(2026, 11, 29, 7, 12, 0, 0);
    const dt = await rtc.getDatetime();
    checkTrue('datetime_roundtrip_date', dt.year === 2026 && dt.month === 11 && dt.day === 29 && dt.weekday === 7);
    checkTrue('datetime_roundtrip_time', dt.hour === 12 && dt.minute === 0 && dt.second <= 2);
    checkTrue('running_after_set_datetime', (await rtc.isRunning()) && (await rtc.valid()));

    await rtc.halt();
    checkTrue('halted', !(await rtc.isRunning()));
    await rtc.start();
    checkTrue('restarted', await rtc.isRunning());

    await rtc.setTime(21, 15, 0);
    let t = await rtc.getTime();
    checkTrue('time_roundtrip', t.hour === 21 && t.minute === 15 && t.second <= 2);
    await rtc.setDate(2024, 2, 29, 4);
    const d = await rtc.getDate();
    checkTrue('date_roundtrip', d.year === 2024 && d.month === 2 && d.day === 29 && d.weekday === 4);

    await rtc.setHourMode(true);
    t = await rtc.getTime();
    checkTrue('hour_mode_12h_keeps_hour', t.hour === 21);
    await rtc.setHourMode(false);
    t = await rtc.getTime();
    checkTrue('hour_mode_24h_keeps_hour', t.hour === 21);

    await rtc.setSquareWave(1);
    checkTrue('square_wave_1hz', ((await rtc.getControl()) & 0x13) === 0x10);
    await rtc.setOutput(true);
    checkTrue('output_high', ((await rtc.getControl()) & 0x90) === 0x80);
    await rtc.setOutput(false);
    checkTrue('output_low', ((await rtc.getControl()) & 0x90) === 0x00);

    await rtc.writeRam(0, Buffer.from('Periph'));
    checkTrue('ram_roundtrip', (await rtc.readRam(0, 6)).toString() === 'Periph');
    await rtc.writeRam(55, [0x5A]);
    checkTrue('ram_last_byte', (await rtc.readRam(55, 1))[0] === 0x5A);

    await connection.close();
    console.log(`===DONE: ${passed} passed, ${failed} failed===`);
    process.exit(failed === 0 ? 0 : 1);
}

main().catch((e) => {
    console.log('FAIL exception', e.message);
    console.log(`===DONE: ${passed} passed, ${failed + 1} failed===`);
    process.exit(1);
});
