'use strict';
const { I2CConnectionMock } = require('../../packages/periph/src/connection/i2c_mock');
const { PCF8563Minimal, PCF8563Full } = require('../../packages/periph/src/chips/rtc/pcf8563');

const _REG_CONTROL_STATUS_1 = 0x00;
const _REG_CONTROL_STATUS_2 = 0x01;
const _REG_VL_SECONDS       = 0x02;
const _REG_CENTURY_MONTHS   = 0x07;
const _REG_MINUTE_ALARM     = 0x09;
const _REG_CLKOUT_CONTROL   = 0x0D;
const _REG_TIMER_CONTROL    = 0x0E;
const _REG_TIMER            = 0x0F;

const { SOURCE_ALARM, SOURCE_TIMER } = PCF8563Full;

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

function lastWrite(conn, reg) {
    const w = conn.writes.filter((b) => b.length === 2 && b[0] === reg);
    return w.length ? w[w.length - 1][1] : -1;
}

function reg(conn, r) {
    return conn.registers.get(r) || 0;
}

async function expectRangeError(label, fn) {
    try {
        await fn();
        checkTrue(label, false);
    } catch (e) {
        checkTrue(label, e instanceof RangeError);
    }
}

async function full(conn) {
    const rtc = new PCF8563Full(conn);
    await rtc.init();
    return rtc;
}

