'use strict';
const { I2CConnectionMock } = require('../../packages/periph/src/connection/i2c_mock');
const { LSM6DSLFull, LSM6DSLMinimal, LSM6DSLSource } = require('../../packages/periph/src/chips/imu/lsm6dsl');

let passed = 0;
let failed = 0;

function checkTrue(label, condition) {
    if (condition) { console.log('PASS', label); passed++; }
    else { console.log('FAIL', label); failed++; }
}

function close(a, b, tol = 1e-3) { return Math.abs(a - b) <= tol; }
const G = 9.80665;
const D2R = Math.PI / 180;

// Encode signed 16-bit values as little-endian bytes.
function le(...vals) {
    const out = [];
    for (const v of vals) { const u = v & 0xFFFF; out.push(u & 0xFF, u >> 8); }
    return out;
}

// I2C mock: SW_RESET self-clears, status always ready, self-test shifts the outputs, FIFO_DATA port.
class LsmMock extends I2CConnectionMock {
    constructor() {
        super();
        this.registers.set(0x0F, 0x6A);
        this.registers.set(0x1E, 0x07);
        this.fifo = [];
        this.stShift = true;
    }

    async write(data) {
        await super.write(data);
        const buf = Buffer.from(data);
        if (buf.length === 2 && buf[0] === 0x12) this.registers.set(0x12, buf[1] & ~0x01);
        if (buf.length === 2 && buf[0] === 0x14 && this.stShift) {
            const on = buf[1] & 0x0F;
            if (on & 0x01) this.setRegister(0x28, le(3278, 3278, 3278));
            else if (on & 0x04) this.setRegister(0x22, le(4286, 4286, 4286));
            else { this.setRegister(0x28, le(0, 0, 0)); this.setRegister(0x22, le(0, 0, 0)); }
        }
    }

    async writeRead(data, n) {
        if (data[0] === 0x3E) {
            this.writes.push(Buffer.from(data));
            const out = Buffer.alloc(n);
            for (let i = 0; i < n; i++) out[i] = this.fifo.length ? this.fifo.shift() : 0;
            return out;
        }
        return super.writeRead(data, n);
    }

    last(reg) {
        let v = -1;
        for (const w of this.writes) if (w.length === 2 && w[0] === reg) v = w[1];
        return v;
    }
    count(reg) { return this.writes.filter((w) => w.length === 2 && w[0] === reg).length; }
    wrote(bytes) { return this.writes.some((w) => w.equals(Buffer.from(bytes))); }
    clear() { this.writes.length = 0; }
}

async function make(full = true) {
    const conn = new LsmMock();
    const s = full ? new LSM6DSLFull(conn) : new LSM6DSLMinimal(conn);
    await s.init();
    return [conn, s];
}

