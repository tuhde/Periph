'use strict';
/**
 * Conformance test for #964: constructing a driver must never produce an
 * unhandled promise rejection, whatever the bus does, and a failed init must
 * reach the caller through the driver's async methods instead.
 *
 * Every exported *Minimal / *Full class is constructed on a mock connection
 * that fails at transfer 0, then at transfer 1, and so on until its init
 * sequence completes without reaching the failing transfer, and once on a bus
 * that works but returns only zeros (wrong chip ID). New drivers are picked
 * up automatically.
 *
 * Run: node nodejs/tests/conformance/init_rejection_test_unit.js
 */

const { AsyncLocalStorage } = require('async_hooks');
const fs = require('fs');
const path = require('path');

const CHIPS = path.resolve(__dirname, '../../packages/periph/src/chips');
const MAX_TRANSFERS = 80;

// Constructor arguments for drivers that need more than a connection.
const strip = (conn) => [conn(), 8];
const ARGS = {
    'accelerometer/lsm303.js': (conn) => [conn(), conn()],
    'adc_dac/ad7705.js': (conn) => [conn(), 2.5, 2457600],
    'adc_dac/ad7706.js': (conn) => [conn(), 2.5, 2457600],
    'display/il0376f.js': (conn) => [conn(), Buffer.alloc(120)],
    'display/mipi_dcs_tft.js': (conn) => [conn(), { width: 8, height: 8, ramWidth: 8, ramHeight: 8 }],
    'led/_NeoPixelRGBBase.js': (conn) => [conn(), 8, [1, 0, 2], 0],
    'led/_NeoPixelRGBWBase.js': (conn) => [conn(), 8, [1, 0, 2, 3], 0],
    'led/apa102.js': strip,
    'led/sk6812rgbw.js': strip,
    'led/ws2812b.js': strip,
    'led/ws2814.js': strip,
    'memory/_47xxx.js': (conn) => [conn(), 512, conn()],
};

// Exported bases that only work once a concrete chip class extends them.
const ABSTRACT = new Set(['VCNL4x00Minimal', 'VCNL4x00Full']);

// Failure points of one class are tried this many at a time, and this many
// classes run side by side: init sequences spend most of their time in timers.
const POINTS_PER_BATCH = 8;
const PARALLEL_CLASSES = 32;

const als = new AsyncLocalStorage();
const unhandled = new Map();
process.on('unhandledRejection', (err) => {
    const ctx = als.getStore();
    const name = ctx ? ctx.name : '(unattributed)';
    if (!unhandled.has(name)) unhandled.set(name, String((err && err.message) || err));
});

function conn() {
    const methods = {};
    return new Proxy({}, {
        get(target, key) {
            if (typeof key !== 'string' || key === 'then') return undefined;
            if (key === 'intPin') return null;
            return methods[key] ||= async (...args) => {
                const ctx = als.getStore();
                if (ctx && ctx.calls++ >= ctx.failAt) throw new Error('NACK');
                const n = key === 'read' ? args[0] : args[1];
                return Buffer.alloc(typeof n === 'number' ? n : 64);
            };
        },
    });
}

const sleep = (ms) => new Promise((r) => setTimeout(r, ms));

async function settle(driver) {
    const ready = driver._ready;
    if (ready && typeof ready.then === 'function') {
        let timer;
        await Promise.race([
            Promise.resolve(ready).catch(() => {}),
            new Promise((r) => { timer = setTimeout(r, 5000); }),
        ]);
        clearTimeout(timer);
    }
    // Let detached continuations run and Node report unhandled rejections.
    await sleep(2);
}

let passed = 0, failed = 0;
function check(label, ok, detail = '') {
    if (ok) { passed++; return; }
    failed++;
    console.log(`FAIL ${label}${detail ? ': ' + detail : ''}`);
}

/** Construct C once; resolves to false once init no longer reaches the failing transfer. */
async function attempt(rel, cls, C, failAt) {
    const mode = failAt < 0 ? 'zero-filled bus' : `failure at transfer ${failAt}`;
    const ctx = { name: `${rel} ${cls}, ${mode}`, calls: 0,
                  failAt: failAt < 0 ? Infinity : failAt };
    const makeArgs = ARGS[rel] || ((c) => [c()]);
    let driver = null, error = null;
    als.run(ctx, () => {
        try { driver = new C(...makeArgs(conn)); } catch (e) { error = e; }
    });
    if (error) {
        check(ctx.name, false, `constructor threw synchronously: ${error.message}`);
        return false;
    }
    await settle(driver);
    return failAt < 0 || ctx.calls > failAt;
}

