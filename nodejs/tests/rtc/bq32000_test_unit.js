'use strict';
const { I2CConnectionMock } = require('../../packages/periph/src/connection/i2c_mock');
const {
    BQ32000Minimal, BQ32000Full, calibrationToPpm, ppmToCalibration,
} = require('../../packages/periph/src/chips/rtc/bq32000');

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
    const rtc = new BQ32000Full(conn);
    await rtc.init();
    return rtc;
}

async function main() {
    // init(): reads the clock block once, writes nothing.
    {
        const conn = new I2CConnectionMock();
        await new BQ32000Minimal(conn).init();
        checkTrue('init_reads_clock', conn.writes.length === 1 && same(Array.from(conn.writes[0]), [0x00]));
        checkTrue('init_no_write', dataWrites(conn).length === 0);
    }

    // getDatetime: 2026-11-28 Saturday 14:30:45 with STOP, OF, CENT_EN, CENT set (masked off).
    {
        const conn = new I2CConnectionMock();
        conn.setRegister(0x00, [0xC5, 0xB0, 0xD4, 0x07, 0x28, 0x11, 0x26]);
        const rtc = new BQ32000Minimal(conn);
        await rtc.init();
        const dt = await rtc.getDatetime();
        checkTrue('get_datetime', same(dt, { year: 2026, month: 11, day: 28, weekday: 6, hour: 14, minute: 30, second: 45 }));
        conn.setRegister(0x03, [0x01]);
        checkEq('get_datetime_sunday', (await rtc.getDatetime()).weekday, 0);
    }

    // setDatetime: one 7-byte write at 0x00, STOP = OF = CENT_EN = CENT = 0, weekday + 1.
    {
        const conn = new I2CConnectionMock();
        conn.setRegister(0x00, [0x80, 0x80, 0xC0]);
        const rtc = new BQ32000Minimal(conn);
        await rtc.init();
        conn.writes.length = 0;
        await rtc.setDatetime(2026, 11, 28, 6, 23, 59, 58);
        checkTrue('set_datetime_one_write', same(dataWrites(conn), [[0x00, 0x58, 0x59, 0x23, 0x07, 0x28, 0x11, 0x26]]));
        await rtc.setDatetime(2000, 1, 2, 0, 0, 0, 0);
        checkEq('set_datetime_sunday', reg(conn, 0x03), 0x01);
        checkTrue('set_datetime_rejects_2100', await rejects(() => rtc.setDatetime(2100, 1, 1, 5, 0, 0, 0)));
        checkTrue('set_datetime_rejects_1999', await rejects(() => rtc.setDatetime(1999, 1, 1, 5, 0, 0, 0)));
        checkTrue('set_datetime_rejects_weekday_7', await rejects(() => rtc.setDatetime(2026, 1, 1, 7, 0, 0, 0)));
    }

    // Oscillator-fail flag and STOP bit: read-modify-write keeps the BCD values.
    {
        const conn = new I2CConnectionMock();
        conn.setRegister(0x00, [0x42, 0xB7]);
        const rtc = await full(conn);
        checkTrue('oscillator_failed_true', await rtc.oscillatorFailed());
        await rtc.clearOscillatorFail();
        checkEq('clear_oscillator_fail', reg(conn, 0x01), 0x37);
        checkTrue('oscillator_failed_false', !(await rtc.oscillatorFailed()));
        await rtc.stopOscillator();
        checkEq('stop_oscillator', reg(conn, 0x00), 0xC2);
        await rtc.startOscillator();
        checkEq('start_oscillator', reg(conn, 0x00), 0x42);
    }

    // Century bits keep the hours.
    {
        const conn = new I2CConnectionMock();
        conn.setRegister(0x02, [0x23]);
        const rtc = await full(conn);
        await rtc.setCentury(true, 1);
        checkEq('set_century', reg(conn, 0x02), 0xE3);
        checkTrue('get_century', same(await rtc.getCentury(), { enabled: true, century: 1 }));
        await rtc.setCentury(false);
        checkTrue('clear_century', reg(conn, 0x02) === 0x23 && same(await rtc.getCentury(), { enabled: false, century: 0 }));
    }

    // Calibration encoding.
    {
        checkEq('ppm_positive', ppmToCalibration(12.2), 0x06);
        checkEq('ppm_negative', ppmToCalibration(-20), 0x25);
        checkEq('ppm_max', ppmToCalibration(63), 0x1F);
        checkEq('ppm_min', ppmToCalibration(-126), 0x3F);
        checkEq('ppm_small_negative', ppmToCalibration(-1), 0x00);
        checkTrue('ppm_rejects_high', await rejects(() => ppmToCalibration(64)));
        checkTrue('ppm_rejects_low', await rejects(() => ppmToCalibration(-127)));
        checkTrue('cal_to_ppm_positive', Math.abs(calibrationToPpm(0x1E) - 61.035) < 0.001);
        checkTrue('cal_to_ppm_negative', Math.abs(calibrationToPpm(0x3F) + 126.139) < 0.001);
        checkEq('cal_to_ppm_ignores_out_ft', calibrationToPpm(0xC0), 0);

        const conn = new I2CConnectionMock();
        conn.setRegister(0x07, [0x80]);
        const rtc = await full(conn);
        await rtc.setCalibration(-20);
        checkEq('set_calibration_keeps_out', reg(conn, 0x07), 0xA5);
        checkTrue('get_calibration', Math.abs((await rtc.getCalibration()) + 20.345) < 0.001);
        checkTrue('set_calibration_rejects', await rejects(() => rtc.setCalibration(100)));
    }

    // IRQ level and calibration output (key sequence before every SFR write).
    {
        const conn = new I2CConnectionMock();
        conn.setRegister(0x07, [0xC5]);
        const rtc = await full(conn);
        await rtc.setIrq(false);
        checkEq('set_irq_low', reg(conn, 0x07), 0x05);
        await rtc.setIrq(true);
        checkEq('set_irq_high', reg(conn, 0x07), 0x85);
        conn.writes.length = 0;
        await rtc.setCalibrationOutput(1);
        checkTrue('cal_output_key_sequence', same(dataWrites(conn).slice(0, 3), [[0x20, 0x5E], [0x21, 0xC7], [0x22, 0x01]]));
        checkEq('cal_output_ft', reg(conn, 0x07), 0xC5);
        conn.writes.length = 0;
        await rtc.setCalibrationOutput(512);
        checkTrue('cal_output_512', same(dataWrites(conn).slice(0, 3), [[0x20, 0x5E], [0x21, 0xC7], [0x22, 0x00]]));
        await rtc.setCalibrationOutput(null);
        checkEq('cal_output_off', reg(conn, 0x07), 0x85);
        checkTrue('cal_output_rejects', await rejects(() => rtc.setCalibrationOutput(32768)));
    }

    // Trickle charger: reset values 0x90 / 0xAA keep their reserved bits.
    {
        const conn = new I2CConnectionMock();
        conn.setRegister(0x08, [0x90, 0xAA]);
        const rtc = await full(conn);
        await rtc.enableTrickleCharge();
        checkEq('trickle_enable_cfg2', reg(conn, 0x09), 0xA5);
        checkEq('trickle_enable_tch2', reg(conn, 0x08), 0xB0);
        await rtc.enableTrickleCharge(true);
        checkEq('trickle_enable_fet', reg(conn, 0x09), 0xE5);
        await rtc.disableTrickleCharge();
        checkTrue('trickle_disable', reg(conn, 0x08) === 0x90 && reg(conn, 0x09) === 0xAA);
    }

    // Raw access: reserved bits preserved on 0x08 / 0x09; range check.
    {
        const conn = new I2CConnectionMock();
        conn.setRegister(0x08, [0x90, 0xAA]);
        const rtc = await full(conn);
        await rtc.writeRegister(0x08, 0xFF);
        checkEq('write_register_tch2', reg(conn, 0x08), 0xB0);
        await rtc.writeRegister(0x09, 0x00);
        checkEq('write_register_cfg2', reg(conn, 0x09), 0xA0);
        await rtc.writeRegister(0x07, 0x5A);
        checkTrue('write_register_plain', reg(conn, 0x07) === 0x5A && (await rtc.readRegister(0x07)) === 0x5A);
        checkTrue('register_range', (await rejects(() => rtc.readRegister(0x0A))) && (await rejects(() => rtc.writeRegister(0x22, 1))));
    }

    console.log(`===DONE: ${passed} passed, ${failed} failed===`);
    process.exit(failed === 0 ? 0 : 1);
}

main();
