'use strict';
const { I2CConnectionMock } = require('../../packages/periph/src/connection/i2c_mock');
const { DS1307Minimal, DS1307Full } = require('../../packages/periph/src/chips/rtc/ds1307');

let passed = 0;
let failed = 0;

function checkTrue(label, condition) {
    if (condition) { console.log('PASS', label); passed++; }
    else { console.log('FAIL', label); failed++; }
}

function checkEq(label, got, expected) {
    if (got === expected) { console.log('PASS', label); passed++; }
    else { console.log(`FAIL ${label}: got ${got}, expected ${expected}`); failed++; }
}

const reg = (conn, r) => conn.registers.get(r) ?? 0;
// Register writes carry the register byte plus at least one data byte.
const dataWrites = (conn) => conn.writes.filter((b) => b.length >= 2).map((b) => Array.from(b));
const same = (a, b) => JSON.stringify(a) === JSON.stringify(b);

async function rejects(fn) {
    try { await fn(); } catch (e) { return e instanceof RangeError; }
    return false;
}

async function full(conn) {
    const rtc = new DS1307Full(conn);
    await rtc.init();
    return rtc;
}

async function main() {
    // init(): reads SECONDS once, writes nothing.
    {
        const conn = new I2CConnectionMock();
        await new DS1307Minimal(conn).init();
        checkTrue('init_reads_seconds', conn.writes.length === 1 && same(Array.from(conn.writes[0]), [0x00]));
        checkTrue('init_no_write', dataWrites(conn).length === 0);
    }

    // getDatetime: 2026-11-29 Sunday 14:30:45, CH set (masked off); 12-hour decoding.
    {
        const conn = new I2CConnectionMock();
        conn.setRegister(0x00, [0xC5, 0x30, 0x14, 0x07, 0x29, 0x11, 0x26]);
        const rtc = new DS1307Minimal(conn);
        await rtc.init();
        checkTrue('get_datetime', same(await rtc.getDatetime(),
            { year: 2026, month: 11, day: 29, weekday: 7, hour: 14, minute: 30, second: 45 }));
        for (const [raw, hour, label] of [[0x62, 14, '12h_pm'], [0x52, 0, '12am'], [0x72, 12, '12pm'],
            [0x51, 11, '11am'], [0x23, 23, '23h']]) {
            conn.setRegister(0x02, [raw]);
            checkEq(`get_datetime_${label}`, (await rtc.getDatetime()).hour, hour);
        }
    }

    // setDatetime: one 7-byte write at 0x00, CH = 0, 24-hour mode; range checks write nothing.
    {
        const conn = new I2CConnectionMock();
        conn.setRegister(0x00, [0x80, 0x00, 0x40]);
        const rtc = new DS1307Minimal(conn);
        await rtc.init();
        conn.writes.length = 0;
        await rtc.setDatetime(2026, 11, 29, 7, 23, 59, 58);
        checkTrue('set_datetime_one_write', same(dataWrites(conn), [[0x00, 0x58, 0x59, 0x23, 0x07, 0x29, 0x11, 0x26]]));
        conn.writes.length = 0;
        const bad = [
            [2100, 1, 1, 5, 0, 0, 0], [1999, 1, 1, 5, 0, 0, 0], [2026, 1, 1, 0, 0, 0, 0],
            [2026, 1, 1, 8, 0, 0, 0], [2026, 13, 1, 1, 0, 0, 0], [2026, 1, 32, 1, 0, 0, 0],
            [2026, 1, 1, 1, 24, 0, 0], [2026, 1, 1, 1, 0, 60, 0], [2026, 1, 1, 1, 0, 0, 60],
        ];
        let all = true;
        for (const b of bad) all = all && (await rejects(() => rtc.setDatetime(...b)));
        checkTrue('set_datetime_rejects_out_of_range', all);
        checkTrue('set_datetime_rejected_no_write', dataWrites(conn).length === 0);
    }

    // CH: halt / start keep the seconds; isRunning / valid follow CH.
    {
        const conn = new I2CConnectionMock();
        conn.setRegister(0x00, [0x42]);
        const rtc = await full(conn);
        checkTrue('is_running_true', (await rtc.isRunning()) && (await rtc.valid()));
        await rtc.halt();
        checkEq('halt', reg(conn, 0x00), 0xC2);
        checkTrue('is_running_false', !(await rtc.isRunning()) && !(await rtc.valid()));
        await rtc.start();
        checkEq('start', reg(conn, 0x00), 0x42);
    }

    // Partial reads.
    {
        const conn = new I2CConnectionMock();
        conn.setRegister(0x00, [0x05, 0x07, 0x69, 0x03, 0x31, 0x12, 0x99]);
        const rtc = await full(conn);
        checkTrue('get_time_12h', same(await rtc.getTime(), { hour: 21, minute: 7, second: 5 }));
        checkTrue('get_date', same(await rtc.getDate(), { year: 2099, month: 12, day: 31, weekday: 3 }));
    }

    // setTime keeps CH and the 12-hour mode; setDate writes 0x03-0x06.
    {
        const conn = new I2CConnectionMock();
        conn.setRegister(0x00, [0x80, 0x00, 0x40]);
        const rtc = await full(conn);
        conn.writes.length = 0;
        await rtc.setTime(13, 45, 30);
        checkTrue('set_time_keeps_ch_12h', same(dataWrites(conn), [[0x00, 0xB0, 0x45, 0x61]]));
        conn.setRegister(0x00, [0x00, 0x00, 0x00]);
        conn.writes.length = 0;
        await rtc.setTime(0, 0, 9);
        checkTrue('set_time_24h', same(dataWrites(conn), [[0x00, 0x09, 0x00, 0x00]]));
        checkTrue('set_time_rejects', await rejects(() => rtc.setTime(24, 0, 0)));
        conn.writes.length = 0;
        await rtc.setDate(2024, 2, 29, 4);
        checkTrue('set_date', same(dataWrites(conn), [[0x03, 0x04, 0x29, 0x02, 0x24]]));
        checkTrue('set_date_rejects', await rejects(() => rtc.setDate(2026, 0, 1, 1)));
    }

    // 12/24-hour switch re-enters the hour.
    {
        const conn = new I2CConnectionMock();
        conn.setRegister(0x02, [0x00]);
        const rtc = await full(conn);
        await rtc.setHourMode(true);
        checkEq('hour_mode_midnight_12h', reg(conn, 0x02), 0x52);
        conn.setRegister(0x02, [0x12]);
        await rtc.setHourMode(true);
        checkEq('hour_mode_noon_12h', reg(conn, 0x02), 0x72);
        conn.setRegister(0x02, [0x23]);
        await rtc.setHourMode(true);
        checkEq('hour_mode_23_12h', reg(conn, 0x02), 0x71);
        await rtc.setHourMode(false);
        checkEq('hour_mode_back_24h', reg(conn, 0x02), 0x23);
    }

    // CONTROL: square wave keeps OUT, setOutput clears SQWE and keeps RS.
    {
        const conn = new I2CConnectionMock();
        conn.setRegister(0x07, [0x83]);
        const rtc = await full(conn);
        for (const [hz, value] of [[1, 0x90], [4096, 0x91], [8192, 0x92], [32768, 0x93]]) {
            await rtc.setSquareWave(hz);
            checkEq(`square_wave_${hz}`, reg(conn, 0x07), value);
        }
        await rtc.setSquareWave(null);
        checkEq('square_wave_off', reg(conn, 0x07), 0x83);
        checkTrue('square_wave_rejects', await rejects(() => rtc.setSquareWave(512)));
        await rtc.setSquareWave(1);
        await rtc.setOutput(false);
        checkEq('output_low', reg(conn, 0x07), 0x00);
        await rtc.setOutput(true);
        checkTrue('output_high', reg(conn, 0x07) === 0x80 && (await rtc.getControl()) === 0x80);
    }

    // RAM: offset 0x08, range checks, no wrap.
    {
        const conn = new I2CConnectionMock();
        const rtc = await full(conn);
        conn.writes.length = 0;
        await rtc.writeRam(0, Buffer.from('Hi'));
        checkTrue('write_ram', same(dataWrites(conn), [[0x08, 0x48, 0x69]]));
        checkTrue('read_ram', (await rtc.readRam(0, 2)).toString() === 'Hi');
        await rtc.writeRam(55, [0xA5]);
        checkTrue('write_ram_last', reg(conn, 0x3F) === 0xA5 && (await rtc.readRam(55, 1))[0] === 0xA5);
        checkTrue('ram_rejects_address', await rejects(() => rtc.readRam(56, 1)));
        checkTrue('ram_rejects_wrap', (await rejects(() => rtc.readRam(50, 7))) && (await rejects(() => rtc.writeRam(55, [1, 2]))));
        checkTrue('ram_rejects_empty', (await rejects(() => rtc.readRam(0, 0))) && (await rejects(() => rtc.writeRam(0, []))));
    }

    console.log(`===DONE: ${passed} passed, ${failed} failed===`);
    process.exit(failed === 0 ? 0 : 1);
}

main();
