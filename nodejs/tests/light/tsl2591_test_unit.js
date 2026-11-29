'use strict';
const { I2CConnectionMock } = require('../../packages/periph/src/connection/i2c_mock');
const { TSL2591Minimal, TSL2591Full, calculateLux, saturationCount } = require('../../packages/periph/src/chips/light/tsl2591');

TSL2591Minimal.waitFactor = 0;   // skip the waits

let passed = 0;
let failed = 0;

function checkTrue(label, condition) {
    if (condition) { console.log('PASS', label); passed++; }
    else { console.log('FAIL', label); failed++; }
}

const near = (a, b, rel = 1e-9) => Math.abs(a - b) <= rel * Math.max(1, Math.abs(b));
const hex = (b) => Buffer.from(b).toString('hex');
const wrote = (conn, bytes) => conn.writes.some((w) => w.equals(Buffer.from(bytes)));
const regWrites = (conn) => conn.writes.filter((w) => w.length > 1).map(hex);
const last = (conn) => regWrites(conn).slice(-1)[0];
const setCounts = (conn, ch0, ch1) => conn.setRegister(0xB4, [ch0 & 0xFF, ch0 >> 8, ch1 & 0xFF, ch1 >> 8]);
const refLux = (ch0, ch1, again, ms) => (ch0 - ch1) * (1 - ch1 / ch0) / (ms * again / 408);

async function fresh(ch0 = 0, ch1 = 0, status = 0x01) {
    const conn = new I2CConnectionMock();
    conn.setRegister(0xB2, [0x50, status]);
    setCounts(conn, ch0, ch1);
    const chip = new TSL2591Full(conn);
    await chip.init();
    return { conn, chip };
}

async function throws(fn) {
    try { await fn(); return false; } catch (e) { return true; }
}

// Counts follow the CONFIG register gain: the light level is fixed.
class LightMock extends I2CConnectionMock {
    constructor(base) { super(); this.base = base; this.setRegister(0xB2, [0x50, 0x01]); }

    async writeRead(data, n) {
        if (data[0] === 0xB4) {
            const f = [1, 25, 428, 9876][((this.registers.get(0xA1) ?? 0) >> 4) & 0x03];
            setCounts(this, Math.min(65535, Math.floor(this.base * f)), Math.min(65535, Math.floor(this.base * f * 0.2)));
        }
        return super.writeRead(data, n);
    }
}

