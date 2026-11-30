'use strict';
const { I2CConnectionMock } = require('../../packages/periph/src/connection/i2c_mock');
const { VEML6070Full, VEML6070Minimal } = require('../../packages/periph/src/chips/light/veml6070');

let passed = 0;
let failed = 0;

function checkTrue(label, condition) {
    if (condition) { console.log('PASS', label); passed++; }
    else { console.log('FAIL', label); failed++; }
}

const close = (a, b, tol = 1e-6) => Math.abs(a - b) <= tol;

async function rejects(fn) {
    try { await fn(); } catch (e) { return true; }
    return false;
}

function throws(fn) {
    try { fn(); } catch (e) { return true; }
    return false;
}

const cmds = (c) => c.writes.map((w) => w[0]);
const last = (c) => cmds(c)[c.writes.length - 1];
const same = (a, b) => JSON.stringify(a) === JSON.stringify(b);

function queueUva(lsb, msb, value) {
    msb.queueRead(Buffer.from([value >> 8]));
    lsb.queueRead(Buffer.from([value & 0xFF]));
}

async function main() {
    // constructor: no bus access; Minimal init writes 0x06
    let lsb = new I2CConnectionMock();
    let msb = new I2CConnectionMock();
    const m = new VEML6070Minimal(lsb, msb);
    checkTrue('ctor_no_bus_access', lsb.writes.length === 0 && msb.writes.length === 0);
    await m.init();
    checkTrue('init_command', same(cmds(lsb), [0x06]));
    checkTrue('init_no_msb_write', msb.writes.length === 0);

    // readUva: MSB from 0x39, LSB from 0x38
    queueUva(lsb, msb, 0x1234);
    checkTrue('read_uva_value', (await m.readUva()) === 0x1234);
    queueUva(lsb, msb, 0xFFFF);
    checkTrue('read_uva_max', (await m.readUva()) === 0xFFFF);

    const order = [];
    const lLog = new I2CConnectionMock();
    const mLog = new I2CConnectionMock();
    const lRead = lLog.read.bind(lLog);
    const mRead = mLog.read.bind(mLog);
    lLog.read = (n) => { order.push('lsb'); return lRead(n); };
    mLog.read = (n) => { order.push('msb'); return mRead(n); };
    await new VEML6070Minimal(lLog, mLog).readUva();
    checkTrue('read_order_msb_first', same(order, ['msb', 'lsb']));

    // Full init: ARA read first, then 0x06; ARA NACK is ignored
    lsb = new I2CConnectionMock();
    msb = new I2CConnectionMock();
    const ara = new I2CConnectionMock();
    const s = new VEML6070Full(lsb, msb, ara);
    checkTrue('full_ctor_no_bus_access', lsb.writes.length === 0 && ara.writes.length === 0);
    ara.failNextReads(1);
    await s.init();
    checkTrue('full_init_command', same(cmds(lsb), [0x06]));
    checkTrue('full_init_ara_nack_ignored', s.command() === 0x06);

    // integration time
    const expected = [[0.5, 0x02], [1, 0x06], [2, 0x0A], [4, 0x0E]];
    for (const [factor, cmd] of expected) {
        await s.setIntegrationTime(factor);
        checkTrue(`it_${factor}_command`, last(lsb) === cmd);
        checkTrue(`it_${factor}_get`, s.getIntegrationTime() === factor);
    }
    checkTrue('it_invalid', await rejects(() => s.setIntegrationTime(3)));
    checkTrue('it_invalid_no_write', last(lsb) === 0x0E);
    await s.setIntegrationTime(1);

    // refresh time and irradiance
    checkTrue('refresh_300k_1t', close(s.refreshTime(300), 0.125));
    checkTrue('refresh_240k_1t', close(s.refreshTime(240), 0.100));
    await s.setIntegrationTime(4);
    checkTrue('refresh_600k_4t', close(s.refreshTime(600), 1.0));
    await s.setIntegrationTime(1);
    checkTrue('refresh_invalid', throws(() => s.refreshTime(0)));
    queueUva(lsb, msb, 100);
    checkTrue('irradiance_240k', close(await s.readIrradiance(240), 5.0));
    queueUva(lsb, msb, 100);
    checkTrue('irradiance_300k', close(await s.readIrradiance(300), 4.0));
    queueUva(lsb, msb, 100);
    checkTrue('irradiance_default_rset', close(await s.readIrradiance(), 4.0));

    // shutdown / wake keep the other bits
    await s.setIntegrationTime(2);
    await s.shutdown();
    checkTrue('shutdown_command', last(lsb) === 0x0B);
    await s.wake();
    checkTrue('wake_command', last(lsb) === 0x0A);
    await s.setIntegrationTime(1);

    // ACK
    await s.setAck(true);
    checkTrue('ack_102', s.command() === 0x26);
    await s.setAck(true, 145);
    checkTrue('ack_145', s.command() === 0x36);
    await s.setAck(false, 145);
    checkTrue('ack_off_145', s.command() === 0x16);
    await s.setAck(false);
    checkTrue('ack_off', s.command() === 0x06);
    checkTrue('ack_invalid', await rejects(() => s.setAck(true, 100)));
    checkTrue('ack_invalid_no_change', s.command() === 0x06);

    // interrupt enable / disable
    await s.enableInterrupt();
    checkTrue('enable_interrupt_102', last(lsb) === 0x26);
    await s.enableInterrupt(145);
    checkTrue('enable_interrupt_145', last(lsb) === 0x36);
    await s.disableInterrupt();
    checkTrue('disable_interrupt_keeps_thd', last(lsb) === 0x16);
    checkTrue('enable_interrupt_invalid', await rejects(() => s.enableInterrupt(50)));

    // pollInterrupt: ARA ACK -> 1, NACK -> 0
    ara.queueRead(Buffer.from([0x71]));
    checkTrue('poll_interrupt_ack', (await s.pollInterrupt()) === 1);
    ara.failNextReads(1);
    checkTrue('poll_interrupt_nack', (await s.pollInterrupt()) === 0);
    checkTrue('poll_no_writes_to_ara', ara.writes.length === 0);
    checkTrue('no_writes_to_msb', msb.writes.length === 0);

    // no ARA connection
    const lsb2 = new I2CConnectionMock();
    const s2 = new VEML6070Full(lsb2, new I2CConnectionMock());
    await s2.init();
    checkTrue('full_init_without_ara', same(cmds(lsb2), [0x06]));
    checkTrue('poll_without_ara', await rejects(() => s2.pollInterrupt()));
    checkTrue('on_interrupt_without_pin_or_ara', await rejects(() => s2.onInterrupt(() => {})));

    // interrupt subscription through an INT pin
    const pin = {
        handler: null,
        async onEdge(h) { this.handler = h; },
        async offEdge(h) { if (this.handler === h) this.handler = null; },
    };
    lsb.intPin = pin;
    const got = [];
    await s.onInterrupt((st) => got.push(st));
    ara.queueRead(Buffer.from([0x71]));
    await pin.handler();
    checkTrue('callback_on_ack', same(got, [1]));
    ara.failNextReads(1);
    await pin.handler();
    checkTrue('no_callback_on_nack', same(got, [1]));
    await s.offInterrupt();
    checkTrue('off_interrupt_detaches', pin.handler === null);

    const pin2 = { handler: null, async onEdge(h) { this.handler = h; }, async offEdge() { this.handler = null; } };
    lsb2.intPin = pin2;
    const got2 = [];
    await s2.onInterrupt((st) => got2.push(st));
    await pin2.handler();
    checkTrue('callback_without_ara', same(got2, [1]));
    await s2.offInterrupt();

    // polling fallback with an ARA but no pin
    const lsb3 = new I2CConnectionMock();
    const ara3 = new I2CConnectionMock();
    const s3 = new VEML6070Full(lsb3, new I2CConnectionMock(), ara3);
    const got3 = [];
    await s3.onInterrupt((st) => got3.push(st));
    await new Promise((r) => setTimeout(r, 30));
    await s3.offInterrupt();
    checkTrue('polling_fallback_delivers', got3.length > 0 && got3.every((v) => v === 1));

    // reserved bits: bit 1 always set, bits 7:6 always clear
    checkTrue('reserved_bits', cmds(lsb).every((c) => (c & 0xC2) === 0x02));

    console.log(`===DONE: ${passed} passed, ${failed} failed===`);
    process.exit(failed === 0 ? 0 : 1);
}

main().catch((e) => { console.error(e); process.exit(1); });
