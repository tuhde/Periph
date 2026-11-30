'use strict';
const { I2CConnectionMock } = require('../../packages/periph/src/connection/i2c_mock');
const { MAX31341Minimal, MAX31341Full } = require('../../packages/periph/src/chips/rtc/max31341');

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

function make(cfg1 = 0x0E, cfg2 = 0x0C, revid = 0x10) {
    const conn = new I2CConnectionMock();
    conn.setRegister(0x00, [cfg1, cfg2, 0, 0, 0, 0]);
    conn.setRegister(0x59, [revid]);
    return conn;
}

function reg(conn, r) {
    return conn.registers.get(r) || 0;
}

async function throws(fn, cls = RangeError) {
    try { await fn(); } catch (e) { return e instanceof cls; }
    return false;
}

const delays = [];

async function create(cls, conn) {
    const rtc = new cls(conn);
    rtc._delay = async (ms) => { delays.push(ms); };
    await rtc.init();
    return rtc;
}

async function main() {
    // init from the power-up state: SWRSTN = 1, OSCONZ = 0, other bits kept.
    {
        const conn = make();
        const rtc = new MAX31341Minimal(conn);
        checkTrue('constructor_no_bus_access', conn.writes.length === 0);
        await rtc.init();
        checkTrue('init_leaves_reset', same(regWrites(conn), [[0x00, 0x07]]));
    }
    {
        const conn = make(0x07);
        await create(MAX31341Minimal, conn);
        checkTrue('init_running_no_write', regWrites(conn).length === 0);
    }
    {
        const conn = make(0x07, 0x08);
        await create(MAX31341Minimal, conn);
        checkTrue('init_sets_rd_rtc', same(regWrites(conn), [[0x01, 0x0C]]));
    }
    checkTrue('init_bad_revid', await throws(() => create(MAX31341Minimal, make(0x0E, 0x0C, 0x20)), Error));

    // Calendar.
    {
        const conn = make(0x07);
        conn.setRegister(0x06, [0x07, 0x45, 0x13, 0x01, 0x30, 0x11, 0x26]);
        const rtc = await create(MAX31341Minimal, conn);
        checkTrue('get_datetime', same(await rtc.getDatetime(),
            { year: 2026, month: 11, day: 30, weekday: 1, hour: 13, minute: 45, second: 7 }));
        conn.setRegister(0x0B, [0x82, 0x05]);
        const d = await rtc.getDatetime();
        checkTrue('get_datetime_century', d.year === 2105 && d.month === 2);
    }
    {
        const conn = make(0x07);
        const rtc = await create(MAX31341Minimal, conn);
        delays.length = 0;
        await rtc.setDatetime(2026, 11, 30, 1, 23, 59, 58);
        const w = regWrites(conn);
        checkTrue('set_datetime_burst', same(w[0], [0x06, 0x58, 0x59, 0x23, 0x01, 0x30, 0x11, 0x26]));
        checkTrue('set_datetime_set_rtc_pulse', same(w.slice(1), [[0x01, 0x0E], [0x01, 0x0C]]) && same(delays, [10]));
        conn.writes.length = 0;
        await rtc.setDatetime(2199, 12, 31, 7, 0, 0, 0);
        checkTrue('set_datetime_century', same(regWrites(conn)[0], [0x06, 0x00, 0x00, 0x00, 0x07, 0x31, 0x92, 0x99]));
        checkTrue('set_datetime_range',
            (await throws(() => rtc.setDatetime(1999, 1, 1, 1, 0, 0, 0)))
            && (await throws(() => rtc.setDatetime(2200, 1, 1, 1, 0, 0, 0)))
            && (await throws(() => rtc.setDatetime(2026, 13, 1, 1, 0, 0, 0)))
            && (await throws(() => rtc.setDatetime(2026, 1, 1, 0, 0, 0, 0)))
            && (await throws(() => rtc.setDatetime(2026, 1, 1, 1, 24, 0, 0))));
    }

    // Full.
    const conn = make(0x07);
    const rtc = await create(MAX31341Full, conn);
    const F = MAX31341Full;

    conn.setRegister(0x05, [F.STATUS_OSC_STOP | F.SOURCE_ALARM1]);
    checkTrue('oscillator_stopped_true', (await rtc.oscillatorStopped()) === true);
    conn.setRegister(0x05, [0]);
    checkTrue('oscillator_stopped_consumed', (await rtc.oscillatorStopped()) === false);
    checkTrue('alarm_flag_kept', (await rtc.alarmFlag(1)) === true);
    checkTrue('alarm_flag_consumed', (await rtc.alarmFlag(1)) === false);
    conn.setRegister(0x05, [F.SOURCE_TIMER]);
    checkTrue('alarm2_flag_false', (await rtc.alarmFlag(2)) === false);
    conn.setRegister(0x05, [F.SOURCE_ALARM2]);
    checkTrue('clear_flags_merged', (await rtc.clearFlags()) === (F.SOURCE_TIMER | F.SOURCE_ALARM2));
    conn.setRegister(0x05, [0]);
    checkTrue('clear_flags_empty', (await rtc.pollInterrupt()) === 0);

    conn.writes.length = 0;
    await rtc.stopOscillator();
    await rtc.startOscillator();
    await rtc.softReset();
    checkTrue('oscillator_and_reset', same(regWrites(conn), [[0x00, 0x0F], [0x00, 0x07], [0x00, 0x06], [0x00, 0x07]]));

    // Alarms.
    conn.writes.length = 0;
    await rtc.setAlarm(1, { second: 30, minute: 15, hour: 7 });
    checkTrue('set_alarm1_hms', same(regWrites(conn)[0], [0x0D, 0x30, 0x15, 0x07, 0x80]) && (reg(conn, 0x04) & 0x01));
    checkTrue('get_alarm1_hms', same(await rtc.getAlarm(1), { second: 30, minute: 15, hour: 7, day: null, date: null }));
    conn.writes.length = 0;
    await rtc.setAlarm(1, { second: 0, minute: 0, hour: 12, day: 5 });
    checkTrue('set_alarm1_day', same(regWrites(conn)[0], [0x0D, 0x00, 0x00, 0x12, 0x45]));
    checkTrue('get_alarm1_day', same(await rtc.getAlarm(1), { second: 0, minute: 0, hour: 12, day: 5, date: null }));
    conn.writes.length = 0;
    await rtc.setAlarm(1);
    checkTrue('set_alarm1_every_second', same(regWrites(conn)[0], [0x0D, 0x80, 0x80, 0x80, 0x80]));
    conn.writes.length = 0;
    await rtc.setAlarm(2, { minute: 5, hour: 6, date: 31 });
    checkTrue('set_alarm2_date', same(regWrites(conn)[0], [0x11, 0x05, 0x06, 0x31]) && (reg(conn, 0x04) & 0x02));
    checkTrue('get_alarm2_date', same(await rtc.getAlarm(2), { second: null, minute: 5, hour: 6, day: null, date: 31 }));
    await rtc.disableAlarm(2);
    checkTrue('disable_alarm2', (reg(conn, 0x04) & 0x03) === 0x01);
    checkTrue('alarm_invalid',
        (await throws(() => rtc.setAlarm(3)))
        && (await throws(() => rtc.setAlarm(2, { second: 1 })))
        && (await throws(() => rtc.setAlarm(1, { minute: 1 })))
        && (await throws(() => rtc.setAlarm(1, { second: 0, minute: 0, hour: 0, day: 1, date: 1 })))
        && (await throws(() => rtc.setAlarm(1, { second: 60 })))
        && (await throws(() => rtc.setAlarm(2, { minute: 0, hour: 0, day: 8 })))
        && (await throws(() => rtc.getAlarm(0)))
        && (await throws(() => rtc.alarmFlag(3))));

    // Square wave and external clock.
    await rtc.setSquareWave(1);
    checkTrue('square_wave_1hz', reg(conn, 0x00) === 0x01);
    await rtc.setSquareWave(8192);
    checkTrue('square_wave_8192', reg(conn, 0x00) === 0x05);
    await rtc.setSquareWave(null);
    checkTrue('square_wave_off', reg(conn, 0x00) === 0x45);
    checkTrue('square_wave_invalid', await throws(() => rtc.setSquareWave(2)));
    conn.setRegister(0x00, [0x07]);
    await rtc.setExternalClock(50);
    checkTrue('ext_clock_50', reg(conn, 0x00) === 0x97 && reg(conn, 0x58) === 0x01);
    await rtc.setExternalClock(1);
    checkTrue('ext_clock_1', reg(conn, 0x00) === 0x87 && reg(conn, 0x58) === 0x00);
    await rtc.setExternalClock(null);
    checkTrue('ext_clock_off', reg(conn, 0x00) === 0x07 && reg(conn, 0x58) === 0x02);
    checkTrue('ext_clock_invalid', await throws(() => rtc.setExternalClock(100)));

    // Timer.
    conn.writes.length = 0;
    await rtc.setTimer(32, 16, true);
    checkTrue('set_timer_sequence', same(regWrites(conn), [[0x03, 0x07], [0x15, 32], [0x03, 0x17]]));
    await rtc.pauseTimer();
    checkTrue('pause_timer', reg(conn, 0x03) === 0x37);
    await rtc.resumeTimer();
    checkTrue('resume_timer', reg(conn, 0x03) === 0x17);
    await rtc.stopTimer();
    checkTrue('stop_timer', reg(conn, 0x03) === 0x07);
    conn.setRegister(0x14, [0x2A]);
    checkTrue('read_timer', (await rtc.readTimer()) === 0x2A);
    checkTrue('timer_invalid', (await throws(() => rtc.setTimer(0, 16))) && (await throws(() => rtc.setTimer(256, 16)))
        && (await throws(() => rtc.setTimer(10, 100))));

    // Comparator, power management, trickle charger.
    conn.setRegister(0x56, [0x0D]);
    await rtc.setComparator(2.0, true);
    checkTrue('comparator', reg(conn, 0x56) === 0x0C && (reg(conn, 0x01) & 0x30) === 0x20 && (reg(conn, 0x02) & 0x40));
    await rtc.setComparator(1.3);
    checkTrue('comparator_falling', (reg(conn, 0x01) & 0x30) === 0x00 && !(reg(conn, 0x02) & 0x40));
    checkTrue('comparator_invalid', await throws(() => rtc.setComparator(1.5)));
    await rtc.setPowerManagement();
    checkTrue('power_management_auto', reg(conn, 0x56) === 0x01);
    await rtc.setPowerManagement(true);
    checkTrue('power_management_backup', reg(conn, 0x56) === 0x0D);
    await rtc.setPowerManagement(false);
    checkTrue('power_management_vcc', reg(conn, 0x56) === 0x05);
    await rtc.setTrickleCharger(3);
    checkTrue('trickle_3k', reg(conn, 0x57) === 0x08);
    await rtc.setTrickleCharger(11, true);
    checkTrue('trickle_11k_diode', reg(conn, 0x57) === 0x0F);
    await rtc.setTrickleCharger(null);
    checkTrue('trickle_off', reg(conn, 0x57) === 0x00);
    checkTrue('trickle_invalid', await throws(() => rtc.setTrickleCharger(4)));

    await rtc.setDigitalInterruptPolarity(true);
    checkTrue('eip1_rising', (reg(conn, 0x02) & 0x20) !== 0);
    await rtc.setDigitalInterruptPolarity(false);
    checkTrue('eip1_falling', (reg(conn, 0x02) & 0x20) === 0);
    conn.setRegister(0x01, [0x0C]);
    await rtc.setTimeout(false);
    checkTrue('timeout_off', reg(conn, 0x01) === 0x04);
    await rtc.setTimeout(true);
    checkTrue('timeout_on', reg(conn, 0x01) === 0x0C);

    conn.writes.length = 0;
    await rtc.enterDataRetention();
    await rtc.exitDataRetention();
    checkTrue('data_retention', same(regWrites(conn), [[0x01, 0x4C], [0x00, 0x0F], [0x01, 0x0C], [0x00, 0x07]]));

    // RAM.
    conn.writes.length = 0;
    await rtc.writeRam(60, Buffer.from('abcd'));
    checkTrue('write_ram', same(regWrites(conn), [[0x52, 0x61, 0x62, 0x63, 0x64]]));
    checkTrue('read_ram', (await rtc.readRam(60, 4)).toString() === 'abcd');
    checkTrue('ram_invalid', (await throws(() => rtc.readRam(61, 4))) && (await throws(() => rtc.readRam(64, 1)))
        && (await throws(() => rtc.readRam(0, 0))) && (await throws(() => rtc.writeRam(63, [1, 2]))));

    checkTrue('revision', (await rtc.revision()) === 0x1);

    // Interrupt enable.
    conn.setRegister(0x00, [0x07]);
    conn.setRegister(0x04, [0x00]);
    await rtc.enableInterrupt(F.SOURCE_TIMER | F.SOURCE_DIGITAL | F.SOURCE_ANALOG);
    checkTrue('enable_interrupt', reg(conn, 0x04) === 0x34 && reg(conn, 0x00) === 0x47);
    await rtc.disableInterrupt(F.SOURCE_DIGITAL);
    checkTrue('disable_interrupt', reg(conn, 0x04) === 0x24);
    checkTrue('interrupt_invalid', (await throws(() => rtc.enableInterrupt(0))) && (await throws(() => rtc.enableInterrupt(0x08)))
        && (await throws(() => rtc.disableInterrupt(0x40))));

    // Callback delivery through the polling timer.
    const got = [];
    conn.setRegister(0x05, [F.SOURCE_ALARM2]);
    await rtc.onInterrupt((status) => got.push(status));
    await new Promise((resolve) => setTimeout(resolve, 20));
    conn.setRegister(0x05, [0]);
    await new Promise((resolve) => setTimeout(resolve, 20));
    await rtc.offInterrupt();
    checkTrue('callback_status', got.length >= 1 && got.every((s) => s === F.SOURCE_ALARM2));

    console.log(`===DONE: ${passed} passed, ${failed} failed===`);
    process.exit(failed ? 1 : 0);
}

main();
