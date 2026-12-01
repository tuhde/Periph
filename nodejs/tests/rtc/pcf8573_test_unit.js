'use strict';
const { I2CConnectionMock } = require('../../packages/periph/src/connection/i2c_mock');
const { PCF8573Minimal, PCF8573Full } = require('../../packages/periph/src/chips/rtc/pcf8573');

let passed = 0;
let failed = 0;

function checkTrue(label, condition) {
    if (condition) { console.log('PASS', label); passed++; }
    else { console.log('FAIL', label); failed++; }
}

function writesAre(conn, expected) {
    return conn.writes.length === expected.length
        && conn.writes.every((w, i) => Buffer.from(w).equals(Buffer.from(expected[i])));
}

function lastWriteIs(conn, expected) {
    return Buffer.from(conn.writes[conn.writes.length - 1]).equals(Buffer.from(expected));
}

async function expectRangeError(label, fn) {
    try {
        await fn();
        checkTrue(label, false);
    } catch (e) {
        checkTrue(label, e instanceof RangeError);
    }
}

async function main() {
    checkTrue('address', PCF8573Minimal.I2C_ADDRESS === 0x68);
    const { FLAG_POWF, FLAG_COMP, FLAG_NODA, FLAG_SEC, FLAG_MIN } = PCF8573Full;
    checkTrue('flag_bits', FLAG_POWF === 0x01 && FLAG_COMP === 0x02 && FLAG_NODA === 0x04
        && FLAG_SEC === 0x08 && FLAG_MIN === 0x10);

    // init: no bus access.
    {
        const conn = new I2CConnectionMock();
        await new PCF8573Minimal(conn).init();
        await new PCF8573Full(conn).init();
        checkTrue('init_no_bus_access', conn.writes.length === 0);
    }

    // getTime: hours, minutes, days, months from 0x00; unused bits masked.
    {
        const conn = new I2CConnectionMock();
        conn.setRegister(0x00, [0xD4, 0xB0, 0xE3, 0xE9]);
        const t = await new PCF8573Minimal(conn).getTime();
        checkTrue('get_time', t.month === 9 && t.day === 23 && t.hour === 14 && t.minute === 30);
        checkTrue('get_time_mode_pointer', writesAre(conn, [[0x00]]));
    }

    // setTime: one BCD burst at 0x00 then the prescaler reset 0x20.
    {
        const conn = new I2CConnectionMock();
        const rtc = new PCF8573Minimal(conn);
        await rtc.setTime(12, 31, 23, 59);
        checkTrue('set_time_writes', writesAre(conn, [[0x00, 0x23, 0x59, 0x31, 0x12], [0x20]]));
        const t = await rtc.getTime();
        checkTrue('set_time_roundtrip', t.month === 12 && t.day === 31 && t.hour === 23 && t.minute === 59);
        await expectRangeError('set_time_rejects_month_0', () => rtc.setTime(0, 1, 0, 0));
        await expectRangeError('set_time_rejects_month_13', () => rtc.setTime(13, 1, 0, 0));
        await expectRangeError('set_time_rejects_day_0', () => rtc.setTime(1, 0, 0, 0));
        await expectRangeError('set_time_rejects_day_32', () => rtc.setTime(1, 32, 0, 0));
        await expectRangeError('set_time_rejects_hour_24', () => rtc.setTime(1, 1, 24, 0));
        await expectRangeError('set_time_rejects_minute_60', () => rtc.setTime(1, 1, 0, 60));
        checkTrue('set_time_rejected_no_write', conn.writes.length === 3);
    }

    // Flags.
    {
        const conn = new I2CConnectionMock();
        const rtc = new PCF8573Full(conn);
        conn.setRegister(0x10, [0x01]);
        checkTrue('power_failed_true', await rtc.powerFailed());
        checkTrue('power_failed_mode_pointer', lastWriteIs(conn, [0x10]));
        conn.setRegister(0x10, [0x1E]);
        checkTrue('power_failed_false', !(await rtc.powerFailed()));
        let f = await rtc.readFlags();
        checkTrue('read_flags_all_but_powf', f.noda && f.comp && !f.powf && f.secLevel && f.minLevel);
        conn.setRegister(0x10, [0x05]);
        f = await rtc.readFlags();
        checkTrue('read_flags_noda_powf', f.noda && !f.comp && f.powf && !f.secLevel && !f.minLevel);
        conn.setRegister(0x10, [0x02]);
        checkTrue('alarm_flag_true', await rtc.alarmFlag());
        conn.setRegister(0x10, [0x1D]);
        checkTrue('alarm_flag_false', !(await rtc.alarmFlag()));
    }

    // clearPowerFailed: reads the time and writes it back unchanged.
    {
        const conn = new I2CConnectionMock();
        conn.setRegister(0x00, [0x07, 0x45, 0x28, 0x02]);
        await new PCF8573Full(conn).clearPowerFailed();
        checkTrue('clear_power_failed', writesAre(conn, [[0x00], [0x00, 0x07, 0x45, 0x28, 0x02]]));
    }

    // Alarm register.
    {
        const conn = new I2CConnectionMock();
        const rtc = new PCF8573Full(conn);
        await rtc.setAlarm(2, 29, 6, 5);
        checkTrue('set_alarm_write', writesAre(conn, [[0x04, 0x06, 0x05, 0x29, 0x02]]));
        const a = await rtc.getAlarm();
        checkTrue('get_alarm', a.month === 2 && a.day === 29 && a.hour === 6 && a.minute === 5);
        checkTrue('get_alarm_mode_pointer', lastWriteIs(conn, [0x04]));
        await expectRangeError('set_alarm_rejects_hour_25', () => rtc.setAlarm(1, 1, 25, 0));
    }

    // Single-byte controls.
    {
        const conn = new I2CConnectionMock();
        const rtc = new PCF8573Full(conn);
        await rtc.setCompareDate(true);
        await rtc.setCompareDate(false);
        await rtc.clearAlarmFlag();
        await rtc.adjustTime();
        await rtc.resetPrescaler();
        checkTrue('controls', writesAre(conn, [[0x40], [0x50], [0x60], [0x30], [0x20]]));
    }

    // setDay: execute address 0x02, one BCD byte.
    {
        const conn = new I2CConnectionMock();
        const rtc = new PCF8573Full(conn);
        await rtc.setDay(29);
        checkTrue('set_day', writesAre(conn, [[0x02, 0x29]]));
        await expectRangeError('set_day_rejects_0', () => rtc.setDay(0));
        await expectRangeError('set_day_rejects_32', () => rtc.setDay(32));
    }

    // pollInterrupt: clears COMP only when it is set.
    {
        const conn = new I2CConnectionMock();
        const rtc = new PCF8573Full(conn);
        conn.setRegister(0x10, [0x00]);
        checkTrue('poll_interrupt_none', (await rtc.pollInterrupt()) === false);
        checkTrue('poll_interrupt_none_no_clear', writesAre(conn, [[0x10]]));
        conn.setRegister(0x10, [0x0A]);
        checkTrue('poll_interrupt_comp', (await rtc.pollInterrupt()) === true);
        checkTrue('poll_interrupt_clears', lastWriteIs(conn, [0x60]));
    }

    // onInterrupt with an injected pin: rising edge, callback gets the flags byte.
    {
        const conn = new I2CConnectionMock();
        const rtc = new PCF8573Full(conn);
        const pin = {
            handler: null, edge: null,
            async onEdge(h, e) { this.handler = h; this.edge = e; },
            async offEdge() { this.handler = null; },
        };
        const seen = [];
        await rtc.onInterrupt((f) => seen.push(f), pin);
        checkTrue('on_interrupt_rising', pin.edge === 'rising');
        conn.setRegister(0x10, [0x02]);
        await pin.handler();
        checkTrue('on_interrupt_callback', seen.length === 1 && seen[0] === 0x02);
        checkTrue('on_interrupt_clears', lastWriteIs(conn, [0x60]));
        conn.setRegister(0x10, [0x00]);
        await pin.handler();
        checkTrue('on_interrupt_no_spurious', seen.length === 1);
        await rtc.offInterrupt();
        checkTrue('off_interrupt', pin.handler === null);
    }

    console.log(`===DONE: ${passed} passed, ${failed} failed===`);
    process.exit(failed === 0 ? 0 : 1);
}

main();
