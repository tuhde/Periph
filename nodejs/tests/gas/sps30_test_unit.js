'use strict';
const { I2CConnectionMock } = require('../../packages/periph/src/connection/i2c_mock');
const { SPS30Minimal, SPS30Full, SPS30Error, crc8 } = require('../../packages/periph/src/chips/gas/sps30');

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

// split data into 2-byte words, each followed by its CRC
const words = (data) => {
    const out = [];
    for (let i = 0; i < data.length; i += 2) out.push(data[i], data[i + 1], crc8([data[i], data[i + 1]]));
    return out;
};
const ptr = (p, data = []) => [(p >> 8) & 0xFF, p & 0xFF, ...words(data)];
const eq = (a, b) => JSON.stringify(a) === JSON.stringify(b);
const writes = (c) => c.writes.map((w) => [...w]);
const last = (c) => [...c.writes[c.writes.length - 1]];
const stringResponse = (text) => {
    const b = Buffer.alloc(32);
    b.write(text, 'ascii');
    return words([...b]);
};

const VALUES = [1.5, 2.25, 3.0, 4.75, 10.0, 12.5, 13.0, 13.5, 14.0, 0.5];
const fl = Buffer.alloc(40);
VALUES.forEach((v, i) => fl.writeFloatBE(v, 4 * i));
const MEASURED = words([...fl]);
const READY = words([0x00, 0x01]);
const NOT_READY = words([0x00, 0x00]);
const START = [0x00, 0x10, 0x03, 0x00, 0xAC];
const ARTICLE = stringResponse('00080000');

function make(cls) {
    const c = new I2CConnectionMock();
    const s = new cls(c);
    s.waits = [];
    s._delay = async (ms) => { s.waits.push(ms); };
    return [c, s];
}