(async () => {
    // init
    let { conn, chip } = await fresh();
    checkTrue('init_reads_id', wrote(conn, [0xB2]));
    checkTrue('init_sequence', JSON.stringify(regWrites(conn)) === JSON.stringify(['a110', 'a003']));
    checkTrue('init_polls_status', wrote(conn, [0xB3]));
    checkTrue('init_defaults', chip.getGain() === TSL2591Minimal.GAIN_MEDIUM && chip.getIntegrationTime() === 0);
    checkTrue('constructor_no_bus_traffic', (new TSL2591Minimal(new I2CConnectionMock()))._conn.writes.length === 0);
    {
        const c = new I2CConnectionMock();
        c.setRegister(0xB2, [0x00, 0x01]);
        checkTrue('init_raises_on_bad_id', await throws(() => new TSL2591Minimal(c).init()));
        const d = new I2CConnectionMock();
        d.setRegister(0xB2, [0x50, 0x00]);
        checkTrue('init_raises_on_avalid_timeout', await throws(() => new TSL2591Minimal(d).init()));
    }

    // read and the lux formula
    ({ conn, chip } = await fresh(1000, 200));
    const lux = await chip.read();
    checkTrue('read_lux_formula', near(lux, refLux(1000, 200, 25, 100)));
    checkTrue('read_lux_value', Math.abs(lux - 104.448) < 0.001);
    checkTrue('read_block_command', wrote(conn, [0xB4]));
    checkTrue('read_lux_alias', near(await chip.readLux(), lux));
    const raw = await chip.readRaw();
    checkTrue('read_raw', raw.ch0 === 1000 && raw.ch1 === 200);
    setCounts(conn, 0, 0);
    checkTrue('read_zero_ch0', (await chip.read()) === 0);
    setCounts(conn, 36863, 100);
    checkTrue('read_saturated_100ms', await throws(() => chip.read()));
    setCounts(conn, 1000, 36863);
    checkTrue('read_saturated_ch1', await throws(() => chip.read()));
    setCounts(conn, 40000, 100);
    await chip.setIntegrationTime(TSL2591Minimal.ATIME_200MS);
    checkTrue('read_not_saturated_200ms', (await chip.read()) > 0);
    setCounts(conn, 65535, 100);
    await chip.setIntegrationTime(TSL2591Minimal.ATIME_600MS);
    checkTrue('read_saturated_600ms', await throws(() => chip.read()));
    checkTrue('saturation_count', saturationCount(0) === 36863 && saturationCount(1) === 65535 && saturationCount(5) === 65535);

    let ok = true;
    for (const [g, f] of [[0x00, 1], [0x10, 25], [0x20, 428], [0x30, 9876]]) {
        for (let a = 0; a < 6; a++) {
            if (!near(calculateLux(5000, 1200, g, a), refLux(5000, 1200, f, (a + 1) * 100))) ok = false;
        }
    }
    checkTrue('calculate_lux_all_settings', ok);
    checkTrue('lux_from_raw', near(chip.luxFromRaw(1000, 200, TSL2591Minimal.GAIN_MEDIUM, 0), 104.448, 1e-6));
    checkTrue('calculate_lux_bad_gain', await throws(() => calculateLux(1, 0, 0x40, 0)));
    checkTrue('calculate_lux_bad_atime', await throws(() => calculateLux(1, 0, 0, 6)));

    // gain / integration time
    ({ conn, chip } = await fresh());
    conn.writes.length = 0;
    await chip.setGain(TSL2591Minimal.GAIN_HIGH);
    checkTrue('set_gain_writes', JSON.stringify(regWrites(conn)) === JSON.stringify(['a120', 'a001', 'a003']));
    checkTrue('get_gain', chip.getGain() === TSL2591Minimal.GAIN_HIGH);
    checkTrue('set_gain_invalid', await throws(() => chip.setGain(0x15)));
    conn.writes.length = 0;
    await chip.setIntegrationTime(TSL2591Minimal.ATIME_300MS);
    checkTrue('set_integration_time_writes', regWrites(conn)[0] === 'a122');
    checkTrue('get_integration_time', chip.getIntegrationTime() === 2);
    checkTrue('integration_time_s', near(chip.integrationTime(), 0.3));
    checkTrue('set_integration_time_invalid', await throws(() => chip.setIntegrationTime(6)));
    await chip.disable();
    conn.writes.length = 0;
    await chip.setGain(TSL2591Minimal.GAIN_LOW);
    checkTrue('set_gain_disabled_no_restart', JSON.stringify(regWrites(conn)) === JSON.stringify(['a102']));

    // auto-gain
    for (const [base, lo, hi, expected, label] of [
        [0.5, 100, 30000, 0x20, 'auto_gain_dim'], [2000, 100, 30000, 0x00, 'auto_gain_bright'],
        [100, 100, 30000, 0x10, 'auto_gain_stays'], [0.001, 100, 30000, 0x30, 'auto_gain_darkness'],
        [1e6, 100, 30000, 0x00, 'auto_gain_saturated_low'], [10, 10, 100, 0x00, 'auto_gain_custom_limits']]) {
        const c = new TSL2591Full(new LightMock(base));
        await c.init();
        checkTrue(label, (await c.autoGain(lo, hi)) === expected);
    }

    // power, status, thresholds, persistence, SAI
    ({ conn, chip } = await fresh());
    conn.writes.length = 0;
    await chip.disable();
    await chip.enable();
    checkTrue('disable_enable', JSON.stringify(regWrites(conn)) === JSON.stringify(['a000', 'a003']));
    checkTrue('data_valid', await chip.dataValid());
    conn.setRegister(0xB3, [0x00]);
    checkTrue('data_invalid', !(await chip.dataValid()));
    conn.setRegister(0xB3, [0x31]);
    let st = await chip.status();
    checkTrue('status_decoded', st.avalid && st.aint && st.npintr);
    conn.setRegister(0xB3, [0x10]);
    st = await chip.status();
    checkTrue('status_aint_only', !st.avalid && st.aint && !st.npintr);
    checkTrue('device_id', (await chip.deviceId()) === 0x50);

    await chip.setThresholds(0x1234, 0xABCD);
    checkTrue('thresholds_persist', last(conn) === 'a43412cdab');
    await chip.setThresholds(100, 200, true);
    checkTrue('thresholds_no_persist', last(conn) === 'a86400c800');
    checkTrue('thresholds_invalid', await throws(() => chip.setThresholds(-1, 10)));
    checkTrue('thresholds_too_high', await throws(() => chip.setThresholds(0, 0x10000)));
    await chip.setPersistence(3);
    checkTrue('persistence_3', last(conn) === 'ac03');
    await chip.setPersistence(60);
    checkTrue('persistence_60', last(conn) === 'ac0f');
    await chip.setPersistence(4);
    checkTrue('persistence_nearest_tie_down', last(conn) === 'ac03');
    await chip.setPersistence(12);
    checkTrue('persistence_nearest', last(conn) === 'ac05');
    checkTrue('persistence_invalid', await throws(() => chip.setPersistence(61)));
    await chip.setSleepAfterInterrupt(true);
    checkTrue('sai_on', last(conn) === 'a043');
    await chip.setSleepAfterInterrupt(false);
    checkTrue('sai_off', last(conn) === 'a003');

    // interrupts
    await chip.enableInterrupt(TSL2591Minimal.SOURCE_ALS);
    checkTrue('enable_interrupt_als', last(conn) === 'a013');
    await chip.enableInterrupt(TSL2591Minimal.SOURCE_NO_PERSIST);
    checkTrue('enable_interrupt_np', last(conn) === 'a093');
    await chip.disable();
    checkTrue('disable_keeps_int_enables', last(conn) === 'a090');
    await chip.enable();
    await chip.disableInterrupt(TSL2591Minimal.SOURCE_ALS | TSL2591Minimal.SOURCE_NO_PERSIST);
    checkTrue('disable_interrupt_both', last(conn) === 'a003');
    conn.writes.length = 0;
    await chip.forceInterrupt();
    await chip.clearInterrupt();
    await chip.clearInterrupt({ noPersist: true });
    await chip.clearInterrupt({ both: true });
    checkTrue('special_functions', JSON.stringify(conn.writes.map(hex)) === JSON.stringify(['e4', 'e6', 'ea', 'e7']));
    for (const [status, expected, clear] of [[0x01, 0, null], [0x11, 0x10, 'e6'], [0x21, 0x20, 'ea'], [0x31, 0x30, 'e7']]) {
        conn.setRegister(0xB3, [status]);
        conn.writes.length = 0;
        const r = await chip.pollInterrupt();
        const single = conn.writes.filter((w) => w.length === 1 && w[0] >= 0xE0).map(hex);
        checkTrue(`poll_interrupt_0x${status.toString(16)}`, r === expected && JSON.stringify(single) === JSON.stringify(clear ? [clear] : []));
    }
    {
        const pin = { handler: null, async onEdge(h) { this.handler = h; }, async offEdge() { this.handler = null; } };
        const seen = [];
        await chip.onInterrupt((s) => seen.push(s), { intPin: pin });
        conn.setRegister(0xB3, [0x11]);
        await pin.handler();
        await new Promise((r) => setImmediate(r));
        checkTrue('on_interrupt_callback', JSON.stringify(seen) === JSON.stringify([0x10]));
        conn.setRegister(0xB3, [0x01]);
        await pin.handler();
        await new Promise((r) => setImmediate(r));
        checkTrue('on_interrupt_no_spurious', seen.length === 1);
        await chip.offInterrupt();
        checkTrue('off_interrupt', pin.handler === null);
    }

    // reset
    ({ conn, chip } = await fresh());
    await chip.setGain(TSL2591Minimal.GAIN_MAX);
    await chip.enableInterrupt(TSL2591Minimal.SOURCE_ALS);
    conn.writes.length = 0;
    conn.failNextWrites(1);
    await chip.reset();
    checkTrue('reset_sequence', JSON.stringify(regWrites(conn)) === JSON.stringify(['a180', 'a110', 'a003']));
    checkTrue('reset_defaults', chip.getGain() === TSL2591Minimal.GAIN_MEDIUM && chip.getIntegrationTime() === 0);

    console.log(`===DONE: ${passed} passed, ${failed} failed===`);
    process.exit(failed === 0 ? 0 : 1);
})();
