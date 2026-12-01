'use strict';
// Unit test for the VEML6075. The chip addresses 16-bit registers by command
// code (low byte first), so WordMock keeps one word per command on top of
// I2CConnectionMock (which still logs every transfer).
const { I2CConnectionMock } = require('../../packages/periph/src/connection/i2c_mock');
const { VEML6075Minimal, VEML6075Full } = require('../../packages/periph/src/chips/light/veml6075');

VEML6075Minimal.waitFactor = 0;   // skip the waits

let passed = 0;
let failed = 0;

function checkTrue(label, condition) {
    if (condition) { console.log('PASS', label); passed++; }
    else { console.log('FAIL', label); failed++; }
}

const near = (a, b) => Math.abs(a - b) <= 1e-9 * Math.max(1, Math.abs(b));

class WordMock extends I2CConnectionMock {
    constructor(words = {}) {
        super();
        this.words = new Map([[0x0C, 0x0026], ...Object.entries(words).map(([k, v]) => [Number(k), v])]);
    }
    word(cmd) { return this.words.get(cmd) ?? 0; }
    async readReg(reg, length) {
        await super.readReg(reg, length);
        const w = this.word(reg);
        return Buffer.from([w & 0xFF, (w >> 8) & 0xFF]).subarray(0, length);
    }
    async writeReg(reg, data) {
        await super.writeReg(reg, data);
        this.words.set(reg, data[0] | (data[1] << 8));
    }
}

async function fresh(words = {}, Cls = VEML6075Full) {
    const conn = new WordMock(words);
    const chip = new Cls(conn);
    await chip.init();
    return { conn, chip };
}

async function throws(fn) {
    try { await fn(); return false; } catch (e) { return true; }
}

const DATA = { 0x07: 1000, 0x09: 800, 0x0A: 100, 0x0B: 50 };

(async () => {
    // --- init
    let { conn, chip } = await fresh({}, VEML6075Minimal);
    checkTrue('init_writes_conf', conn.word(0x00) === 0x0010);
    checkTrue('init_id_mismatch', await throws(() => new VEML6075Minimal(new WordMock({ 0x0C: 0x0086 })).init()));
    ({ conn, chip } = await fresh({ 0x0C: 0x1026 }, VEML6075Minimal));
    checkTrue('init_id_masked', conn.word(0x00) === 0x0010);

    // --- read and UV index
    ({ conn, chip } = await fresh(DATA));
    const uvaComp = 1000 - 2.22 * 100 - 1.33 * 50;
    const uvbComp = 800 - 2.95 * 100 - 1.74 * 50;
    const expected = (uvaComp * 0.001461 + uvbComp * 0.002591) / 2;
    const r = await chip.read();
    checkTrue('read_uva', r.uva === 1000);
    checkTrue('read_uvb', r.uvb === 800);
    checkTrue('read_uv_index', near(r.uvIndex, expected));
    checkTrue('read_uv_index_method', near(await chip.readUvIndex(), expected));
    checkTrue('read_uva_method', (await chip.readUva()) === 1000);
    checkTrue('read_uvb_method', (await chip.readUvb()) === 800);
    const comp = await chip.readComp();
    checkTrue('read_comp', comp.uvcomp1 === 100 && comp.uvcomp2 === 50);
    const all = await chip.readAll();
    checkTrue('read_all', all.uva === 1000 && all.uvb === 800 && all.uvcomp1 === 100 && all.uvcomp2 === 50);
    conn.words.set(0x07, 0x1234);
    checkTrue('read_low_byte_first', (await chip.readUva()) === 0x1234);
    conn.words.set(0x07, 1000);

    await chip.setIntegrationTime(200);
    checkTrue('uv_index_scaled_by_it', near(await chip.readUvIndex(), expected / 2));
    await chip.setIntegrationTime(100);
    chip.setCompensationCoefficients(1.0, 2.0, 3.0, 4.0, 0.01, 0.02);
    const custom = ((1000 - 100 - 100) * 0.01 + (800 - 300 - 200) * 0.02) / 2;
    checkTrue('custom_coefficients', near(await chip.readUvIndex(), custom));

    // --- irradiance
    ({ conn, chip } = await fresh({ 0x07: 930, 0x09: 2100 }));
    checkTrue('uva_irradiance_100ms', near(await chip.readUvaIrradiance(), 930 / (0.93 * 2) * 0.01));
    checkTrue('uvb_irradiance_100ms', near(await chip.readUvbIrradiance(), 2100 / (2.1 * 2) * 0.01));
    await chip.setIntegrationTime(50);
    checkTrue('uva_irradiance_50ms', near(await chip.readUvaIrradiance(), 10.0));

    // --- UV_CONF fields
    ({ conn, chip } = await fresh());
    conn.words.set(0x00, 0x0B);
    await chip.setIntegrationTime(800);
    checkTrue('it_800_keeps_neighbours', conn.word(0x00) === 0x4B);
    checkTrue('get_it_800', (await chip.getIntegrationTime()) === 800);
    await chip.setIntegrationTime(50);
    checkTrue('it_50', conn.word(0x00) === 0x0B);
    checkTrue('it_invalid', await throws(() => chip.setIntegrationTime(150)));
    conn.words.set(0x00, 0x50);
    checkTrue('get_it_reserved', await throws(() => chip.getIntegrationTime()));

    conn.words.set(0x00, 0x33);
    await chip.setHighDynamic(true);
    checkTrue('hd_on', conn.word(0x00) === 0x3B);
    await chip.setHighDynamic(false);
    checkTrue('hd_off', conn.word(0x00) === 0x33);
    await chip.powerOn();
    checkTrue('power_on', conn.word(0x00) === 0x32);
    await chip.shutdown();
    checkTrue('shutdown', conn.word(0x00) === 0x33);
    await chip.setActiveForce(false);
    checkTrue('af_off', conn.word(0x00) === 0x31);
    await chip.setActiveForce(true);
    checkTrue('af_on', conn.word(0x00) === 0x33);

    conn.words.set(0x00, 0xFF84);
    await chip.setHighDynamic(true);
    checkTrue('reserved_and_trig_cleared', conn.word(0x00) === 0x08);

    // --- active force trigger
    ({ conn, chip } = await fresh(DATA));
    await chip.setActiveForce(true);
    const t = await chip.trigger();
    checkTrue('trigger_returns', t.uva === 1000 && t.uvb === 800 && t.uvcomp1 === 100 && t.uvcomp2 === 50);
    checkTrue('trigger_write', conn.word(0x00) === 0x16);

    // --- device ID
    ({ conn, chip } = await fresh({ 0x0C: 0x1026 }));
    checkTrue('device_id', (await chip.deviceId()) === 0x1026);

    console.log(`===DONE: ${passed} passed, ${failed} failed===`);
    process.exit(failed === 0 ? 0 : 1);
})();
