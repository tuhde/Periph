'use strict';
const { I2CConnectionMock } = require('../../packages/periph/src/connection/i2c_mock');
const {
    DS1371Minimal, DS1371Full, secondsToDatetime, datetimeToSeconds,
} = require('../../packages/periph/src/chips/rtc/ds1371');

let passed = 0;
let failed = 0;

function checkTrue(label, condition) {
    if (condition) { console.log('PASS', label); passed++; }
    else { console.log('FAIL', label); failed++; }
}

function same(a, b) {
    return JSON.stringify(a) === JSON.stringify(b);
}

// Register writes only (a read logs its 1-byte pointer write too).
function regWrites(conn) {
    return conn.writes.filter((w) => w.length >= 2).map((w) => Array.from(w));
}

function make(control = 0x06, status = 0x80) {
    const conn = new I2CConnectionMock();
    conn.setRegister(0x00, [0, 0, 0, 0, 0, 0, 0, control, status]);
    return conn;
}

function reg(conn, r) {
    return conn.registers.get(r);
}

async function throws(fn) {
    try { await fn(); } catch (e) { return e instanceof RangeError; }
    return false;
}

function dt(y, mo, d, wd, h, mi, s) {
    return { year: y, month: mo, day: d, weekday: wd, hour: h, minute: mi, second: s };
}