async function main() {
    const [c, s] = await make();

    // init sequence
    const init = c.writes.filter((w) => w.length === 2);
    checkTrue('init_reset', init[0].equals(Buffer.from([0x12, 0x01])));
    checkTrue('init_ctrl3', c.wrote([0x12, 0x44]));
    checkTrue('init_ctrl1', c.wrote([0x10, 0x40]));
    checkTrue('init_ctrl2', init[init.length - 1].equals(Buffer.from([0x11, 0x40])));

    // WHO_AM_I mismatch
    const bad = new I2CConnectionMock();
    const badSensor = new LSM6DSLMinimal(bad);
    let threw = false;
    try { await badSensor.init(); } catch (e) { threw = true; }
    checkTrue('who_am_i_mismatch', threw);

    // accel / gyro conversion (±2 g, ±250 dps)
    c.setRegister(0x28, le(16384, -8192, 0));
    let [x, y, z] = await s.accel();
    checkTrue('accel', close(x, 16384 * 0.061 / 1000 * G) && close(y, -8192 * 0.061 / 1000 * G) && close(z, 0));
    c.setRegister(0x22, le(1000, -2000, 0));
    [x, y, z] = await s.gyro();
    checkTrue('gyro', close(x, 1000 * 8.75 / 1000 * D2R, 1e-4) && close(y, -2000 * 8.75 / 1000 * D2R, 1e-4));

    // raw / read_all / temperature / data_ready
    checkTrue('accel_raw', (await s.accelRaw()).join() === '16384,-8192,0');
    checkTrue('gyro_raw', (await s.gyroRaw()).join() === '1000,-2000,0');
    c.setRegister(0x20, le(512, 1, 2, 3, 4, 5, 6));
    const [a, g, t] = await s.readAll();
    checkTrue('read_all_temp', close(t, 27.0));
    checkTrue('read_all_gyro_x', close(g[0], 1 * 8.75 / 1000 * D2R, 1e-5));
    checkTrue('read_all_accel_z', close(a[2], 6 * 0.061 / 1000 * G, 1e-5));
    checkTrue('temperature', close(await s.temperature(), 27.0));
    c.setRegister(0x1E, [0x05]);
    checkTrue('data_ready', (await s.dataReady()).join() === 'true,false,true');

    // configure_accel / configure_gyro
    c.clear();
    await s.configureAccel(3, 6);
    checkTrue('accel_fs16_code', c.last(0x10) === 0x64);
    c.setRegister(0x28, le(1000, 0, 0));
    [x, y, z] = await s.accel();
    checkTrue('accel_fs16_sens', close(x, 1000 * 0.488 / 1000 * G));
    await s.configureAccel(1, 4);
    checkTrue('accel_fs4_code', c.last(0x10) === 0x48);
    await s.configureAccel(0, 11);
    checkTrue('accel_lowpower_flag', (c.last(0x15) & 0x10) === 0x10);
    await s.configureAccel(0, 4);
    checkTrue('accel_hp_flag_cleared', (c.last(0x15) & 0x10) === 0);
    await s.configureGyro(0, 3);
    checkTrue('gyro_125_code', c.last(0x11) === 0x32);
    await s.configureGyro(4, 7, true);
    checkTrue('gyro_2000_code', c.last(0x11) === 0x7C);
    checkTrue('gyro_lowpower_flag', (c.last(0x16) & 0x80) === 0x80);
    c.setRegister(0x22, le(100, 0, 0));
    [x, y, z] = await s.gyro();
    checkTrue('gyro_2000_sens', close(x, 100 * 70.0 / 1000 * D2R, 1e-4));
    let threw2 = false;
    try { await s.configureAccel(4, 4); } catch (e) { threw2 = e instanceof RangeError; }
    checkTrue('accel_bad_fs_throws', threw2);
    await s.configureAccel(0, 4);
    await s.configureGyro(1, 4);

    // filters
    c.clear();
    await s.configureAccelFilters(true, true, true, 2, false, true);
    checkTrue('accel_filter_ctrl1', (c.last(0x10) & 0x03) === 0x03);
    checkTrue('accel_filter_ctrl8', c.last(0x17) === 0xC8);
    checkTrue('accel_filter_func_en', (c.last(0x19) & 0x04) === 0x04);
    await s.configureAccelFilters();
    checkTrue('accel_filter_func_en_cleared', (c.last(0x19) & 0x04) === 0);
    await s.configureGyroFilters(true, 2, true, 3);
    checkTrue('gyro_filter_ctrl4', (c.last(0x13) & 0x02) === 0x02);
    checkTrue('gyro_filter_ctrl6', (c.last(0x15) & 0x03) === 0x02);
    checkTrue('gyro_filter_ctrl7', (c.last(0x16) & 0x70) === 0x70);
    await s.setGyroSleep(true);
    checkTrue('gyro_sleep', (c.last(0x13) & 0x40) === 0x40);

    // timestamp
    await s.enableTimestamp(true, true);
    checkTrue('timestamp_en', (c.last(0x19) & 0x20) === 0x20);
    checkTrue('timestamp_hr', (c.last(0x5C) & 0x10) === 0x10);
    c.setRegister(0x40, [0x01, 0x02, 0x03]);
    checkTrue('timestamp_read', (await s.timestamp()) === 0x030201);
    await s.resetTimestamp();
    checkTrue('timestamp_reset', c.last(0x42) === 0xAA);

    // offsets
    await s.setAccelOffset(G * 0.0625, 0, G * 0.0625);
    checkTrue('offset_fine_x', c.last(0x73) === 64);
    checkTrue('offset_fine_z_negated', c.last(0x75) === 0xC0);
    checkTrue('offset_fine_weight', (c.last(0x15) & 0x08) === 0);
    await s.setAccelOffset(G * 1.0, 0, 0);
    checkTrue('offset_coarse_x', c.last(0x73) === 64);
    checkTrue('offset_coarse_weight', (c.last(0x15) & 0x08) === 0x08);

    // FIFO
    c.clear();
    await s.configureFifo(6, 4, 1, 2, 300, true, true);
    checkTrue('fifo_bypass_first', c.writes[0].equals(Buffer.from([0x0A, 0x00])));
    checkTrue('fifo_wtm_low', c.last(0x06) === (300 & 0xFF));
    checkTrue('fifo_ctrl2', c.last(0x07) === 0x09);
    checkTrue('fifo_ctrl3', c.last(0x08) === 0x0A);
    checkTrue('fifo_ctrl4', c.last(0x09) === 0x88);
    checkTrue('fifo_ctrl5', c.last(0x0A) === 0x26);
    c.setRegister(0x3A, [0x03, 0x01, 0x05, 0x01]);
    checkTrue('fifo_count', (await s.fifoCount()) === 0x103);
    checkTrue('fifo_pattern', (await s.fifoPattern()) === 0x105);
    c.setRegister(0x3B, [0xA0]);
    checkTrue('fifo_status', (await s.fifoStatus()) === 0xA0);
    c.setRegister(0x3A, [0x02, 0x00]);
    c.fifo = [1, 2, 3, 4];
    const fd = await s.readFifo();
    checkTrue('read_fifo', fd.length === 4 && fd[0] === 1 && fd[3] === 4);
    c.setRegister(0x3A, [0x05, 0x00]);
    checkTrue('read_fifo_limit', (await s.readFifo(1)).length === 2);
    c.clear();
    await s.resetFifo();
    checkTrue('fifo_reset', c.count(0x0A) === 2 && c.last(0x0A) === 0x26);
    await s.configureFifo(0);
    checkTrue('fifo_mode0', c.last(0x0A) === 0x00);
    let threw3 = false;
    try { await s.configureFifo(2); } catch (e) { threw3 = true; }
    checkTrue('fifo_bad_mode_throws', threw3);

    // wake-up, free-fall, tap, orientation, inactivity
    c.clear();
    await s.configureWakeUp(0.5, 2, false);
    checkTrue('wake_ths', c.last(0x5B) === 16);
    checkTrue('wake_dur', (c.last(0x5C) & 0x60) === 0x40);
    checkTrue('wake_hpf', (c.last(0x58) & 0x90) === 0x90);
    await s.configureFreeFall(300, 35);
    checkTrue('ff_reg', c.last(0x5D) === (((35 & 0x1F) << 3) | 3));
    checkTrue('ff_dur5', (c.last(0x5C) & 0x80) === 0x80);
    await s.configureTap(1.0, 0x05, 1, 2, 5, true);
    checkTrue('tap_ths', (c.last(0x59) & 0x1F) === 16);
    checkTrue('tap_axes', (c.last(0x58) & 0x0E) === 0x0A);
    checkTrue('tap_dur2', c.last(0x5A) === 0x59);
    checkTrue('tap_double_en', (c.last(0x5B) & 0x80) === 0x80);
    c.setRegister(0x1C, [0x3C]);
    checkTrue('tap_status_double', (await s.tapStatus()).join() === '2,1,true');
    c.setRegister(0x1C, [0x21]);
    checkTrue('tap_status_single', (await s.tapStatus()).join() === '1,4,false');
    await s.configureOrientation(60, true);
    checkTrue('orientation_cfg', (c.last(0x59) & 0xE0) === 0xC0);
    c.setRegister(0x1D, [0x42]);
    checkTrue('orientation_read', (await s.orientation()) === 0x42);
    await s.configureInactivity(2, 3);
    checkTrue('inact_cfg', (c.last(0x58) & 0x60) === 0x40);
    checkTrue('inact_dur', (c.last(0x5C) & 0x0F) === 3);

    // pedometer / tilt / significant motion
    c.clear();
    await s.configurePedometer(20, true, 10, 5);
    checkTrue('pedo_bank_open', c.wrote([0x01, 0x80]));
    checkTrue('pedo_ths', c.wrote([0x0F, 0x94]));
    checkTrue('pedo_deb', c.wrote([0x14, 0x55]));
    checkTrue('pedo_bank_closed', c.last(0x01) === 0x00);
    checkTrue('pedo_power_down', (c.writes[0][1] & 0xF0) === 0);
    await s.enablePedometer(true);
    checkTrue('pedo_enable', (c.last(0x19) & 0x14) === 0x14);
    await s.enableTilt(true);
    checkTrue('tilt_enable', (c.last(0x19) & 0x0C) === 0x0C);
    await s.enablePedometer(false);
    checkTrue('func_en_kept_for_tilt', (c.last(0x19) & 0x04) === 0x04);
    await s.enableTilt(false);
    checkTrue('func_en_cleared', (c.last(0x19) & 0x04) === 0);
    c.clear();
    await s.configureSignificantMotion(10);
    checkTrue('sm_ths', c.wrote([0x13, 0x0A]));
    await s.enableSignificantMotion(true);
    checkTrue('sm_enable', (c.last(0x19) & 0x05) === 0x05);
    c.setRegister(0x4B, [0x34, 0x12]);
    checkTrue('step_count', (await s.stepCount()) === 0x1234);
    c.clear();
    await s.resetStepCount();
    checkTrue('step_reset', c.count(0x19) === 2 && (c.last(0x19) & 0x02) === 0);

    // self-test
    c.setRegister(0x1E, [0x07]);
    let [ok, d] = await s.selfTestAccel();
    checkTrue('self_test_accel_pass', ok);
    checkTrue('self_test_accel_x', close(d[0], 3278 * 0.061 / 1000 * G, 0.01));
    [ok, d] = await s.selfTestGyro();
    checkTrue('self_test_gyro_pass', ok);
    c.stShift = false;
    [ok, d] = await s.selfTestAccel();
    checkTrue('self_test_accel_fail', !ok);

    // interrupts
    c.clear();
    await s.enableInterrupt(LSM6DSLSource.DATA_READY_XL, 1);
    checkTrue('int1_drdy', c.last(0x0D) === 0x01);
    await s.enableInterrupt(LSM6DSLSource.FIFO_THRESHOLD, 2);
    checkTrue('int2_fth', c.last(0x0E) === 0x08);
    await s.enableInterrupt(LSM6DSLSource.SINGLE_TAP, 1);
    checkTrue('md1_tap', c.last(0x5E) === 0x40);
    await s.enableInterrupt(LSM6DSLSource.STEP_DETECTED, 1);
    checkTrue('int1_step', c.last(0x0D) === 0x81);
    let threw4 = false;
    try { await s.enableInterrupt(LSM6DSLSource.STEP_DETECTED, 2); } catch (e) { threw4 = true; }
    checkTrue('int_bad_pin_throws', threw4);
    await s.disableInterrupt(LSM6DSLSource.SINGLE_TAP, 1);
    checkTrue('md1_cleared', c.last(0x5E) === 0x00);
    checkTrue('basic_ints_off', (c.last(0x58) & 0x80) === 0);
    await s.configureInterruptPins(true, true, true, true, true);
    checkTrue('pins_ctrl3', (c.last(0x12) & 0x30) === 0x30);
    checkTrue('pins_lir', (c.last(0x58) & 0x01) === 0x01);
    checkTrue('pins_pulsed', c.last(0x0B) === 0x80);
    checkTrue('pins_int2_on_int1', (c.last(0x13) & 0x20) === 0x20);

    c.setRegister(0x1B, [0x28, 0x20, 0x40, 0x07]);
    c.setRegister(0x3B, [0xE0]);
    c.setRegister(0x53, [0x78]);
    const S = LSM6DSLSource;
    const expect = S.DATA_READY_XL | S.DATA_READY_G | S.DATA_READY_TEMP | S.FIFO_THRESHOLD |
        S.FIFO_OVERRUN | S.FIFO_FULL | S.WAKE_UP | S.FREE_FALL | S.SINGLE_TAP | S.ORIENTATION |
        S.TILT | S.STEP_DETECTED | S.SIGNIFICANT_MOTION | S.STEP_OVERFLOW;
    checkTrue('poll_interrupt', (await s.pollInterrupt()) === expect);

    // on/off interrupt via polling timer
    let seen = 0;
    await s.onInterrupt((st) => { seen = st; });
    await new Promise((r) => setTimeout(r, 30));
    await s.offInterrupt();
    checkTrue('on_interrupt_polls', seen === expect);

    // reset
    c.clear();
    await s.reset();
    checkTrue('reset', c.writes[0].equals(Buffer.from([0x12, 0x01])));

    console.log('===DONE: ' + passed + ' passed, ' + failed + ' failed===');
    process.exit(failed === 0 ? 0 : 1);
}

main().catch((e) => { console.error(e); process.exit(1); });
