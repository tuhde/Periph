'use strict';
const { I2CConnectionMock } = require('../../packages/periph/src/connection/i2c_mock');
const { SGP40Minimal, SGP40Full, SGP40Error, GasIndexAlgorithm, crc8 } = require('../../packages/periph/src/chips/gas/sgp40');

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

function throws(fn, cls = Error) {
    try { fn(); } catch (e) { return e instanceof cls; }
    return false;
}

const word = (v) => { const b = [(v >> 8) & 0xFF, v & 0xFF]; return [...b, crc8(b)]; };
const words = (...ws) => ws.flatMap(word);
const cmd = (c, ...args) => [(c >> 8) & 0xFF, c & 0xFF, ...args.flatMap(word)];
const eq = (a, b) => JSON.stringify(a) === JSON.stringify(b);
const writes = (c) => c.writes.map((w) => [...w]);
const last = (c) => [...c.writes[c.writes.length - 1]];
const SERIAL = words(0x0000, 0x0123, 0x4567);
const DEFAULT_CMD = [0x26, 0x0F, 0x80, 0x00, 0xA2, 0x66, 0x66, 0x93];

function make(cls) {
    const c = new I2CConnectionMock();
    const s = new cls(c);
    s.waits = [];
    s._delay = async (ms) => { s.waits.push(ms); };
    return [c, s];
}

