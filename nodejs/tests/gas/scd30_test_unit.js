'use strict';
const { I2CConnectionMock } = require('../../packages/periph/src/connection/i2c_mock');
const { SCD30Full, SCD30Error, crc8 } = require('../../packages/periph/src/chips/gas/scd30');

let passed = 0;
let failed = 0;

function checkTrue(label, condition) {
    if (condition) { console.log('PASS', label); passed++; }
    else { console.log('FAIL', label); failed++; }
}

async function rejects(fn, cls = Error) {
    try { await fn(); } catch (e) { return e instanceof cls; }
    return false;
}

const word = (v) => { const b = [(v >> 8) & 0xFF, v & 0xFF]; return [...b, crc8(b)]; };
const cmd = (c, a) => [(c >> 8) & 0xFF, c & 0xFF, ...(a === undefined ? [] : word(a))];
function measurement(co2, t, rh) {
    const b = Buffer.alloc(12);
    b.writeFloatBE(co2, 0); b.writeFloatBE(t, 4); b.writeFloatBE(rh, 8);
    const out = [];
    for (let i = 0; i < 12; i += 2) out.push(...word((b[i] << 8) | b[i + 1]));
    return out;
}
const eq = (a, b) => JSON.stringify([...a]) === JSON.stringify([...b]);
const writes = (c) => c.writes.map((w) => [...w]);
const last = (c) => [...c.writes[c.writes.length - 1]];