async function main() {
    // Counter: little-endian 32 bit; setSeconds clears OSF with STATUS = 0x01.
    {
        const conn = make();
        conn.setRegister(0x00, [0x80, 0x1C, 0x3E, 0x6B]);
        const rtc = new DS1371Minimal(conn);
        await rtc.init();
        checkTrue('init_no_writes', regWrites(conn).length === 0);
        checkTrue('get_seconds_little_endian', (await rtc.getSeconds()) === 0x6B3E1C80);
        await rtc.setSeconds(0x12345678);
        const w = regWrites(conn);
        checkTrue('set_seconds_bytes', same(w[0], [0x00, 0x78, 0x56, 0x34, 0x12]));
        checkTrue('set_seconds_clears_osf', same(w[1], [0x08, 0x01]));
        conn.setRegister(0x00, [0xFF, 0xFF, 0xFF, 0xFF]);
        checkTrue('get_seconds_unsigned', (await rtc.getSeconds()) === 0xFFFFFFFF);
        checkTrue('set_seconds_range', (await throws(() => rtc.setSeconds(-1))) && (await throws(() => rtc.setSeconds(2 ** 32))));
    }

    // Calendar conversion.
    checkTrue('epoch', same(secondsToDatetime(0), dt(1970, 1, 1, 4, 0, 0, 0)));
    checkTrue('y2k38', same(secondsToDatetime(0x7FFFFFFF), dt(2038, 1, 19, 2, 3, 14, 7)));
    checkTrue('max', same(secondsToDatetime(0xFFFFFFFF), dt(2106, 2, 7, 7, 6, 28, 15)));
    checkTrue('leap_day', same(secondsToDatetime(951782400), dt(2000, 2, 29, 2, 0, 0, 0)));
    checkTrue('to_seconds', datetimeToSeconds(2027, 1, 1, 12, 0, 0) === 1798804800);
    checkTrue('to_seconds_max', datetimeToSeconds(2106, 2, 7, 6, 28, 15) === 0xFFFFFFFF);
    checkTrue('to_seconds_overflow', await throws(() => datetimeToSeconds(2106, 2, 7, 6, 28, 16)));
    checkTrue('to_seconds_bad_day', await throws(() => datetimeToSeconds(2027, 2, 29, 0, 0, 0)));
    checkTrue('to_seconds_before_epoch', await throws(() => datetimeToSeconds(1969, 12, 31, 0, 0, 0)));

    // getDatetime / setDatetime through the mock.
    {
        const conn = make();
        conn.setRegister(0x00, [0xC0, 0x87, 0x37, 0x6B]);
        const rtc = new DS1371Minimal(conn);
        checkTrue('get_datetime', same(await rtc.getDatetime(), dt(2027, 1, 1, 5, 11, 2, 24)));
        await rtc.setDatetime(2027, 1, 1, 5, 12, 0, 0);
        checkTrue('set_datetime_counter', (await rtc.getSeconds()) === 1798804800);
        checkTrue('set_datetime_bad_weekday', await throws(() => rtc.setDatetime(2027, 1, 1, 0, 12, 0, 0)));
    }

    // Oscillator flag and control, square wave.
    {
        const conn = make(0x06, 0x81);
        const rtc = new DS1371Full(conn);
        checkTrue('oscillator_stopped', await rtc.oscillatorStopped());
        await rtc.clearOscillatorFlag();
        const w = regWrites(conn);
        checkTrue('clear_oscillator_flag', same(w[w.length - 1], [0x08, 0x01]));
        await rtc.stopOscillator();
        checkTrue('stop_oscillator', reg(conn, 0x07) === 0x86);
        await rtc.startOscillator();
        checkTrue('start_oscillator', reg(conn, 0x07) === 0x06);
        await rtc.setSquareWave(4096);
        checkTrue('square_wave_4096', reg(conn, 0x07) === 0x02);
        await rtc.setSquareWave(null);
        checkTrue('square_wave_off', reg(conn, 0x07) === 0x0A);
        checkTrue('square_wave_bad', await throws(() => rtc.setSquareWave(2)));
        checkTrue('get_control', (await rtc.getControl()) === 0x0A);
    }

    // Alarm: WACE cleared before the counter write, set after.
    {
        const conn = make(0x66);
        const rtc = new DS1371Full(conn);
        await rtc.setAlarm(5);
        checkTrue('alarm_sequence', same(regWrites(conn), [[0x07, 0x06], [0x04, 5, 0, 0], [0x07, 0x4F]]));
        await rtc.setAlarm(0x123456, false);
        checkTrue('alarm_no_interrupt', reg(conn, 0x07) === 0x4E && reg(conn, 0x06) === 0x12);
        checkTrue('alarm_range', (await throws(() => rtc.setAlarm(0))) && (await throws(() => rtc.setAlarm(0x1000000))));
    }

    // Watchdog: WD/ALM set, WACE toggled 0 -> 1, INTCN = AIE = 1; RAM.
    {
        const conn = make(0x46);
        const rtc = new DS1371Full(conn);
        await rtc.setWatchdog(2048);
        checkTrue('watchdog_sequence', same(regWrites(conn), [[0x07, 0x26], [0x04, 0x00, 0x08, 0x00], [0x07, 0x6F]]));
        checkTrue('get_watchdog', (await rtc.getWatchdog()) === 2048);
        const before = conn.writes.length;
        await rtc.feedWatchdog();
        checkTrue('feed_watchdog_reads', conn.writes.length === before + 1 && same(Array.from(conn.writes[before]), [0x04]));
        checkTrue('watchdog_range', await throws(() => rtc.setWatchdog(0)));
        await rtc.disableAlarm();
        checkTrue('disable_alarm', reg(conn, 0x07) === 0x2E);
        await rtc.writeRam([1, 2, 3]);
        checkTrue('ram_roundtrip', same(Array.from(await rtc.readRam()), [1, 2, 3]));
        checkTrue('ram_length', await throws(() => rtc.writeRam([1, 2])));
    }

    // Alarm flag and interrupt polling.
    {
        const conn = make(0x06, 0x81);
        const rtc = new DS1371Full(conn);
        checkTrue('alarm_flag', await rtc.alarmFlag());
        await rtc.clearAlarmFlag();
        checkTrue('clear_alarm_flag_keeps_osf', reg(conn, 0x08) === 0x80);
        conn.setRegister(0x08, [0x01]);
        checkTrue('poll_interrupt_status', (await rtc.pollInterrupt()) === DS1371Full.STATUS_ALARM);
        checkTrue('poll_interrupt_cleared', reg(conn, 0x08) === 0x00);
        const n = regWrites(conn).length;
        checkTrue('poll_interrupt_idle', (await rtc.pollInterrupt()) === 0 && regWrites(conn).length === n);
    }

    // enable/disable interrupt.
    {
        const conn = make(0x06);
        const rtc = new DS1371Full(conn);
        await rtc.enableInterrupt(DS1371Full.SOURCE_WATCHDOG);
        checkTrue('enable_watchdog', same(regWrites(conn), [[0x07, 0x26], [0x07, 0x6F]]));
        await rtc.enableInterrupt(DS1371Full.SOURCE_ALARM);
        checkTrue('enable_alarm', reg(conn, 0x07) === 0x4F);
        await rtc.disableInterrupt(DS1371Full.SOURCE_ALARM);
        checkTrue('disable_interrupt', reg(conn, 0x07) === 0x06);
        checkTrue('interrupt_bad_source', (await throws(() => rtc.enableInterrupt(3))) && (await throws(() => rtc.disableInterrupt(0))));
    }

    // onInterrupt via an INT pin: callback gets the STATUS byte only when AF is set.
    {
        const conn = make(0x06, 0x01);
        let handler = null;
        conn.intPin = {
            onEdge: async (h) => { handler = h; },
            offEdge: async () => { handler = null; },
        };
        const rtc = new DS1371Full(conn);
        const got = [];
        await rtc.onInterrupt((s) => got.push(s));
        await handler();
        await handler();
        checkTrue('on_interrupt_callback', same(got, [0x01]));
        await rtc.offInterrupt();
        checkTrue('off_interrupt', handler === null);
    }

    console.log(`===DONE: ${passed} passed, ${failed} failed===`);
    process.exit(failed === 0 ? 0 : 1);
}

main();