(async () => {
    checkTrue('crc8_beef', crc8([0xBE, 0xEF]) === 0x92);
    checkTrue('crc8_default_rh', crc8([0x80, 0x00]) === 0xA2);
    checkTrue('crc8_default_t', crc8([0x66, 0x66]) === 0x93);
    checkTrue('crc8_min', crc8([0x00, 0x00]) === 0x81);
    checkTrue('crc8_max', crc8([0xFF, 0xFF]) === 0xAC);

    {
        const [c, m] = make(SGP40Minimal);
        checkTrue('constructor_no_bus_access', c.writes.length === 0);
        c.queueRead(SERIAL);
        await m.init();
        checkTrue('init_sequence', eq(writes(c), [cmd(0x3682)]));

        c.writes.length = 0;
        m.waits.length = 0;
        c.queueRead(word(30000));
        const r = await m.read();
        checkTrue('read_command', eq(writes(c), [DEFAULT_CMD]) && eq(m.waits, [30]));
        checkTrue('read_values', r.voc_raw === 30000 && r.voc_index === 0);
        const bad = word(30000);
        bad[2] ^= 0xFF;
        c.queueRead(bad);
        checkTrue('read_crc_error', await rejects(() => m.read(), SGP40Error));
        c.queueRead(word(30000).slice(0, 2));
        checkTrue('read_short', await rejects(() => m.read(), SGP40Error));
    }

    {
        const a = new GasIndexAlgorithm();
        let blackout = true;
        for (let i = 0; i < 46; i++) if (a.process(30000) !== 0) blackout = false;
        checkTrue('blackout', blackout);
        let inRange = true;
        let v = 0;
        for (let i = 0; i < 300; i++) { v = a.process(30000); if (v < 1 || v > 500) inRange = false; }
        checkTrue('index_range', inRange);
        const a2 = new GasIndexAlgorithm();
        for (let i = 0; i < 1500; i++) a2.process(30000);
        const steady = a2.process(30000);
        checkTrue('index_steady_state', steady >= 50 && steady <= 150);
        let drop = 0;
        for (let i = 0; i < 120; i++) drop = a2.process(25000);
        checkTrue('index_rises_on_voc_event', drop > steady);
        a2.reset();
        checkTrue('algorithm_reset', a2.process(30000) === 0);
    }

    const [c, s] = make(SGP40Full);
    c.queueRead(SERIAL);
    await s.init();

    c.writes.length = 0;
    s.waits.length = 0;
    c.queueRead(word(31000));
    checkTrue('read_raw_default', (await s.readRaw()) === 31000);
    checkTrue('read_raw_default_cmd', eq(writes(c), [DEFAULT_CMD]) && eq(s.waits, [30]));

    c.writes.length = 0;
    c.queueRead(word(31000));
    await s.readRaw(50.0, 25.0);
    checkTrue('compensation_default_values', eq(writes(c), [DEFAULT_CMD]));
    c.queueRead(word(31000));
    await s.readRaw(100.0, 130.0);
    checkTrue('compensation_max', eq(last(c), cmd(0x260F, 0xFFFF, 0xFFFF)));
    c.queueRead(word(31000));
    await s.readRaw(0.0, -45.0);
    checkTrue('compensation_min', eq(last(c), cmd(0x260F, 0x0000, 0x0000)));
    c.queueRead(word(31000));
    await s.readRaw(150.0, 200.0);
    checkTrue('compensation_clamped', eq(last(c), cmd(0x260F, 0xFFFF, 0xFFFF)));
    c.queueRead(word(31000));
    await s.readRaw(45.0, 22.5);
    const live = cmd(0x260F, Math.floor(45.0 * 65535 / 100 + 0.5), Math.floor((22.5 + 45) * 65535 / 175 + 0.5));
    checkTrue('compensation_live', eq(last(c), live));
    checkTrue('read_raw_one_arg', await rejects(() => s.readRaw(50.0, null), RangeError));
    checkTrue('read_raw_one_arg_t', await rejects(() => s.readRaw(null, 25.0), RangeError));
    checkTrue('set_compensation_one_arg', throws(() => s.setCompensation(50.0, null), RangeError));

    s.setCompensation(45.0, 22.5);
    c.writes.length = 0;
    c.queueRead(word(31000));
    await s.readRaw();
    c.queueRead(word(31000));
    await s.read();
    c.queueRead(word(31000));
    await s.readVocIndex();
    checkTrue('stored_compensation', eq(writes(c), [live, live, live]));
    s.setCompensation(null, null);
    c.writes.length = 0;
    c.queueRead(word(31000));
    await s.readRaw();
    checkTrue('default_compensation_restored', eq(writes(c), [DEFAULT_CMD]));

    s.resetAlgorithm();
    let allZero = true;
    for (let i = 0; i < 46; i++) {
        c.queueRead(word(30000));
        if ((await s.readVocIndex()) !== 0) allZero = false;
    }
    checkTrue('voc_index_blackout', allZero);
    c.queueRead(word(30000));
    const afterBlackout = await s.readVocIndex();
    checkTrue('voc_index_after_blackout', afterBlackout >= 1 && afterBlackout <= 500);
    s.resetAlgorithm();
    c.queueRead(word(30000));
    checkTrue('reset_restarts_blackout', (await s.readVocIndex()) === 0);

    c.writes.length = 0;
    s.waits.length = 0;
    c.queueRead(word(0xD400));
    checkTrue('self_test_passed', await s.selfTest());
    checkTrue('self_test_command', eq(writes(c), [cmd(0x280E)]) && eq(s.waits, [320]));
    c.queueRead(word(0x4B00));
    checkTrue('self_test_failed', !(await s.selfTest()));
    c.queueRead(word(0xD4FF));
    checkTrue('self_test_ignores_second_byte', await s.selfTest());

    c.writes.length = 0;
    await s.heaterOff();
    checkTrue('heater_off', eq(writes(c), [cmd(0x3615)]));

    c.queueRead(words(0x0000, 0x0123, 0x4567));
    checkTrue('serial_number', (await s.serialNumber()) === 0x000001234567);
    c.queueRead(words(0xFFFF, 0xFFFF, 0xFFFF));
    checkTrue('serial_number_48bit', (await s.serialNumber()) === 2 ** 48 - 1);

    const gc = new I2CConnectionMock();
    c.writes.length = 0;
    await s.softReset(gc);
    checkTrue('soft_reset_general_call', eq(writes(gc), [[0x06]]) && c.writes.length === 0);
    checkTrue('soft_reset_needs_connection', await rejects(() => s.softReset(null), SGP40Error));

    c.writes.length = 0;
    c.queueRead(word(0xBEEF));
    checkTrue('read_word', (await s.readWord(0x3682)) === 0xBEEF && eq(writes(c), [cmd(0x3682)]));
    checkTrue('read_word_range', await rejects(() => s.readWord(0x10000), RangeError));
    await s.writeCommand(0x260F, [0xBE, 0xEF]);
    checkTrue('write_command_crc', eq(last(c), [0x26, 0x0F, 0xBE, 0xEF, 0x92]));
    await s.writeCommand(0x3615);
    checkTrue('write_command_no_data', eq(last(c), [0x36, 0x15]));
    checkTrue('write_command_odd', await rejects(() => s.writeCommand(0x260F, [0x01]), RangeError));

    console.log(`===DONE: ${passed} passed, ${failed} failed===`);
    process.exit(failed === 0 ? 0 : 1);
})();