async function main() {
    // init(): reads only, no writes.
    {
        const conn = new I2CConnectionMock();
        await new PCF8563Minimal(conn).init();
        checkTrue('init_no_writes', !conn.writes.some((b) => b.length > 1));
    }

    // getDatetime: 2026-09-23 Wednesday(3) 14:30:45; VL and C masked off.
    {
        const conn = new I2CConnectionMock();
        conn.setRegister(_REG_VL_SECONDS, [0xC5, 0x30, 0x14, 0x23, 0x03, 0x89, 0x26]);
        const rtc = new PCF8563Minimal(conn);
        await rtc.init();
        const dt = await rtc.getDatetime();
        checkTrue('get_datetime_time', dt.hour === 14 && dt.minute === 30 && dt.second === 45);
        checkTrue('get_datetime_date', dt.year === 2026 && dt.month === 9 && dt.day === 23 && dt.weekday === 3);
    }

    // setDatetime: one 7-byte BCD burst at 0x02, VL = 0, C = 0.
    {
        const conn = new I2CConnectionMock();
        const rtc = new PCF8563Minimal(conn);
        await rtc.init();
        await rtc.setDatetime(2026, 12, 31, 4, 23, 59, 58);
        const data = conn.writes.filter((b) => b.length > 1);
        checkTrue('set_datetime_single_burst', data.length === 1 && data[0][0] === _REG_VL_SECONDS
            && Buffer.from(data[0].slice(1)).equals(Buffer.from([0x58, 0x59, 0x23, 0x31, 0x04, 0x12, 0x26])));
        await expectRangeError('set_datetime_rejects_2100', () => rtc.setDatetime(2100, 1, 1, 5, 0, 0, 0));
        await expectRangeError('set_datetime_rejects_1999', () => rtc.setDatetime(1999, 1, 1, 5, 0, 0, 0));
    }

    // VL: clockValid and clearVl keep the seconds value.
    {
        const conn = new I2CConnectionMock();
        const rtc = await full(conn);
        conn.setRegister(_REG_VL_SECONDS, [0xD9]);
        checkTrue('clock_invalid', !(await rtc.clockValid()));
        await rtc.clearVl();
        checkEq('clear_vl_keeps_seconds', reg(conn, _REG_VL_SECONDS), 0x59);
        checkTrue('clock_valid', await rtc.clockValid());
    }

    // STOP: set/clear, TESTC preserved, TEST1 written 0.
    {
        const conn = new I2CConnectionMock();
        const rtc = await full(conn);
        conn.setRegister(_REG_CONTROL_STATUS_1, [0x88]);
        await rtc.stop();
        checkEq('stop', reg(conn, _REG_CONTROL_STATUS_1), 0x28);
        await rtc.start();
        checkEq('start', reg(conn, _REG_CONTROL_STATUS_1), 0x08);
    }

    // Alarm: null fields disabled, BCD values with AE = 0; AF cleared, TF kept.
    {
        const conn = new I2CConnectionMock();
        const rtc = await full(conn);
        conn.setRegister(_REG_CONTROL_STATUS_2, [0x0E]);
        await rtc.setAlarm({ minute: 45, weekday: 6 });
        checkTrue('set_alarm_registers', [0, 1, 2, 3].map((i) => reg(conn, _REG_MINUTE_ALARM + i)).join() === [0x45, 0x80, 0x80, 0x06].join());
        let a = await rtc.getAlarm();
        checkTrue('get_alarm_roundtrip', a.minute === 45 && a.hour === null && a.day === null && a.weekday === 6);
        checkEq('set_alarm_clears_af_keeps_tf_aie', lastWrite(conn, _REG_CONTROL_STATUS_2), 0x06);
        await rtc.setAlarm({ minute: 0, hour: 23, day: 31 });
        a = await rtc.getAlarm();
        checkTrue('get_alarm_full', a.minute === 0 && a.hour === 23 && a.day === 31 && a.weekday === null);
        conn.setRegister(_REG_CONTROL_STATUS_2, [0x02]);
        await rtc.disableAlarm();
        checkTrue('disable_alarm_registers', [0, 1, 2, 3].every((i) => reg(conn, _REG_MINUTE_ALARM + i) === 0x80));
        checkEq('disable_alarm_aie', lastWrite(conn, _REG_CONTROL_STATUS_2), 0x0C);
    }

    // Timer: Timer_control, value, TI_TP, TE; disable -> TD = 11.
    {
        const conn = new I2CConnectionMock();
        const rtc = await full(conn);
        await rtc.configureTimer(30, '1hz', true);
        checkEq('timer_value', reg(conn, _REG_TIMER), 30);
        checkEq('timer_control', reg(conn, _REG_TIMER_CONTROL), 0x82);
        checkEq('timer_ti_tp', reg(conn, _REG_CONTROL_STATUS_2), 0x1C);
        await rtc.configureTimer(3, '1_60hz');
        checkEq('timer_control_1_60', reg(conn, _REG_TIMER_CONTROL), 0x83);
        checkEq('timer_level', reg(conn, _REG_CONTROL_STATUS_2), 0x0C);
        await rtc.configureTimer(255, '4096hz');
        checkEq('timer_control_4096', reg(conn, _REG_TIMER_CONTROL), 0x80);
        await rtc.disableTimer();
        checkEq('timer_disabled', reg(conn, _REG_TIMER_CONTROL), 0x03);
        conn.setRegister(_REG_TIMER, [17]);
        checkEq('read_timer', await rtc.readTimer(), 17);
        await expectRangeError('timer_rejects_0', () => rtc.configureTimer(0, '1hz'));
        await expectRangeError('timer_rejects_source', () => rtc.configureTimer(5, '2hz'));
    }

    // CLKOUT: FE + FD, null disables.
    {
        const conn = new I2CConnectionMock();
        const rtc = await full(conn);
        await rtc.setClockOutput(1);
        checkEq('clkout_1hz', reg(conn, _REG_CLKOUT_CONTROL), 0x83);
        await rtc.setClockOutput(1024);
        checkEq('clkout_1024', reg(conn, _REG_CLKOUT_CONTROL), 0x81);
        await rtc.setClockOutput(32768);
        checkEq('clkout_32768', reg(conn, _REG_CLKOUT_CONTROL), 0x80);
        await rtc.setClockOutput(null);
        checkEq('clkout_off', reg(conn, _REG_CLKOUT_CONTROL), 0x00);
        await expectRangeError('clkout_rejects_2048', () => rtc.setClockOutput(2048));
    }

    // Century bit keeps the month.
    {
        const conn = new I2CConnectionMock();
        const rtc = await full(conn);
        conn.setRegister(_REG_CENTURY_MONTHS, [0x12]);
        await rtc.setCentury(1);
        checkEq('century_set', reg(conn, _REG_CENTURY_MONTHS), 0x92);
        await rtc.setCentury(0);
        checkEq('century_clear', reg(conn, _REG_CENTURY_MONTHS), 0x12);
    }

    // Flags: read and clear; the other flag is written 1.
    {
        const conn = new I2CConnectionMock();
        const rtc = await full(conn);
        conn.setRegister(_REG_CONTROL_STATUS_2, [0x1F]);
        checkTrue('alarm_flag', await rtc.alarmFlag());
        checkTrue('timer_flag', await rtc.timerFlag());
        await rtc.clearAlarmFlag();
        checkEq('clear_alarm_flag', lastWrite(conn, _REG_CONTROL_STATUS_2), 0x17);
        conn.setRegister(_REG_CONTROL_STATUS_2, [0x1F]);
        await rtc.clearTimerFlag();
        checkEq('clear_timer_flag', lastWrite(conn, _REG_CONTROL_STATUS_2), 0x1B);
        conn.setRegister(_REG_CONTROL_STATUS_2, [0x00]);
        checkTrue('no_flags', !(await rtc.alarmFlag()) && !(await rtc.timerFlag()));
    }

    // pollInterrupt: returns AF/TF, clears only the flags seen set, keeps enables.
    {
        const conn = new I2CConnectionMock();
        const rtc = await full(conn);
        conn.setRegister(_REG_CONTROL_STATUS_2, [0x1B]);
        checkEq('poll_interrupt_alarm', await rtc.pollInterrupt(), SOURCE_ALARM);
        checkEq('poll_interrupt_write', lastWrite(conn, _REG_CONTROL_STATUS_2), 0x17);
        conn.setRegister(_REG_CONTROL_STATUS_2, [0x0C]);
        checkEq('poll_interrupt_both', await rtc.pollInterrupt(), SOURCE_ALARM | SOURCE_TIMER);
        checkEq('poll_interrupt_clears_both', lastWrite(conn, _REG_CONTROL_STATUS_2), 0x00);
        conn.setRegister(_REG_CONTROL_STATUS_2, [0x03]);
        conn.writes.length = 0;
        checkTrue('poll_interrupt_none', (await rtc.pollInterrupt()) === 0 && !conn.writes.some((b) => b.length > 1));
    }

    // enable / disable interrupt: AIE / TIE, flags written 1.
    {
        const conn = new I2CConnectionMock();
        const rtc = await full(conn);
        await rtc.enableInterrupt(SOURCE_ALARM | SOURCE_TIMER);
        checkEq('enable_interrupt', reg(conn, _REG_CONTROL_STATUS_2), 0x0F);
        conn.setRegister(_REG_CONTROL_STATUS_2, [0x13]);
        await rtc.disableInterrupt(SOURCE_ALARM);
        checkEq('disable_interrupt_alarm', reg(conn, _REG_CONTROL_STATUS_2), 0x1D);
        await rtc.disableInterrupt(SOURCE_TIMER);
        checkEq('disable_interrupt_timer', reg(conn, _REG_CONTROL_STATUS_2), 0x1C);
    }

    console.log(`===DONE: ${passed} passed, ${failed} failed===`);
    process.exit(failed === 0 ? 0 : 1);
}

main();
