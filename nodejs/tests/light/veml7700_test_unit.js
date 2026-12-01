'use strict';
// Unit test for the VEML7700. The chip addresses 16-bit registers by command
// code (low byte first), so WordMock keeps one word per command on top of
// I2CConnectionMock (which still logs every transfer).
const { I2CConnectionMock } = require('../../packages/periph/src/connection/i2c_mock');
const { VEML7700Minimal, VEML7700Full, resolutionFor } = require('../../packages/periph/src/chips/light/veml7700');

VEML7700Minimal.waitFactor = 0;   // skip the waits

let passed = 0;
let failed = 0;

function checkTrue(label, condition) {
    if (condition) { console.log('PASS', label); passed++; }
    else { console.log('FAIL', label); failed++; }
}

const near = (a, b, eps = 1e-6) => Math.abs(a - b) <= eps;

class WordMock extends I2CConnectionMock {
    constructor(words = {}) {
        super();
        this.words = new Map([[0x00, 0x0001], [0x07, 0xC481], ...Object.entries(words).map(([k, v]) => [Number(k), v])]);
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

// Returns an ALS count proportional to gain × integration time.
class LightMock extends WordMock {
    constructor(lux) { super(); this.lux = lux; }
    async readReg(reg, length) {
        if (reg === 0x04) {
            const conf = this.word(0x00);
            const gain = { 0: 1, 1: 2, 2: 0.125, 3: 0.25 }[(conf >> 11) & 3];
            const it = { 12: 25, 8: 50, 0: 100, 1: 200, 2: 400, 3: 800 }[(conf >> 6) & 15];
            this.words.set(0x04, Math.min(65535, Math.floor(this.lux / resolutionFor(gain, it))));
        }
        return super.readReg(reg, length);
    }
}

async function fresh(words = {}, Cls = VEML7700Full) {
    const conn = new WordMock(words);
    const chip = new Cls(conn);
    await chip.init();
    return { conn, chip };
}

async function throws(fn) {
    try { await fn(); return false; } catch (e) { return true; }
}

async function lightChip(lux) {
    const chip = new VEML7700Full(new LightMock(lux));
    await chip.init();
    return chip;
}

(async () => {
    // --- init
    let { conn, chip } = await fresh({ 0x03: 0x0007 }, VEML7700Minimal);
    checkTrue('init_conf_powered_on', conn.word(0x00) === 0x0000);
    checkTrue('init_power_saving_off', conn.word(0x03) === 0x0000);
    checkTrue('init_id_mismatch', await throws(() => new VEML7700Minimal(new WordMock({ 0x07: 0x0026 })).init()));
    ({ conn } = await fresh({ 0x07: 0xD481 }, VEML7700Minimal));
    checkTrue('init_id_option_0x90', conn.word(0x00) === 0x0000);

    // --- readLux and the resolution table
    ({ chip } = await fresh({ 0x04: 1000 }, VEML7700Minimal));
    checkTrue('read_lux_default', near(await chip.readLux(), 67.2));
    checkTrue('res_x2_800', near(resolutionFor(2, 800), 0.0042));
    checkTrue('res_x2_100', near(resolutionFor(2, 100), 0.0336));
    checkTrue('res_x1_100', near(resolutionFor(1, 100), 0.0672));
    checkTrue('res_x1_8_25', near(resolutionFor(0.125, 25), 2.1504));

    // --- raw channels
    ({ conn, chip } = await fresh({ 0x04: 0xABCD, 0x05: 0x1357 }));
    checkTrue('read_raw', (await chip.readRaw()) === 0xABCD);
    checkTrue('read_white', (await chip.readWhite()) === 0x1357);
    checkTrue('read_id', (await chip.readId()) === 0xC481);

    // --- gain and integration time
    ({ conn, chip } = await fresh({ 0x04: 1000 }));
    await chip.setPersistence(8);
    await chip.enableThresholdFlags(true);
    for (const [gain, code] of [[2, 0b01], [0.125, 0b10], [0.25, 0b11], [1, 0b00]]) {
        await chip.setGain(gain);
        checkTrue(`gain_${gain}`, conn.word(0x00) === ((code << 11) | 0x0032) && chip.getGain() === gain);
    }
    for (const [ms, code] of [[25, 0b1100], [50, 0b1000], [200, 0b0001], [400, 0b0010], [800, 0b0011], [100, 0b0000]]) {
        await chip.setIntegrationTime(ms);
        checkTrue(`it_${ms}`, conn.word(0x00) === ((code << 6) | 0x0032) && chip.getIntegrationTime() === ms);
    }
    await chip.setGain(2);
    await chip.setIntegrationTime(800);
    checkTrue('gain_it_combined', conn.word(0x00) === 0x08F2);
    checkTrue('resolution_tracks', near(chip.resolution(), 0.0042));
    checkTrue('read_lux_tracks', near(await chip.readLux(), 4.2));
    checkTrue('gain_invalid', await throws(() => chip.setGain(4)));
    checkTrue('it_invalid', await throws(() => chip.setIntegrationTime(150)));
    checkTrue('invalid_kept', conn.word(0x00) === 0x08F2);

    // --- persistence, flags, power
    ({ conn, chip } = await fresh());
    await chip.setGain(0.25);
    for (const [count, code] of [[2, 1], [4, 2], [8, 3], [1, 0]]) {
        await chip.setPersistence(count);
        checkTrue(`pers_${count}`, conn.word(0x00) === (0x1800 | (code << 4)));
    }
    checkTrue('pers_invalid', await throws(() => chip.setPersistence(3)));
    await chip.enableThresholdFlags(true);
    checkTrue('int_en_on', conn.word(0x00) === 0x1802);
    await chip.shutdown();
    checkTrue('shutdown', conn.word(0x00) === 0x1803);
    await chip.wake();
    checkTrue('wake', conn.word(0x00) === 0x1802);
    await chip.enableThresholdFlags(false);
    checkTrue('int_en_off', conn.word(0x00) === 0x1800);
    for (const mode of [1, 2, 3, 4]) {
        await chip.setPowerSaving(mode);
        checkTrue(`psm_${mode}`, conn.word(0x03) === (((mode - 1) << 1) | 1));
    }
    await chip.setPowerSaving(3, false);
    checkTrue('psm_disabled', conn.word(0x03) === 0x0004);
    checkTrue('psm_invalid_0', await throws(() => chip.setPowerSaving(0)));
    checkTrue('psm_invalid_5', await throws(() => chip.setPowerSaving(5)));

    // --- thresholds and flags
    await chip.setThresholds(0x0102, 0xFEDC);
    checkTrue('thresholds_regs', conn.word(0x02) === 0x0102 && conn.word(0x01) === 0xFEDC);
    const t = await chip.getThresholds();
    checkTrue('get_thresholds', t.low === 0x0102 && t.high === 0xFEDC);
    checkTrue('thresholds_invalid', await throws(() => chip.setThresholds(-1, 10)));
    checkTrue('thresholds_invalid_high', await throws(() => chip.setThresholds(0, 0x10000)));
    conn.words.set(0x06, 0xFFFF);
    checkTrue('flags_masked', (await chip.readInterruptFlags()) === 0xC000);
    conn.words.set(0x06, VEML7700Full.FLAG_HIGH);
    checkTrue('flag_high', (await chip.readInterruptFlags()) === 0x4000);

    // --- auto range
    chip = await lightChip(1000);
    checkTrue('auto_in_window_kept', near(await chip.autoRange(), 1000, 0.1)
        && chip.getGain() === 1 && chip.getIntegrationTime() === 100);
    chip = await lightChip(10);
    let lux = await chip.autoRange();
    checkTrue('auto_dark_steps_up', chip.getGain() === 2 && chip.getIntegrationTime() === 400 && near(lux, 10, 0.01));
    chip = await lightChip(30000);
    lux = await chip.autoRange();
    checkTrue('auto_bright_steps_down', chip.getGain() === 0.25 && chip.getIntegrationTime() === 25 && near(lux, 30000, 2));
    chip = await lightChip(0);
    await chip.autoRange();
    checkTrue('auto_dark_limit', chip.getGain() === 2 && chip.getIntegrationTime() === 800);
    chip = await lightChip(500000);
    await chip.autoRange();
    checkTrue('auto_bright_limit', chip.getGain() === 0.125 && chip.getIntegrationTime() === 25);

    console.log(`===DONE: ${passed} passed, ${failed} failed===`);
    process.exit(failed === 0 ? 0 : 1);
})().catch((e) => {
    console.log('FAIL exception', e.message);
    console.log(`===DONE: ${passed} passed, ${failed + 1} failed===`);
    process.exit(1);
});
