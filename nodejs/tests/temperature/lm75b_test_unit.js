'use strict';
const { I2CConnectionMock } = require('../../packages/periph/src/connection/i2c_mock');
const { LM75BMinimal, LM75BFull } = require('../../packages/periph/src/chips/temperature/lm75b');

let passed = 0;
let failed = 0;

function checkTrue(label, condition) {
    if (condition) { console.log('PASS', label); passed++; }
    else { console.log('FAIL', label); failed++; }
}

function checkEq(label, got, expected) {
    if (got === expected) { console.log('PASS', label); passed++; }
    else { console.log(`FAIL ${label}: got ${got}, expected ${expected}`); failed++; }
}

async function checkRejects(label, fn, type) {
    try {
        await fn();
        console.log(`FAIL ${label}: did not reject`); failed++;
    } catch (e) {
        checkTrue(label, !type || e instanceof type);
    }
}

// Pointer-addressed variant of the byte-slot mock: Temp/Thyst/Tos are 16 bits
// wide at consecutive pointer values and Conf is one byte, which would
// overlap in the shared mock's byte-slot model. Each pointer owns its bytes.
class PointerMock extends I2CConnectionMock {
    constructor() {
        super();
        this.regs = new Map([[0x00, [0x00, 0x00]], [0x01, [0x00]], [0x02, [0x4B, 0x00]], [0x03, [0x50, 0x00]]]);
    }

    async write(data) {
        const buf = Buffer.from(data);
        this.writes.push(buf);
        if (buf.length > 1) this.regs.set(buf[0], [...buf.subarray(1)]);
    }

    async writeRead(data, n) {
        const buf = Buffer.from(data);
        this.writes.push(buf);
        const bytes = this.regs.get(buf[0]) || [];
        const out = Buffer.alloc(n);
        for (let i = 0; i < n && i < bytes.length; i++) out[i] = bytes[i];
        return out;
    }

    temp(word) { this.regs.set(0x00, [(word >> 8) & 0xFF, word & 0xFF]); }
    word(reg) { const b = this.regs.get(reg); return (b[0] << 8) | b[1]; }
    conf() { return this.regs.get(0x01)[0]; }
    hexWrites() { return this.writes.map((w) => w.toString('hex')); }
}

