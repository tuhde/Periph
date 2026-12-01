'use strict';
const { I2CConnectionMock } = require('../../packages/periph/src/connection/i2c_mock');
const { SGP30Minimal, SGP30Full, SGP30Error, crc8, absoluteHumidity } = require('../../packages/periph/src/chips/gas/sgp30');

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
const cmd = (c, ...args) => [(c >> 8) & 0xFF, c & 0xFF, ...args.flatMap(word)];
const eq = (a, b) => JSON.stringify(a) === JSON.stringify(b);
const writes = (c) => c.writes.map((w) => [...w]);
const last = (c) => [...c.writes[c.writes.length - 1]];
const SERIAL = words(0x0000, 0x0123, 0x4567);

function make(cls) {
    const c = new I2CConnectionMock();
    const s = new cls(c);
    s.waits = [];
    s._delay = async (ms) => { s.waits.push(ms); };
    return [c, s];
}

(async () => {
    checkTrue('crc8_beef', crc8([0xBE, 0xEF]) === 0x92);

    {
        const [c, m] = make(SGP30Minimal);
        checkTrue('constructor_no_bus_access', c.writes.length === 0);
        c.queueRead(SERIAL);
        await m.init();
        checkTrue('init_sequence', eq(writes(c), [cmd(0x3682), cmd(0x2003)]));
        checkTrue('init_waits', eq(m.waits, [1, 10]));

        c.writes.length = 0;
        m.waits.length = 0;
        c.queueRead(words(400, 0));
        checkTrue('read_init_phase', eq(await m.read(), { co2eq_ppm: 400, tvoc_ppb: 0 }));
        checkTrue('read_command', eq(writes(c), [cmd(0x2008)]) && eq(m.waits, [12]));
        c.queueRead(words(812, 1234));
        const r = await m.read();
        checkTrue('read_values', r.co2eq_ppm === 812 && r.tvoc_ppb === 1234);
        const bad = words(812, 1234);
        bad[5] ^= 0xFF;
        c.queueRead(bad);
        checkTrue('read_crc_error', await rejects(() => m.read(), SGP30Error));
        c.queueRead(word(812));
        checkTrue('read_short', await rejects(() => m.read(), SGP30Error));
    }

    const [c, s] = make(SGP30Full);
    c.queueRead(SERIAL);
    await s.init();

    c.queueRead(words(60000, 5));
    checkTrue('read_co2eq', (await s.readCo2eq()) === 60000);
    c.queueRead(words(400, 60000));
    checkTrue('read_tvoc', (await s.readTvoc()) === 60000);

    c.writes.length = 0;
    s.waits.length = 0;
    c.queueRead(words(13600, 18200));
    checkTrue('read_raw', eq(await s.readRaw(), [13600, 18200]));
    checkTrue('read_raw_command', eq(writes(c), [cmd(0x2050)]) && eq(s.waits, [25]));

    c.writes.length = 0;
    c.queueRead(words(0x8A3C, 0x91B2));
    checkTrue('get_baseline', eq(await s.getBaseline(), [0x8A3C, 0x91B2]));
    checkTrue('get_baseline_command', eq(writes(c), [cmd(0x2015)]));

    c.writes.length = 0;
    await s.setBaseline(0x8A3C, 0x91B2);
    checkTrue('set_baseline_order', eq(writes(c), [cmd(0x201E, 0x91B2, 0x8A3C)]));
    checkTrue('set_baseline_range', await rejects(() => s.setBaseline(0x10000, 0), RangeError));

    c.writes.length = 0;
    await s.setHumidity(15.5);
    checkTrue('set_humidity_example', eq(writes(c), [cmd(0x2061, 0x0F80)]));
    await s.setHumidity(0);
    checkTrue('set_humidity_off', eq(last(c), cmd(0x2061, 0x0000)));
    await s.setHumidity(11.57);
    checkTrue('set_humidity_default', eq(last(c), cmd(0x2061, 0x0B92)));
    await s.setHumidity(255.996);
    checkTrue('set_humidity_max', eq(last(c), cmd(0x2061, 0xFFFF)));
    checkTrue('set_humidity_too_high', await rejects(() => s.setHumidity(256), RangeError));
    checkTrue('set_humidity_negative', await rejects(() => s.setHumidity(-1), RangeError));

    const ah = absoluteHumidity(50, 25);
    checkTrue('absolute_humidity', Math.abs(ah - 11.5) < 0.1);
    c.writes.length = 0;
    checkTrue('set_humidity_from_rh_returns', Math.abs((await s.setHumidityFromRh(50, 25)) - ah) < 1e-9);
    checkTrue('set_humidity_from_rh_word', eq(writes(c), [cmd(0x2061, Math.floor(ah * 256 + 0.5))]));

    c.writes.length = 0;
    await s.initAirQuality();
    checkTrue('init_air_quality', eq(writes(c), [cmd(0x2003)]));

    c.writes.length = 0;
    s.waits.length = 0;
    c.queueRead(word(0xD400));
    checkTrue('self_test_passed', await s.selfTest());
    checkTrue('self_test_command', eq(writes(c), [cmd(0x2032)]) && eq(s.waits, [220]));
    c.queueRead(word(0x0000));
    checkTrue('self_test_failed', !(await s.selfTest()));

    c.queueRead(word(0x0020));
    checkTrue('feature_set', (await s.featureSet()) === 0x0020);
    c.queueRead(SERIAL);
    checkTrue('serial_id', (await s.serialId()) === 0x000001234567);
    c.queueRead(words(0xFFFF, 0xFFFF, 0xFFFF));
    checkTrue('serial_id_48bit', (await s.serialId()) === 2 ** 48 - 1);

    const gc = new I2CConnectionMock();
    c.writes.length = 0;
    await s.softReset(gc);
    checkTrue('soft_reset_general_call', eq(writes(gc), [[0x06]]));
    checkTrue('soft_reset_reinit', eq(writes(c), [cmd(0x2003)]));
    checkTrue('soft_reset_needs_connection', await rejects(() => s.softReset(null), SGP30Error));

    c.writes.length = 0;
    c.queueRead(word(0xBEEF));
    checkTrue('read_word', (await s.readWord(0x202F)) === 0xBEEF && eq(writes(c), [cmd(0x202F)]));
    checkTrue('read_word_range', await rejects(() => s.readWord(0x10000), RangeError));
    await s.writeCommand(0x2061, [0xBE, 0xEF]);
    checkTrue('write_command_crc', eq(last(c), [0x20, 0x61, 0xBE, 0xEF, 0x92]));
    await s.writeCommand(0x2003);
    checkTrue('write_command_no_data', eq(last(c), [0x20, 0x03]));
    checkTrue('write_command_odd', await rejects(() => s.writeCommand(0x2061, [0x01]), RangeError));

    console.log(`===DONE: ${passed} passed, ${failed} failed===`);
    process.exit(failed === 0 ? 0 : 1);
})();