(async () => {
    checkTrue('crc8_beef', crc8([0xBE, 0xEF]) === 0x92);
    checkTrue('crc8_start_argument', crc8([0x03, 0x00]) === 0xAC);
    checkTrue('crc8_min', crc8([0x00, 0x00]) === 0x81);

    {
        const [c, m] = make(SPS30Minimal);
        checkTrue('constructor_no_bus_access', c.writes.length === 0);
        c.queueRead(ARTICLE);
        await m.init();
        checkTrue('init_sequence', eq(writes(c), [ptr(0xD025), START]) && eq(m.waits, [20]));

        c.writes.length = 0;
        m.waits.length = 0;
        c.queueRead(READY);
        c.queueRead(MEASURED);
        const r = await m.read();
        checkTrue('read_commands', eq(writes(c), [ptr(0x0202), ptr(0x0300)]) && m.waits.length === 0);
        checkTrue('read_values', eq(r, { pm1_0: 1.5, pm2_5: 2.25, pm4_0: 3.0, pm10: 4.75 }));

        c.writes.length = 0;
        m.waits.length = 0;
        c.queueRead(NOT_READY);
        c.queueRead(NOT_READY);
        c.queueRead(READY);
        c.queueRead(MEASURED);
        await m.read();
        checkTrue('read_polls_100ms', eq(writes(c), [ptr(0x0202), ptr(0x0202), ptr(0x0202), ptr(0x0300)])
            && eq(m.waits, [100, 100]));

        m.waits.length = 0;
        for (let i = 0; i < 40; i++) c.queueRead(NOT_READY);
        checkTrue('read_timeout', await rejects(() => m.read(), SPS30Error));
        checkTrue('read_timeout_4s', m.waits.reduce((a, b) => a + b, 0) === 4000);

        const bad = [...MEASURED];
        bad[58] ^= 0x01;
        c.queueRead(READY);
        c.queueRead(bad);
        checkTrue('read_crc_error', await rejects(() => m.read(), SPS30Error));
        c.queueRead(READY);
        c.queueRead(MEASURED.slice(0, 30));
        checkTrue('read_short', await rejects(() => m.read(), SPS30Error));

        const [c2, m2] = make(SPS30Minimal);
        const badArticle = [...ARTICLE];
        badArticle[2] ^= 0xFF;
        c2.queueRead(badArticle);
        checkTrue('init_crc_error', await rejects(() => m2.init(), SPS30Error));
    }

    {
        const [c, s] = make(SPS30Full);
        c.queueRead(ARTICLE);
        await s.init();

        c.queueRead(READY);
        c.queueRead(MEASURED);
        checkTrue('read_all', eq(await s.readAll(), {
            pm1_0: 1.5, pm2_5: 2.25, pm4_0: 3.0, pm10: 4.75, nc0_5: 10.0, nc1_0: 12.5, nc2_5: 13.0,
            nc4_0: 13.5, nc10: 14.0, typical_size_um: 0.5,
        }));
        c.queueRead(READY);
        c.queueRead(MEASURED);
        checkTrue('read_number_concentration', eq(await s.readNumberConcentration(),
            { nc0_5: 10.0, nc1_0: 12.5, nc2_5: 13.0, nc4_0: 13.5, nc10: 14.0 }));

        c.writes.length = 0;
        c.queueRead(READY);
        checkTrue('data_ready_true', (await s.dataReady()) === true && eq(writes(c), [ptr(0x0202)]));
        c.queueRead(NOT_READY);
        checkTrue('data_ready_false', (await s.dataReady()) === false);
        c.queueRead(words([0x01, 0x00]));
        checkTrue('data_ready_byte1_only', (await s.dataReady()) === false);

        c.writes.length = 0;
        s.waits.length = 0;
        await s.stop();
        await s.start();
        checkTrue('stop_start', eq(writes(c), [ptr(0x0104), START]) && eq(s.waits, [20, 20]));

        c.writes.length = 0;
        await s.setCleaningInterval(345600);
        checkTrue('set_cleaning_interval', eq(writes(c), [ptr(0x8004, [0x00, 0x05, 0x46, 0x00])]));
        await s.setCleaningInterval(0xFFFFFFFF);
        checkTrue('set_cleaning_interval_max', eq(last(c), ptr(0x8004, [0xFF, 0xFF, 0xFF, 0xFF])));
        await s.setCleaningInterval(0);
        checkTrue('set_cleaning_interval_disable', eq(last(c), ptr(0x8004, [0, 0, 0, 0])));
        checkTrue('set_cleaning_interval_range', await rejects(() => s.setCleaningInterval(2 ** 32), RangeError));
        checkTrue('set_cleaning_interval_negative', await rejects(() => s.setCleaningInterval(-1), RangeError));

        c.writes.length = 0;
        c.queueRead(words([0x00, 0x09, 0x3A, 0x80]));
        checkTrue('get_cleaning_interval', (await s.getCleaningInterval()) === 604800 && eq(writes(c), [ptr(0x8004)]));
        c.queueRead(words([0xFF, 0xFF, 0xFF, 0xFF]));
        checkTrue('get_cleaning_interval_32bit', (await s.getCleaningInterval()) === 0xFFFFFFFF);

        c.writes.length = 0;
        s.waits.length = 0;
        await s.startFanCleaning();
        checkTrue('start_fan_cleaning', eq(writes(c), [ptr(0x5607)]) && eq(s.waits, [10000]));

        c.writes.length = 0;
        c.queueRead(ARTICLE);
        checkTrue('article_code', (await s.articleCode()) === '00080000' && eq(writes(c), [ptr(0xD025)]));
        c.writes.length = 0;
        c.queueRead(stringResponse('AB12CD34EF56GH78'));
        checkTrue('serial_number', (await s.serialNumber()) === 'AB12CD34EF56GH78' && eq(writes(c), [ptr(0xD033)]));
        c.queueRead(words([...Buffer.from('X'.repeat(32))]));
        checkTrue('serial_number_32_chars', (await s.serialNumber()) === 'X'.repeat(32));

        c.writes.length = 0;
        s.waits.length = 0;
        await s.reset();
        checkTrue('reset', eq(writes(c), [ptr(0xD304)]) && eq(s.waits, [100]));

        c.writes.length = 0;
        c.queueRead(words([0xBE, 0xEF]));
        const w = await s.readWord(0x0202);
        checkTrue('read_word', eq([...w], [0xBE, 0xEF]) && eq(writes(c), [ptr(0x0202)]));
        checkTrue('read_word_range', await rejects(() => s.readWord(0x10000), RangeError));
        c.queueRead([0xBE, 0xEF, 0x00]);
        checkTrue('read_word_crc', await rejects(() => s.readWord(0x0202), SPS30Error));
        await s.writeCommand(0x0010, [0x03, 0x00]);
        checkTrue('write_command_crc', eq(last(c), START));
        await s.writeCommand(0x0104);
        checkTrue('write_command_no_data', eq(last(c), [0x01, 0x04]));
        checkTrue('write_command_odd', await rejects(() => s.writeCommand(0x0010, [0x03]), RangeError));
        checkTrue('write_command_range', await rejects(() => s.writeCommand(-1), RangeError));
    }

    console.log(`===DONE: ${passed} passed, ${failed} failed===`);
    process.exit(failed === 0 ? 0 : 1);
})();
