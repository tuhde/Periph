'use strict';
// Unit test for the VCNL4200. The chip addresses 16-bit registers by command
// code (low byte first), so WordMock keeps one word per command on top of
// I2CConnectionMock (which still logs every transfer); INT_FLAG clears on read.
const { I2CConnectionMock } = require('../../packages/periph/src/connection/i2c_mock');
const { VCNL4200Minimal, VCNL4200Full, alsSensitivity, alsMaxRange } = require('../../packages/periph/src/chips/light/vcnl4200');

VCNL4200Minimal.waitFactor = 0;   // skip the waits
const M = VCNL4200Minimal;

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
        this.words = new Map([[0x0E, 0x1058], ...Object.entries(words).map(([k, v]) => [Number(k), v])]);
    }
    word(cmd) { return this.words.get(cmd) ?? 0; }
    async readReg(reg, length) {
        await super.readReg(reg, length);
        const w = this.word(reg);
        if (reg === 0x0D) this.words.set(reg, 0);
        return Buffer.from([w & 0xFF, (w >> 8) & 0xFF]).subarray(0, length);
    }
    async writeReg(reg, data) {
        await super.writeReg(reg, data);
        this.words.set(reg, data[0] | (data[1] << 8));
    }
}

async function fresh(words = {}) {
    const conn = new WordMock(words);
    const chip = new VCNL4200Full(conn);
    await chip.init();
    return { conn, chip };
}

async function throws(fn) {
    try { await fn(); return false; } catch (e) { return true; }
}