(async () => {
    checkTrue('crc8_beef', crc8([0xBE, 0xEF]) === 0x92);
    checkTrue('crc8_zero', crc8([0, 0]) === 0x81);

    const c = new I2CConnectionMock();
    const s = new SCD30Full(c);
    s._readDelayMs = 0; s._pollMs = 0; s._resetMs = 0;
    checkTrue('constructor_no_bus_access', c.writes.length === 0);
    c.queueRead(word(0x0342));
    c.queueRead(word(2));
    await s.init();
    checkTrue('init_sequence', JSON.stringify(writes(c)) === JSON.stringify([cmd(0xD100), cmd(0x4600), cmd(0x0010, 0)]));

    c.writes.length = 0;
    c.queueRead(word(0)); c.queueRead(word(1)); c.queueRead(measurement(812.5, 23.25, 45.5));
    const r = await s.read();
    checkTrue('read_values', r.co2_ppm === 812.5 && r.temperature_c === 23.25 && r.humidity_rh === 45.5);
    checkTrue('read_keys', eq(Object.keys(r).sort().join(), ['co2_ppm', 'humidity_rh', 'temperature_c'].join()));
    checkTrue('read_polls_until_ready', JSON.stringify(writes(c)) === JSON.stringify([cmd(0x0202), cmd(0x0202), cmd(0x0300)]));

    c.queueRead(word(1)); c.queueRead(measurement(400, 20, 50));
    checkTrue('read_co2', (await s.readCo2()) === 400);
    c.queueRead(word(1)); c.queueRead(measurement(400, -5.5, 50));
    checkTrue('read_temperature_negative', (await s.readTemperature()) === -5.5);
    c.queueRead(word(1)); c.queueRead(measurement(400, 20, 61.25));
    checkTrue('read_humidity', (await s.readHumidity()) === 61.25);

    c.queueRead(word(1));
    checkTrue('data_ready_true', (await s.dataReady()) === true);
    c.queueRead(word(0));
    checkTrue('data_ready_false', (await s.dataReady()) === false);
    c.writes.length = 0;
    c.queueRead(measurement(1000, 21, 40));
    checkTrue('read_measurement', eq(await s.readMeasurement(), [1000, 21, 40]));
    checkTrue('read_measurement_no_poll', c.writes.length === 1 && eq(last(c), cmd(0x0300)));

    const bad = measurement(1, 2, 3); bad[17] ^= 0x01;
    c.queueRead(bad);
    checkTrue('crc_error_rejects', await rejects(() => s.readMeasurement(), SCD30Error));
    c.queueRead([0, 1]);
    checkTrue('short_read_rejects', await rejects(() => s.readWord(0x0202), SCD30Error));

    await s.start(101325);
    checkTrue('start_pressure_mbar', eq(last(c), cmd(0x0010, 1013)));
    await s.start(70049);
    checkTrue('start_pressure_rounds_down', eq(last(c), cmd(0x0010, 700)));
    await s.start(70050);
    checkTrue('start_pressure_rounds_up', eq(last(c), cmd(0x0010, 701)));
    await s.start();
    checkTrue('start_no_pressure', eq(last(c), cmd(0x0010, 0)));
    const n = c.writes.length;
    checkTrue('start_low_rejected', await rejects(() => s.start(69999), RangeError));
    checkTrue('start_high_rejected', await rejects(() => s.start(140001), RangeError));
    checkTrue('start_rejected_no_traffic', c.writes.length === n);
    await s.stop();
    checkTrue('stop', eq(last(c), cmd(0x0104)));

    await s.setInterval(5);
    checkTrue('set_interval', eq(last(c), cmd(0x4600, 5)));
    c.queueRead(word(5));
    checkTrue('get_interval', (await s.getInterval()) === 5);
    checkTrue('interval_rejected', await rejects(() => s.setInterval(1), RangeError) && await rejects(() => s.setInterval(1801), RangeError));

    await s.setAutoCalibration(true);
    checkTrue('set_asc_on', eq(last(c), cmd(0x5306, 1)));
    await s.setAutoCalibration(false);
    checkTrue('set_asc_off', eq(last(c), cmd(0x5306, 0)));
    c.queueRead(word(1));
    checkTrue('get_asc', (await s.getAutoCalibration()) === true);

    await s.setForcedCalibration(420);
    checkTrue('set_frc', eq(last(c), cmd(0x5204, 420)));
    c.queueRead(word(400));
    checkTrue('get_frc', (await s.getForcedCalibration()) === 400);
    checkTrue('frc_rejected', await rejects(() => s.setForcedCalibration(399), RangeError) && await rejects(() => s.setForcedCalibration(2001), RangeError));

    await s.setTemperatureOffset(1.5);
    checkTrue('set_offset', eq(last(c), cmd(0x5403, 150)));
    await s.setTemperatureOffset(0.014);
    checkTrue('set_offset_rounds', eq(last(c), cmd(0x5403, 1)));
    c.queueRead(word(275));
    checkTrue('get_offset', Math.abs((await s.getTemperatureOffset()) - 2.75) < 1e-9);
    checkTrue('offset_rejected', await rejects(() => s.setTemperatureOffset(-0.5), RangeError) && await rejects(() => s.setTemperatureOffset(655.36), RangeError));

    await s.setAltitude(520);
    checkTrue('set_altitude', eq(last(c), cmd(0x5102, 520)));
    c.queueRead(word(520));
    checkTrue('get_altitude', (await s.getAltitude()) === 520);
    checkTrue('altitude_rejected', await rejects(() => s.setAltitude(65536), RangeError));

    c.queueRead(word(0x0342));
    checkTrue('firmware_version', eq(await s.firmwareVersion(), [3, 66]));

    c.queueRead(word(0xBEEF));
    checkTrue('read_word', (await s.readWord(0x1234)) === 0xBEEF && eq(last(c), cmd(0x1234)));
    await s.writeWord(0x5102, 0xBEEF);
    checkTrue('write_word_crc', eq(last(c), [0x51, 0x02, 0xBE, 0xEF, 0x92]));
    checkTrue('write_word_rejected', await rejects(() => s.writeWord(0x10000, 0), RangeError));
    checkTrue('read_word_rejected', await rejects(() => s.readWord(-1), RangeError));

    await s.start(95000);
    c.writes.length = 0;
    await s.softReset();
    checkTrue('soft_reset_restarts', JSON.stringify(writes(c)) === JSON.stringify([cmd(0xD304), cmd(0x0010, 950)]));
    await s.stop();
    c.writes.length = 0;
    await s.softReset();
    checkTrue('soft_reset_stopped', JSON.stringify(writes(c)) === JSON.stringify([cmd(0xD304)]));

    s._marginMs = 0;
    s._interval = 0;
    for (let i = 0; i < 5; i++) c.queueRead(word(0));
    s._pollMs = 1;
    checkTrue('read_timeout', await rejects(() => s.read(), SCD30Error));

    const c2 = new I2CConnectionMock();
    const s2 = new SCD30Full(c2);
    s2._readDelayMs = 0;
    c2.queueRead(word(0x0342)); c2.queueRead(word(0));
    await s2.init();
    checkTrue('bad_interval_fallback', s2._interval === 2);

    console.log(`===DONE: ${passed} passed, ${failed} failed===`);
    process.exit(failed === 0 ? 0 : 1);
})();