async function sweepClass(rel, cls, C) {
    await attempt(rel, cls, C, -1);
    if (!await attempt(rel, cls, C, 0)) return;
    for (let first = 1; first < MAX_TRANSFERS; first += POINTS_PER_BATCH) {
        const points = Array.from({ length: POINTS_PER_BATCH }, (_, i) => first + i);
        const reached = await Promise.all(points.map((p) => attempt(rel, cls, C, p)));
        if (reached.includes(false)) return;
    }
}

async function sweep() {
    const queue = [];
    for (const category of fs.readdirSync(CHIPS).sort()) {
        for (const file of fs.readdirSync(path.join(CHIPS, category)).sort()) {
            if (!file.endsWith('.js')) continue;
            const rel = `${category}/${file}`;
            for (const [cls, C] of Object.entries(require(path.join(CHIPS, rel)))) {
                if (typeof C !== 'function' || !/^[A-Z].*(Minimal|Full)$/.test(cls)) continue;
                if (!ABSTRACT.has(cls)) queue.push([rel, cls, C]);
            }
        }
    }
    const classes = queue.length;
    await Promise.all(Array.from({ length: PARALLEL_CLASSES }, async () => {
        while (queue.length) await sweepClass(...queue.shift());
    }));
    await sleep(500);
    for (const [name, message] of unhandled) check(name, false, `unhandled rejection: ${message}`);
    check(`${classes} classes constructed without an unhandled rejection`,
          classes > 500 && unhandled.size === 0);
}

async function rejectsWithInitError(label, fn) {
    try {
        await fn();
        check(label, false, 'resolved');
    } catch (e) {
        check(label, e.message === 'NACK', `rejected with: ${e.message}`);
    }
}

/** A connection whose first transfer fails and all later ones succeed. */
function failsOnce() {
    let calls = 0;
    return new Proxy({}, {
        get(target, key) {
            if (typeof key !== 'string' || key === 'then') return undefined;
            if (key === 'intPin') return null;
            return async () => {
                if (calls++ === 0) throw new Error('NACK');
                return Buffer.alloc(64);
            };
        },
    });
}