(async () => {
    // init
    {
        const { conn } = await fresh();
        checkTrue('init_reads_id', conn.writes[0].equals(Buffer.from([0x0E])));
        checkTrue('init_words', conn.word(0x00) === 0x0100 && conn.word(0x03) === 0x0800 && conn.word(0x04) === 0x0000);
        checkTrue('init_low_byte_first', conn.writes[2].equals(Buffer.from([0x03, 0x00, 0x08])));
        checkTrue('init_reserved_byte', conn.writes[1].equals(Buffer.from([0x00, 0x00, 0x01])));
        checkTrue('init_bad_id', await throws(() => new VCNL4200Minimal(new WordMock({ 0x0E: 0x0186 })).init()));
        checkTrue('init_accepts_version_code', !(await throws(() => new VCNL4200Minimal(new WordMock({ 0x0E: 0x1358 })).init())));
    }

    // data
    {
        const { chip } = await fresh({ 0x08: 0x1234, 0x09: 1000, 0x0A: 777 });
        checkTrue('read_proximity', (await chip.readProximity()) === 0x1234);
        checkTrue('read_lux_default', near(await chip.readLux(), 24));
        checkTrue('read_als', (await chip.readAls()) === 1000);
        checkTrue('read_white', (await chip.readWhite()) === 777);
        checkTrue('als_sensitivity', alsSensitivity(400) === 0.003);
        checkTrue('als_max_range', alsMaxRange(400) === 197 && alsMaxRange(50) === 1573);
        checkTrue('als_sensitivity_invalid', await throws(async () => alsSensitivity(80)));
    }

    // ALS_CONF fields
    {
        const { conn, chip } = await fresh();
        conn.words.set(0x00, 0x012E);
        await chip.setAlsIntegrationTime(200);
        checkTrue('als_it_field', conn.word(0x00) === 0x01AE);
        checkTrue('als_it_read_back', (await chip.getAlsIntegrationTime()) === 200);
        conn.words.set(0x09, 4000);
        checkTrue('read_lux_200ms', near(await chip.readLux(), 24));
        await chip.setAlsPersistence(2);
        checkTrue('als_pers_field', conn.word(0x00) === 0x01A6);
        await chip.alsDisable();
        checkTrue('als_disable', conn.word(0x00) === 0x01A7);
        await chip.alsEnable();
        checkTrue('als_enable', conn.word(0x00) === 0x01A6);
        await chip.setAlsInterruptChannel(false);
        checkTrue('als_int_channel_als', conn.word(0x00) === 0x0186);
        await chip.setAlsInterruptChannel(true);
        checkTrue('als_int_channel_white', conn.word(0x00) === 0x01A6);
        checkTrue('als_it_invalid', await throws(() => chip.setAlsIntegrationTime(80)));
        checkTrue('als_pers_invalid', await throws(() => chip.setAlsPersistence(3)));
        conn.words.set(0x00, 0x01C0);
        checkTrue('get_als_it_400', (await chip.getAlsIntegrationTime()) === 400);
        await chip.setAlsThresholds(100, 50000);
        checkTrue('als_thresholds_regs', conn.word(0x02) === 100 && conn.word(0x01) === 50000);
        const t = await chip.getAlsThresholds();
        checkTrue('get_als_thresholds', t.low === 100 && t.high === 50000);
        checkTrue('als_thresholds_range', await throws(() => chip.setAlsThresholds(0, 65536)));
    }

    // PS_CONF1/2 fields
    {
        const { conn, chip } = await fresh();
        conn.words.set(0x03, 0x0B3A);
        await chip.setPsDuty(160);
        checkTrue('ps_duty_160', conn.word(0x03) === 0x0B3A);
        await chip.setPsDuty(1280);
        checkTrue('ps_duty_1280', conn.word(0x03) === 0x0BFA);
        await chip.setPsIntegrationTime(1.5);
        checkTrue('ps_it_field', conn.word(0x03) === 0x0BF2);
        await chip.setPsIntegrationTime(9);
        checkTrue('ps_it_9t', conn.word(0x03) === 0x0BFA);
        await chip.setPsPersistence(2);
        checkTrue('ps_pers_field', conn.word(0x03) === 0x0BDA);
        await chip.setPsResolution(12);
        checkTrue('ps_resolution_12', conn.word(0x03) === 0x03DA);
        await chip.setPsResolution(16);
        checkTrue('ps_resolution_16', conn.word(0x03) === 0x0BDA);
        await chip.psDisable();
        checkTrue('ps_disable', conn.word(0x03) === 0x0BDB);
        await chip.psEnable();
        checkTrue('ps_enable', conn.word(0x03) === 0x0BDA);
        checkTrue('ps_invalid_args', await throws(() => chip.setPsDuty(40)) && await throws(() => chip.setPsIntegrationTime(2.5))
            && await throws(() => chip.setPsPersistence(5)) && await throws(() => chip.setPsResolution(14)));
    }

    // PS_CONF3 / PS_MS fields
    {
        const { conn, chip } = await fresh();
        conn.words.set(0x04, 0x1F1B);
        await chip.setPsMultiPulse(8);
        checkTrue('ps_mps_field', conn.word(0x04) === 0x1F7B);
        await chip.setLedCurrent(75);
        checkTrue('led_current_field', conn.word(0x04) === 0x197B);
        await chip.setPsSunlight(false);
        checkTrue('sunlight_off', conn.word(0x04) === 0x0178);
        await chip.setPsSunlight(true, true, true, true);
        checkTrue('sunlight_all', conn.word(0x04) === 0x197B);
        await chip.setPsSunlight(true, false, false, true);
        checkTrue('sunlight_cancel_ff', conn.word(0x04) === 0x0979);
        await chip.setPsSmartPersistence(false);
        checkTrue('smart_pers_off', conn.word(0x04) === 0x0969);
        await chip.setPsActiveForce(false);
        checkTrue('active_force_off', conn.word(0x04) === 0x0961);
        await chip.setPsLogicOutput(true);
        checkTrue('logic_output_on', conn.word(0x04) === 0x2961);
        await chip.setPsLogicOutput(false);
        checkTrue('logic_output_off', conn.word(0x04) === 0x0961);
        checkTrue('conf3_invalid_args', await throws(() => chip.setPsMultiPulse(3)) && await throws(() => chip.setLedCurrent(60)));
    }

    // active force trigger
    {
        const { conn, chip } = await fresh({ 0x08: 4321 });
        await chip.setPsActiveForce(true);
        const value = await chip.triggerPs();
        checkTrue('trigger_writes_trig', conn.word(0x04) === 0x000C);
        checkTrue('trigger_returns_data', value === 4321);
    }

    // PS thresholds and cancellation
    {
        const { conn, chip } = await fresh();
        await chip.setPsThresholds(300, 60000);
        checkTrue('ps_thresholds_regs', conn.word(0x06) === 300 && conn.word(0x07) === 60000);
        const t = await chip.getPsThresholds();
        checkTrue('get_ps_thresholds', t.low === 300 && t.high === 60000);
        await chip.setPsResolution(12);
        checkTrue('ps_thresholds_12bit_limit', await throws(() => chip.setPsThresholds(0, 4096)));
        await chip.setPsThresholds(0, 4095);
        checkTrue('ps_thresholds_12bit_max', conn.word(0x07) === 4095);
        await chip.setPsCancellation(0xABCD);
        checkTrue('ps_cancellation', conn.writes[conn.writes.length - 1].equals(Buffer.from([0x05, 0xCD, 0xAB])));
        checkTrue('ps_cancellation_range', await throws(() => chip.setPsCancellation(-1)));
    }

    // identity and status
    {
        const { chip } = await fresh({ 0x0D: 0xF300 });
        checkTrue('device_id', (await chip.deviceId()) === 0x1058);
        checkTrue('status_high_byte', (await chip.status()) === 0xF3);
        checkTrue('status_clears', (await chip.status()) === 0);
        checkTrue('flag_constants', M.FLAG_PS_SATURATED === 0x80 && M.FLAG_SUNLIGHT_PROTECT === 0x40);
    }

    // interrupt enable / disable
    {
        const { conn, chip } = await fresh();
        conn.words.set(0x00, 0x0140);
        conn.words.set(0x03, 0x0800);
        await chip.enableInterrupt(M.SOURCE_ALS_HIGH);
        checkTrue('enable_als', conn.word(0x00) === 0x0142);
        await chip.enableInterrupt(M.SOURCE_PS_CLOSE);
        checkTrue('enable_ps_close', conn.word(0x03) === 0x0900);
        await chip.enableInterrupt(M.SOURCE_PS_AWAY);
        checkTrue('enable_ps_away', conn.word(0x03) === 0x0B00);
        await chip.disableInterrupt(M.SOURCE_PS_CLOSE);
        checkTrue('disable_ps_close', conn.word(0x03) === 0x0A00);
        await chip.disableInterrupt(M.SOURCE_ALS_LOW | M.SOURCE_PS_AWAY);
        checkTrue('disable_als_and_away', conn.word(0x00) === 0x0140 && conn.word(0x03) === 0x0800);
        checkTrue('enable_invalid_source', await throws(() => chip.enableInterrupt(0x04)));
        checkTrue('enable_zero_source', await throws(() => chip.enableInterrupt(0)));
        await chip.setPsLogicOutput(true);
        checkTrue('als_refused_in_logic_mode', await throws(() => chip.enableInterrupt(M.SOURCE_ALS_LOW)));
        await chip.enableInterrupt(M.SOURCE_PS_CLOSE);
        checkTrue('ps_allowed_in_logic_mode', (conn.word(0x03) & 0x0100) === 0x0100);
    }

    // poll and callback delivery
    {
        const { conn, chip } = await fresh({ 0x0D: 0x0200 });
        checkTrue('poll_interrupt', (await chip.pollInterrupt()) === 0x02);
        checkTrue('poll_interrupt_none', (await chip.pollInterrupt()) === 0);
        const pin = { handler: null, async onEdge(h) { this.handler = h; }, async offEdge() { this.handler = null; } };
        const events = [];
        await chip.onInterrupt((f) => events.push(f), { intPin: pin });
        conn.words.set(0x0D, 0x1100);
        await chip._service();
        checkTrue('callback_flags', events.length === 1 && events[0] === 0x11);
        await chip._service();
        checkTrue('callback_skips_empty', events.length === 1);
        await chip.offInterrupt();
        checkTrue('off_interrupt', pin.handler === null);
    }

    console.log(`===DONE: ${passed} passed, ${failed} failed===`);
    process.exit(failed === 0 ? 0 : 1);
})();