async function main() {
    let m = new PointerMock();
    const sensor = new LM75BMinimal(m);
    await sensor.init();
    checkTrue('init_no_bus_access', m.writes.length === 0);

    const temps = [[0x7D00, 125.0], [0x1900, 25.0], [0x0020, 0.125], [0x0000, 0.0], [0xFFE0, -0.125],
        [0xE700, -25.0], [0xC900, -55.0], [0x649 << 5, -54.875], [0x191F, 25.0]];
    for (const [w, c] of temps) {
        m.temp(w);
        checkEq(`temp_0x${w.toString(16)}`, await sensor.readTemperature(), c);
    }
    checkEq('temp_reads_pointer_0', m.hexWrites().pop(), '00');

    m = new PointerMock();
    m.regs.set(0x01, [0xFA]);
    let full = new LM75BFull(m);
    checkTrue('full_constructor_no_bus_access', m.writes.length === 0);
    await full.init();
    checkTrue('full_init_reads_conf', JSON.stringify(m.hexWrites()) === '["01"]');
    m.temp(0x1900);
    checkEq('raw_count', await full.readRaw(), 200);
    m.temp(0xC900);
    checkEq('raw_negative', await full.readRaw(), -440);
    checkEq('read_config', await full.readConfig(), 0xFA);

    m = new PointerMock();
    full = new LM75BFull(m);
    await full.init();
    await full.setFaultQueue(6);
    checkEq('fault_queue_6', m.conf(), 0x18);
    await full.setFaultQueue(4);
    checkEq('fault_queue_4', m.conf(), 0x10);
    await full.setFaultQueue(2);
    checkEq('fault_queue_2', m.conf(), 0x08);
    await full.setFaultQueue(1);
    checkEq('fault_queue_1', m.conf(), 0x00);
    await checkRejects('fault_queue_invalid', () => full.setFaultQueue(3), RangeError);
    await full.setOsPolarity(true);
    checkEq('os_polarity_high', m.conf(), 0x04);
    await full.setOsMode(true);
    checkEq('os_mode_interrupt', m.conf(), 0x06);
    await full.shutdown();
    checkEq('shutdown_bit', m.conf(), 0x07);
    m.writes.length = 0;
    checkTrue('is_shutdown', (await full.isShutdown()) === true);
    checkTrue('is_shutdown_reads_conf', JSON.stringify(m.hexWrites()) === '["01"]');
    await full.wake();
    checkEq('wake_clears_bit', m.conf(), 0x06);
    checkTrue('is_shutdown_false', (await full.isShutdown()) === false);
    await full.setOsPolarity(false);
    await full.setOsMode(false);
    checkEq('rmw_preserves_bits', m.conf(), 0x00);
    m.writes.length = 0;
    await full.setFaultQueue(2);
    checkTrue('rmw_single_write_no_read', JSON.stringify(m.hexWrites()) === '["0108"]');
    await full.writeConfig(0xFF);
    checkEq('write_config_masks_reserved', m.conf(), 0x1F);
    m.regs.set(0x01, [0x01]);
    await full.readConfig();
    await full.setOsMode(true);
    checkEq('read_config_refreshes_shadow', m.conf(), 0x03);

    m = new PointerMock();
    full = new LM75BFull(m);
    m.regs.set(0x01, [0x04]);
    await full.setOsMode(true);
    checkEq('lazy_shadow_without_init', m.conf(), 0x06);

    m = new PointerMock();
    full = new LM75BFull(m);
    await full.init();
    checkEq('default_tos', await full.getTos(), 80.0);
    checkEq('default_thyst', await full.getThyst(), 75.0);
    await full.setTos(80.0);
    checkEq('tos_80_encoding', m.word(0x03), 0x5000);
    await full.setThyst(75.0);
    checkEq('thyst_75_encoding', m.word(0x02), 0x4B00);
    await full.setTos(30.5);
    checkEq('tos_half_degree', await full.getTos(), 30.5);
    await full.setTos(30.3);
    checkEq('tos_rounds_down', await full.getTos(), 30.5);
    await full.setTos(30.8);
    checkEq('tos_rounds_up', await full.getTos(), 31.0);
    await full.setThyst(-25.0);
    checkEq('thyst_negative_encoding', m.word(0x02), 0xE700);
    checkEq('thyst_negative_roundtrip', await full.getThyst(), -25.0);
    await full.setThyst(-10.5);
    checkEq('thyst_negative_half', await full.getThyst(), -10.5);
    await full.setTos(500.0);
    checkTrue('tos_clamped_high', (await full.getTos()) === 125.0 && m.word(0x03) === 0x7D00);
    await full.setTos(-500.0);
    checkTrue('tos_clamped_low', (await full.getTos()) === -55.0 && m.word(0x03) === 0xC900);
    m.regs.set(0x03, [0x50, 0x7F]);
    checkEq('limit_ignores_low_bits', await full.getTos(), 80.0);

    m = new PointerMock();
    full = new LM75BFull(m);
    await full.init();
    await full.setTos(30.0);
    await full.setThyst(28.0);
    m.temp(25 << 8);
    checkTrue('poll_inactive_below', (await full.pollInterrupt()) === false);
    m.temp(30 << 8);
    checkTrue('poll_inactive_at_tos', (await full.pollInterrupt()) === false);
    m.temp(31 << 8);
    m.writes.length = 0;
    checkTrue('poll_active_above_tos', (await full.pollInterrupt()) === true);
    checkEq('poll_reads_temp_first', m.hexWrites()[0], '00');
    m.temp(29 << 8);
    checkTrue('poll_hysteresis_holds', (await full.pollInterrupt()) === true);
    m.temp(28 << 8);
    checkTrue('poll_clears_at_thyst', (await full.pollInterrupt()) === false);
    m.temp(29 << 8);
    checkTrue('poll_stays_clear', (await full.pollInterrupt()) === false);

    checkEq('i2c_address', LM75BFull.I2C_ADDRESS, 0x48);

    console.log(`===DONE: ${passed} passed, ${failed} failed===`);
    process.exit(failed === 0 ? 0 : 1);
}

main().catch((e) => { console.error(e); process.exit(1); });
