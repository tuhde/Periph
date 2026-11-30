'use strict';
const { I2CConnectionMock } = require('../../packages/periph/src/connection/i2c_mock');
const { MCP7940NMinimal, MCP7940NFull } = require('../../packages/periph/src/chips/rtc/mcp7940n');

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

function make() {
    const conn = new I2CConnectionMock();
    conn.setRegister(0x00, new Array(0x20).fill(0));
    conn.setRegister(0x07, [0x80]);
    return conn;
}

function reg(conn, r) {
    return conn.registers.get(r) || 0;
}

function regs(conn, start, n) {
    return Array.from({ length: n }, (_, i) => reg(conn, start + i));
}

async function throws(fn, cls = RangeError) {
    try { await fn(); } catch (e) { return e instanceof cls; }
    return false;
}

const F = MCP7940NFull;

async function main() {
    // Constructor and init: reads only.
    {
        const conn = make();
        const rtc = new MCP7940NMinimal(conn);
        checkTrue('constructor_no_bus_access', conn.writes.length === 0);
        await rtc.init();
        checkTrue('init_no_write', regWrites(conn).length === 0 && conn.writes.length === 2);
    }

    // getDatetime: 2026-11-29 Sun 13:45:07, 12-hour conversions.
    {
        const conn = make();
        conn.setRegister(0x00, [0x87, 0x45, 0x13, 0x29, 0x29, 0x11, 0x26]);
        const rtc = new MCP7940NMinimal(conn);
        checkTrue('get_datetime', same(await rtc.getDatetime(),
            { year: 2026, month: 11, day: 29, weekday: 0, hour: 13, minute: 45, second: 7 }));
        conn.setRegister(0x03, [0x07]);
        checkTrue('weekday_saturday', (await rtc.getDatetime()).weekday === 6);
        conn.setRegister(0x02, [0x52]);
        checkTrue('hour_12am', (await rtc.getDatetime()).hour === 0);
        conn.setRegister(0x02, [0x72]);
        checkTrue('hour_12pm', (await rtc.getDatetime()).hour === 12);
        conn.setRegister(0x02, [0x71]);
        checkTrue('hour_11pm', (await rtc.getDatetime()).hour === 23);
    }

    // setDatetime: ST = 1, WKDAY = weekday + 1, VBATEN kept, PWRFAIL cleared.
    {
        const conn = make();
        conn.setRegister(0x03, [0x1B]);
        const rtc = new MCP7940NMinimal(conn);
        await rtc.setDatetime(2027, 1, 2, 6, 23, 59, 58);
        checkTrue('set_datetime_burst', same(regWrites(conn), [[0x00, 0xD8, 0x59, 0x23, 0x0F, 0x02, 0x01, 0x27]]));
        const conn2 = make();
        const rtc2 = new MCP7940NMinimal(conn2);
        await rtc2.setDatetime(2000, 12, 31, 0, 0, 0, 0);
        checkTrue('set_datetime_no_vbat', same(regWrites(conn2), [[0x00, 0x80, 0x00, 0x00, 0x01, 0x31, 0x12, 0x00]]));
        checkTrue('set_datetime_year_range', await throws(() => rtc2.setDatetime(2100, 1, 1, 0, 0, 0, 0))
            && await throws(() => rtc2.setDatetime(1999, 1, 1, 0, 0, 0, 0)));
        checkTrue('set_datetime_weekday_range', await throws(() => rtc2.setDatetime(2027, 1, 1, 7, 0, 0, 0)));
        const n = conn2.writes.length;
        checkTrue('set_datetime_invalid_no_write', await throws(() => rtc2.setDatetime(2027, 13, 1, 0, 0, 0, 0))
            && conn2.writes.length === n);
    }

    // Oscillator, battery, power fail, leap year, time-stamps.
    {
        const conn = make();
        conn.setRegister(0x00, [0x45]);
        conn.setRegister(0x03, [0x14]);
        const rtc = new F(conn);
        checkTrue('oscillator_not_running', !(await rtc.oscillatorRunning()));
        conn.setRegister(0x03, [0x34]);
        checkTrue('oscillator_running', await rtc.oscillatorRunning());
        await rtc.startOscillator();
        checkTrue('start_oscillator', reg(conn, 0x00) === 0xC5);
        await rtc.stopOscillator();
        checkTrue('stop_oscillator', reg(conn, 0x00) === 0x45);
        checkTrue('power_failed', await rtc.powerFailed());
        await rtc.enableBattery(true);
        checkTrue('enable_battery', reg(conn, 0x03) === 0x2C);
        await rtc.enableBattery(false);
        checkTrue('disable_battery', reg(conn, 0x03) === 0x24);
        conn.setRegister(0x03, [0x1C]);
        await rtc.clearPowerFail();
        checkTrue('clear_power_fail', reg(conn, 0x03) === 0x0C);
        conn.setRegister(0x05, [0x22]);
        checkTrue('leap_year', await rtc.isLeapYear());
        conn.setRegister(0x05, [0x02]);
        checkTrue('not_leap_year', !(await rtc.isLeapYear()));
        conn.setRegister(0x18, [0x26, 0x09, 0x14, 0x63, 0x05, 0x69, 0x15, 0x63]);
        checkTrue('power_fail_times', same(await rtc.readPowerFailTimes(), {
            powerDown: { month: 3, day: 14, hour: 9, minute: 26 },
            powerUp: { month: 3, day: 15, hour: 21, minute: 5 },
        }));
    }

    // Alarms.
    {
        const conn = make();
        const rtc = new F(conn);
        await rtc.setAlarm(0, { second: 30, minute: 15, hour: 7, weekday: 1, date: 24, month: 12 });
        checkTrue('alarm0_regs', same(regs(conn, 0x0A, 6), [0x30, 0x15, 0x07, 0x72, 0x24, 0x12]));
        checkTrue('alarm0_enabled', reg(conn, 0x07) === 0x90);
        checkTrue('get_alarm0', same(await rtc.getAlarm(0), {
            second: 30, minute: 15, hour: 7, weekday: 1, date: 24, month: 12, match: 'all',
            activeHigh: false, flag: false, enabled: true,
        }));
        conn.setRegister(0x0D, [0x7A]);
        await rtc.setAlarm(1, { second: 5, match: 'seconds', activeHigh: true });
        checkTrue('alarm1_regs', same(regs(conn, 0x11, 6), [0x05, 0x00, 0x00, 0x01, 0x01, 0x01]));
        checkTrue('alarm_polarity_shared', reg(conn, 0x0D) === 0xFA);
        checkTrue('alarm1_enabled', reg(conn, 0x07) === 0xB0);
        checkTrue('alarm1_match', (await rtc.getAlarm(1)).match === 'seconds');
        const cases = [['seconds', { second: 0 }], ['minutes', { minute: 0 }], ['hours', { hour: 0 }],
            ['weekday', { weekday: 0 }], ['date', { date: 1 }]];
        for (let code = 0; code < cases.length; code++) {
            const [match, f] = cases[code];
            await rtc.setAlarm(0, { ...f, match });
            checkTrue(`match_code_${match}`, ((reg(conn, 0x0D) & 0x70) >> 4) === code);
        }
        conn.setRegister(0x0D, [0x51]);
        checkTrue('match_reserved', (await rtc.getAlarm(0)).match === null);
        const n = conn.writes.length;
        checkTrue('alarm_bad_index', await throws(() => rtc.setAlarm(2, { second: 0, match: 'seconds' })));
        checkTrue('alarm_bad_match', await throws(() => rtc.setAlarm(0, { second: 0, match: 'years' })));
        checkTrue('alarm_missing_field', await throws(() => rtc.setAlarm(0, { minute: 1, match: 'seconds' })));
        checkTrue('alarm_all_needs_fields', await throws(() => rtc.setAlarm(0, { second: 0, minute: 0, hour: 0 })));
        checkTrue('alarm_bad_value', await throws(() => rtc.setAlarm(0, { hour: 24, match: 'hours' })));
        checkTrue('alarm_invalid_no_write', conn.writes.length === n);
        conn.setRegister(0x0D, [0x7B]);
        checkTrue('alarm_flag', (await rtc.alarmFlag(0)) && !(await rtc.alarmFlag(1)));
        await rtc.clearAlarmFlag(0);
        checkTrue('clear_alarm_flag', reg(conn, 0x0D) === 0x73);
        conn.setRegister(0x07, [0xB0]);
        await rtc.disableAlarm(1);
        checkTrue('disable_alarm', reg(conn, 0x07) === 0x90);
        checkTrue('alarm_flag_bad_index', await throws(() => rtc.alarmFlag(3)));
    }

    // MFP, trim, external clock, SRAM.
    {
        const conn = make();
        const rtc = new F(conn);
        conn.setRegister(0x07, [0xB4]);
        await rtc.setSquareWave(4096);
        checkTrue('square_wave_4096', reg(conn, 0x07) === 0xC1);
        await rtc.setSquareWave(64);
        checkTrue('square_wave_64', reg(conn, 0x07) === 0xC4);
        await rtc.setSquareWave(1);
        checkTrue('square_wave_1', reg(conn, 0x07) === 0xC0);
        await rtc.setSquareWave(null);
        checkTrue('square_wave_off', reg(conn, 0x07) === 0x80);
        checkTrue('square_wave_bad', await throws(() => rtc.setSquareWave(2)));
        await rtc.setOutput(false);
        checkTrue('output_low', reg(conn, 0x07) === 0x00);
        await rtc.setOutput(true);
        checkTrue('output_high', reg(conn, 0x07) === 0x80);
        await rtc.useExternalClock(true);
        checkTrue('external_clock', reg(conn, 0x07) === 0x88);
        await rtc.useExternalClock(false);
        checkTrue('crystal', reg(conn, 0x07) === 0x80);

        await rtc.setTrim(10.0);
        checkTrue('trim_plus_10', reg(conn, 0x08) === 0x8A && reg(conn, 0x07) === 0x80);
        checkTrue('trim_read', Math.abs((await rtc.getTrim()) - 10 * F.TRIM_FINE_PPM) < 1e-9);
        await rtc.setTrim(-5.2);
        checkTrue('trim_minus', reg(conn, 0x08) === 0x05);
        await rtc.setTrim(2 * F.TRIM_COARSE_PPM, true);
        checkTrue('trim_coarse', reg(conn, 0x08) === 0x82 && reg(conn, 0x07) === 0x84);
        checkTrue('trim_coarse_read', Math.abs((await rtc.getTrim()) - 2 * F.TRIM_COARSE_PPM) < 1e-6);
        checkTrue('trim_range', await throws(() => rtc.setTrim(130)) && !(await throws(() => rtc.setTrim(-129))));
        checkTrue('trim_step', Math.abs(F.TRIM_FINE_PPM - 1.0173) < 1e-4);

        await rtc.writeSram(0, [1, 2, 3]);
        checkTrue('sram_write', same(regs(conn, 0x20, 3), [1, 2, 3]));
        checkTrue('sram_read', (await rtc.readSram(1, 2)).equals(Buffer.from([2, 3])));
        await rtc.writeSram(63, [0xAA]);
        checkTrue('sram_last', reg(conn, 0x5F) === 0xAA);
        checkTrue('sram_range', await throws(() => rtc.readSram(64, 1)) && await throws(() => rtc.readSram(60, 5))
            && await throws(() => rtc.writeSram(63, [0, 0])) && await throws(() => rtc.readSram(0, 0)));
    }

    // Interrupts.
    {
        const conn = make();
        const rtc = new F(conn);
        conn.setRegister(0x07, [0x40]);
        await rtc.enableInterrupt(F.SOURCE_ALARM0 | F.SOURCE_ALARM1);
        checkTrue('enable_interrupt', reg(conn, 0x07) === 0x30);
        await rtc.disableInterrupt(F.SOURCE_ALARM1);
        checkTrue('disable_interrupt', reg(conn, 0x07) === 0x10);
        checkTrue('interrupt_bad_source', await throws(() => rtc.enableInterrupt(0))
            && await throws(() => rtc.disableInterrupt(4)));
        conn.setRegister(0x0D, [0xF9]);
        conn.setRegister(0x14, [0x09]);
        checkTrue('poll_interrupt', (await rtc.pollInterrupt()) === (F.SOURCE_ALARM0 | F.SOURCE_ALARM1));
        checkTrue('poll_clears', reg(conn, 0x0D) === 0xF1 && reg(conn, 0x14) === 0x01);
        checkTrue('poll_empty', (await rtc.pollInterrupt()) === 0);

        const pin = {
            handler: null, edge: null,
            async onEdge(h, edge) { this.handler = h; this.edge = edge; },
            async offEdge() { this.handler = null; },
        };
        conn.intPin = pin;
        const got = [];
        conn.setRegister(0x0D, [0x80]);
        await rtc.onInterrupt((flags) => got.push(flags));
        checkTrue('on_interrupt_rising', pin.edge === 'rising');
        conn.setRegister(0x14, [0x08]);
        await pin.handler();
        checkTrue('callback_flags', same(got, [F.SOURCE_ALARM1]));
        await rtc.offInterrupt();
        checkTrue('off_interrupt', pin.handler === null);
        conn.setRegister(0x0D, [0x00]);
        await rtc.onInterrupt((flags) => got.push(flags));
        checkTrue('on_interrupt_falling', pin.edge === 'falling');
        await rtc.offInterrupt();
    }

    console.log(`===DONE: ${passed} passed, ${failed} failed===`);
    process.exit(failed ? 1 : 0);
}

main();