async function propagation() {
    // [file, class, method, args]: the bus recovers after the first transfer,
    // so a NACK here can only be the stored init error.
    const cases = [
        ['accelerometer/adxl345', 'ADXL345Minimal', 'read', []],
        ['accelerometer/bma150', 'BMA150Minimal', 'read', []],
        ['accelerometer/bma180', 'BMA180Minimal', 'read', []],
        ['comms/rda5807m', 'RDA5807MMinimal', 'frequency', []],
        ['display/pcf8576', 'PCF8576Minimal', 'writeRaw', [0, [1]]],
        ['environmental/aht21', 'AHT21Minimal', 'read', []],
        ['environmental/bme280', 'BME280Minimal', 'temperature', []],
        ['environmental/bme680', 'BME680Minimal', 'temperature', []],
        ['environmental/bme688', 'BME688Minimal', 'temperature', []],
        ['gas/ens160', 'ENS160Minimal', 'status', []],
        ['imu/mpu6050', 'MPU6050Minimal', 'accel', []],
        ['imu/mpu9250', 'MPU9250Minimal', 'accel', []],
        ['imu/mpu9255', 'MPU9255Minimal', 'accel', []],
        ['io_expander/mcp23008', 'Mcp23008Minimal', 'readPort', []],
        ['io_expander/mcp23017', 'Mcp23017Minimal', 'readPort', []],
        ['io_expander/mcp23017', 'Mcp23017Full', 'configurePullup', [0, 0]],
        ['io_expander/pca6408a', 'Pca6408aFull', 'onInterrupt', [() => {}]],
        ['io_expander/pca6416a', 'Pca6416aFull', 'onInterrupt', [() => {}]],
        ['io_expander/pca9536', 'Pca9536Minimal', 'readPort', []],
        ['io_expander/pca9539', 'Pca9539Full', 'onInterrupt', [() => {}]],
        ['io_expander/pcf8574', 'Pcf8574Minimal', 'readPort', []],
        ['io_expander/pcf8574', 'Pcf8574Full', 'onInterrupt', [() => {}]],
        ['io_expander/pcf8575', 'Pcf8575Minimal', 'readPort', []],
        ['io_expander/pcf8575', 'Pcf8575Full', 'onInterrupt', [() => {}]],
        ['io_expander/tca9554', 'Tca9554Full', 'onInterrupt', [() => {}]],
        ['led/ht16k33', 'HT16K33Full', 'onInterrupt', [() => {}]],
        ['led/saa1064', 'SAA1064Minimal', 'clear', []],
        ['light/apds-9930', 'APDS9930Minimal', 'lux', []],
        ['light/apds9960', 'APDS9960Minimal', 'color', []],
        ['magnetometer/as5600', 'AS5600Minimal', 'angle', []],
        ['magnetometer/hmc5883l', 'HMC5883LMinimal', 'magneticField', []],
        ['other/mpr121', 'MPR121Minimal', 'touched', []],
        ['power/ade7953', 'ADE7953Minimal', 'voltage', []],
        ['power/ina219', 'INA219Minimal', 'voltage', []],
        ['power/ina226', 'INA226Minimal', 'voltage', []],
        ['pressure/bmp085', 'BMP085Minimal', 'temperature', []],
        ['pressure/bmp180', 'BMP180Minimal', 'temperature', []],
        ['pressure/bmp280', 'BMP280Minimal', 'temperature', []],
        ['pressure/bmp384', 'BMP384Minimal', 'temperature', []],
        ['pressure/lps22df', 'LPS22DFMinimal', 'pressure', []],
        ['pressure/lps28dfw', 'LPS28DFWMinimal', 'readPressure', []],
        ['rfid/mfrc522', 'MFRC522Minimal', 'isCardPresent', []],
        ['comms/mcp2515', 'MCP2515Minimal', 'recv', []],
        ['accelerometer/adxl362', 'ADXL362Minimal', 'read', []],
    ];
    for (const [file, cls, method, args] of cases) {
        const driver = new (require(path.join(CHIPS, file))[cls])(failsOnce());
        await sleep(20);
        await rejectsWithInitError(`${cls}.${method}() reports the init error`,
                                   () => driver[method](...args));
        if (driver._pollTimer) clearInterval(driver._pollTimer);
        for (const t of [].concat(driver._pollTimer || [])) clearInterval(t);
    }

    const { AD7706Minimal } = require(path.join(CHIPS, 'adc_dac/ad7706'));
    const adc = new AD7706Minimal(failsOnce(), 2.5, 2457600);
    await sleep(50);
    await rejectsWithInitError('AD7706Minimal.readRaw() reports the init error', () => adc.readRaw());

    const { LSM303Minimal } = require(path.join(CHIPS, 'accelerometer/lsm303'));
    const bus = failsOnce();
    const lsm = new LSM303Minimal(bus, bus);
    await sleep(50);
    await rejectsWithInitError('LSM303Minimal.readAcceleration() reports the init error',
                               () => lsm.readAcceleration());

    // MCP2515.init() is the documented way to (re)initialise: it must not be
    // blocked by a failed constructor init.
    const { MCP2515Minimal } = require(path.join(CHIPS, 'comms/mcp2515'));
    let calls = 0, mode = 0x80;
    const can = new MCP2515Minimal({
        async write(buf) {
            if (calls++ === 0) throw new Error('NACK');
            if (buf[0] === 0x02 && buf[1] === 0x0F) mode = buf[2] & 0xE0;
        },
        async writeRead(buf, n) { return Buffer.alloc(n, buf[0] === 0x03 ? mode : 0); },
    });
    await sleep(20);
    await rejectsWithInitError('MCP2515Minimal.recv() before re-init', () => can.recv());
    try {
        await can.init();
        await can.recv();
        check('MCP2515Minimal.init() recovers from a failed constructor init', true);
    } catch (e) {
        check('MCP2515Minimal.init() recovers from a failed constructor init', false, e.message);
    }

    // pin(n, 'out') starts a write of its own; it must not go unhandled either.
    for (const [file, cls] of [
        ['io_expander/mcp23008', 'Mcp23008Full'], ['io_expander/pca6408a', 'Pca6408aFull'],
        ['io_expander/pca6416a', 'Pca6416aFull'], ['io_expander/pca9536', 'Pca9536Full'],
        ['io_expander/pca9539', 'Pca9539Full'], ['io_expander/tca9554', 'Tca9554Full'],
        ['io_expander/pcf8574', 'Pcf8574Minimal'], ['io_expander/pcf8574', 'Pcf8574Full'],
        ['io_expander/pcf8575', 'Pcf8575Minimal'], ['io_expander/pcf8575', 'Pcf8575Full'],
    ]) {
        const name = `${cls}.pin(0, 'out')`;
        let pin;
        als.run({ name, calls: 0, failAt: 0 }, () => {
            pin = new (require(path.join(CHIPS, file))[cls])(conn()).pin(0, 'out');
        });
        await sleep(20);
        check(`${name} leaves no unhandled rejection`, !unhandled.has(name), unhandled.get(name));
        await rejectsWithInitError(`${name}.write() reports the error`,
                                   () => als.run({ name, calls: 0, failAt: 0 }, () => pin.write(1)));
    }
}

(async () => {
    await propagation();
    await sweep();
    console.log(`${passed} passed, ${failed} failed`);
    process.exit(failed ? 1 : 0);
})();
