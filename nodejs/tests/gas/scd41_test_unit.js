'use strict';
const { I2CConnectionMock } = require('../../packages/periph/src/connection/i2c_mock');
const { SCD41Full, SCD41Error, crc8 } = require('../../packages/periph/src/chips/gas/scd41');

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
const words = (...ws) => ws.flatMap(word);
const cmd = (c, a) => [(c >> 8) & 0xFF, c & 0xFF, ...(a === undefined ? [] : word(a))];
const eq = (a, b) => JSON.stringify(a) === JSON.stringify(b);
const writes = (c) => c.writes.map((w) => [...w]);
const last = (c, k = 1) => [...c.writes[c.writes.length - k]];
const STOP = cmd(0x3F86);
const START = cmd(0x21B1);
const START_LP = cmd(0x21AC);

(async () => {
    checkTrue('crc8_beef', crc8([0xBE, 0xEF]) === 0x92);
    checkTrue('crc8_offset_example', crc8([0x07, 0xE6]) === 0x48);

    const c = new I2CConnectionMock();
    const s = new SCD41Full(c);
    let clock = 0;
    s._delay = async (ms) => { clock += ms; };
    s._now = () => clock;
    checkTrue('constructor_no_bus_access', c.writes.length === 0);
    c.queueRead(words(0x1234, 0x5678, 0x9ABC));
    await s.init();
    checkTrue('init_sequence', eq(writes(c), [STOP, cmd(0x3682), START]));

    c.writes.length = 0;
    c.queueRead(word(0x0000));
    c.queueRead(word(0x8000));
    c.queueRead(word(0x8006));
    c.queueRead([0x01, 0xF4, 0x33, 0x66, 0x67, 0xA2, 0x5E, 0xB9, 0x3C]);
    const r = await s.read();
    checkTrue('read_keys', eq(Object.keys(r).sort(), ['co2_ppm', 'humidity_rh', 'temperature_c']));
    checkTrue('read_values', r.co2_ppm === 500 && Math.abs(r.temperature_c - 25) < 0.01 && Math.abs(r.humidity_rh - 37) < 0.01);
    checkTrue('read_polls_until_ready', eq(writes(c), [cmd(0xE4B8), cmd(0xE4B8), cmd(0xE4B8), cmd(0xEC05)]));

    c.queueRead(word(1)); c.queueRead(words(812, 0x6667, 0x5EB9));
    checkTrue('read_co2', (await s.readCo2()) === 812);
    c.queueRead(word(1)); c.queueRead(words(400, 0x0000, 0x5EB9));
    checkTrue('read_temperature_min', (await s.readTemperature()) === -45);
    c.queueRead(word(1)); c.queueRead(words(400, 0x6667, 0x8000));
    checkTrue('read_humidity', (await s.readHumidity()) === 50);

    c.queueRead(word(0x07FF));
    checkTrue('data_ready_true', (await s.dataReady()) === true);
    c.queueRead(word(0xF800));
    checkTrue('data_ready_false', (await s.dataReady()) === false);
    c.writes.length = 0;
    c.queueRead(words(1000, 0x6667, 0x5EB9));
    const m = await s.readMeasurement();
    checkTrue('read_measurement', m[0] === 1000 && Math.abs(m[1] - 25) < 0.01 && Math.abs(m[2] - 37) < 0.01);
    checkTrue('read_measurement_no_poll', eq(writes(c), [cmd(0xEC05)]));

    const bad = words(1, 2, 3);
    bad[8] ^= 0x01;
    c.queueRead(bad);
    checkTrue('crc_error_raises', await rejects(() => s.readMeasurement(), SCD41Error));
    c.queueRead([0x00, 0x01]);
    checkTrue('short_read_raises', await rejects(() => s.readWord(0xE4B8), SCD41Error));

    c.writes.length = 0;
    await s.setTemperatureOffset(5.4);
    checkTrue('set_offset_stop_restart', eq(writes(c), [STOP, cmd(0x241D, 0x07E6), START]));
    c.queueRead(word(1498));
    checkTrue('get_offset', Math.abs((await s.getTemperatureOffset()) - 4) < 0.01);
    checkTrue('offset_negative_rejected', await rejects(() => s.setTemperatureOffset(-0.5), RangeError));
    checkTrue('offset_high_rejected', await rejects(() => s.setTemperatureOffset(175), RangeError));

    await s.setAltitude(520);
    checkTrue('set_altitude', eq(last(c, 2), cmd(0x2427, 520)));
    c.queueRead(word(520));
    checkTrue('get_altitude', (await s.getAltitude()) === 520);
    checkTrue('altitude_rejected', await rejects(() => s.setAltitude(65536), RangeError));

    c.writes.length = 0;
    await s.setAmbientPressure(101325);
    checkTrue('ambient_pressure_no_stop', eq(writes(c), [cmd(0xE000, 1013)]));
    await s.setAmbientPressure(101350);
    checkTrue('ambient_pressure_rounds_up', eq(last(c), cmd(0xE000, 1014)));
    checkTrue('ambient_pressure_negative', await rejects(() => s.setAmbientPressure(-1), RangeError));
    checkTrue('ambient_pressure_high', await rejects(() => s.setAmbientPressure(6553550), RangeError));

    await s.setAutoCalibration(false);
    checkTrue('set_asc_off', eq(last(c, 2), cmd(0x2416, 0)));
    await s.setAutoCalibration(true);
    checkTrue('set_asc_on', eq(last(c, 2), cmd(0x2416, 1)));
    c.queueRead(word(1));
    checkTrue('get_asc', (await s.getAutoCalibration()) === true);
    c.queueRead(word(0));
    checkTrue('get_asc_off', (await s.getAutoCalibration()) === false);

    c.writes.length = 0;
    c.queueRead(word(0x8000 - 20));
    checkTrue('frc_correction', (await s.forceRecalibration(420)) === -20);
    checkTrue('frc_sequence', eq(writes(c), [STOP, cmd(0x362F, 420), START]));
    c.writes.length = 0;
    c.queueRead(word(0xFFFF));
    checkTrue('frc_failed_raises', await rejects(() => s.forceRecalibration(420), SCD41Error));
    checkTrue('frc_failed_restarts', eq(last(c), START));
    checkTrue('frc_rejected', await rejects(() => s.forceRecalibration(65536), RangeError));

    c.queueRead(words(0x1234, 0x5678, 0x9ABC));
    checkTrue('serial_number', (await s.serialNumber()) === 0x123456789ABC);
    c.queueRead(word(0));
    checkTrue('self_test_ok', (await s.selfTest()) === true);
    c.queueRead(word(1));
    checkTrue('self_test_fail', (await s.selfTest()) === false);

    c.writes.length = 0;
    await s.persistSettings();
    await s.factoryReset();
    await s.reinit();
    checkTrue('maintenance_commands', eq(writes(c), [STOP, cmd(0x3615), START, STOP, cmd(0x3632), START,
        STOP, cmd(0x3646), START]));

    c.writes.length = 0;
    await s.startLowPowerPeriodic();
    checkTrue('start_low_power', eq(writes(c), [STOP, START_LP]));
    await s.setAltitude(0);
    checkTrue('restart_low_power', eq(last(c), START_LP));

    await s.stopPeriodic();
    c.writes.length = 0;
    await s.setAltitude(100);
    checkTrue('idle_no_stop', eq(writes(c), [cmd(0x2427, 100)]));
    await s.startPeriodic();
    checkTrue('start_periodic_from_idle', eq(last(c), START));

    // single shot: periodic mode is stopped and restarted around the measurement
    c.writes.length = 0;
    c.queueRead(words(650, 0x6667, 0x5EB9));
    const ss = await s.measureSingleShot();
    checkTrue('single_shot_values', ss[0] === 650 && Math.abs(ss[1] - 25) < 0.01 && Math.abs(ss[2] - 37) < 0.01);
    checkTrue('single_shot_sequence', eq(writes(c), [STOP, cmd(0x219D), cmd(0xEC05), START]));
    c.writes.length = 0;
    c.queueRead(words(0, 0x6667, 0x8000));
    const rht = await s.measureSingleShotRhtOnly();
    checkTrue('single_shot_rht_values', rht.length === 2 && Math.abs(rht[0] - 25) < 0.01 && rht[1] === 50);
    checkTrue('single_shot_rht_sequence', eq(writes(c), [STOP, cmd(0x2196), cmd(0xEC05), START]));
    await s.stopPeriodic();
    c.writes.length = 0;
    c.queueRead(words(700, 0x6667, 0x5EB9));
    await s.measureSingleShot();
    checkTrue('single_shot_idle_no_restart', eq(writes(c), [cmd(0x219D), cmd(0xEC05)]));
    const bad2 = words(1, 2, 3);
    bad2[2] ^= 0x01;
    c.queueRead(bad2);
    checkTrue('single_shot_crc_error', await rejects(() => s.measureSingleShot(), SCD41Error));
    await s.startPeriodic();

    c.queueRead(word(0xBEEF));
    checkTrue('read_word', (await s.readWord(0x1234)) === 0xBEEF && eq(last(c), cmd(0x1234)));
    await s.writeWord(0x2427, 0xBEEF);
    checkTrue('write_word_crc', eq(last(c), [0x24, 0x27, 0xBE, 0xEF, 0x92]));
    checkTrue('write_word_rejected', await rejects(() => s.writeWord(0x10000, 0), RangeError));
    checkTrue('read_word_rejected', await rejects(() => s.readWord(-1), RangeError));

    clock = 0;
    for (let i = 0; i < 80; i++) c.queueRead(word(0));
    checkTrue('read_timeout', await rejects(() => s.read(), SCD41Error));
    checkTrue('read_timeout_after_6s', clock >= 6000 && clock < 6300);

    console.log(`===DONE: ${passed} passed, ${failed} failed===`);
    process.exit(failed ? 1 : 0);
})();
