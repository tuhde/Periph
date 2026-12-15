'use strict';
const {
    SX1272Minimal, SX1272Full, SX1273Full, SOURCE,
} = require('../../packages/periph/src/chips/comms/sx1272');

let passed = 0;
let failed = 0;

function checkTrue(label, condition) {
    if (condition) { console.log('PASS', label); passed++; }
    else { console.log('FAIL', label); failed++; }
}

function checkEq(label, got, expected) {
    const ok = Array.isArray(expected) ? JSON.stringify(got) === JSON.stringify(expected) : got === expected;
    if (ok) { console.log('PASS', label); passed++; }
    else { console.log(`FAIL ${label}: got ${JSON.stringify(got)}, expected ${JSON.stringify(expected)}`); failed++; }
}

async function expectRejects(label, fn) {
    try { await fn(); checkTrue(label, false); } catch (e) { checkTrue(label, true); }
}

/** SX1272 register model: write bit 7 = write, TX sets TxDone, RX delivers `rxPacket`. */
class RadioMock {
    constructor() {
        this.regs = new Map([[0x42, 0x22], [0x31, 0xC3]]);
        this.fifo = Buffer.alloc(0);
        this.log = [];
        this.rxPacket = null;
        this.rxCrcError = false;
        this.txNeverDone = false;
        this.cadDetect = false;
        this.intPin = null;
    }
    reg(r) { return this.regs.get(r) || 0; }
    last(r) {
        for (let i = this.log.length - 1; i >= 0; i--) if (this.log[i][0] === r) return this.log[i][1];
        return null;
    }
    wrote(r, v) { return this.log.some((e) => e[0] === r && e[1] === v); }
    clearLog() { this.log = []; }
    deliver() {
        this.fifo = Buffer.from(this.rxPacket);
        this.regs.set(0x10, 0);
        this.regs.set(0x13, this.rxPacket.length);
        this.regs.set(0x12, this.reg(0x12) | 0x40 | (this.rxCrcError ? 0x20 : 0));
    }
    async write(data) {
        const buf = Buffer.from(data);
        const reg = buf[0] & 0x7F;
        if (reg === 0x00) { this.fifo = buf.subarray(1); return; }
        const value = buf[1];
        this.log.push([reg, value]);
        if (reg === 0x12) { this.regs.set(0x12, this.reg(0x12) & ~value & 0xFF); return; }
        this.regs.set(reg, value);
        if (reg === 0x01) {
            const mode = value & 0x07;
            if (mode === 0x03 && !this.txNeverDone) this.regs.set(0x12, this.reg(0x12) | 0x08);
            else if (mode === 0x05 || mode === 0x06) {
                if (this.rxPacket) this.deliver();
                else if (mode === 0x06) this.regs.set(0x12, this.reg(0x12) | 0x80);
            } else if (mode === 0x07) this.regs.set(0x12, this.reg(0x12) | 0x04 | (this.cadDetect ? 0x01 : 0));
        }
    }
    async writeRead(data, n) {
        const reg = Buffer.from(data)[0] & 0x7F;
        const out = Buffer.alloc(n);
        for (let i = 0; i < n; i++) out[i] = reg === 0x00 ? (this.fifo[i] || 0) : this.reg(reg + i);
        return out;
    }
}

class FakeOutputPin {
    constructor() { this.calls = []; }
    async set(high) { this.calls.push(!!high); }
}

class FakeInputPin {
    constructor() { this.level = false; this.handlers = []; }
    async onEdge(cb, trigger) { this.handlers.push([cb, trigger]); }
    async offEdge(cb) { this.handlers = this.handlers.filter((h) => h[0] !== cb); }
    isHigh() { return this.level; }
}

async function make(Cls, opts = {}) {
    const c = new RadioMock();
    if (opts.pin) c.intPin = opts.pin;
    const radio = new Cls(c, opts.freq || 868000000, opts.paBoost === undefined ? true : opts.paBoost, opts.reset);
    await radio.init();
    return [c, radio];
}

async function main() {
    // --- init: SX1272 register map, not SX1276 ---
    let [c] = await make(SX1272Minimal);
    checkEq('init_frf_msb', c.last(0x06), 0xD9);
    checkEq('init_frf_mid', c.last(0x07), 0x00);
    checkEq('init_frf_lsb', c.last(0x08), 0x00);
    checkEq('init_modem_config1', c.last(0x1D), 0x0A);
    checkEq('init_modem_config2', c.last(0x1E), 0x74);
    checkEq('init_lna', c.last(0x0C), 0x23);
    checkEq('init_fifo_bases', [c.last(0x0E), c.last(0x0F)], [0, 0]);
    checkEq('init_sync_word', c.last(0x39), 0x12);
    checkEq('init_detect_optimize_clears_aif', c.last(0x31), 0x43);
    checkEq('init_invert_iq', [c.last(0x33), c.last(0x3B)], [0x27, 0x1D]);
    checkEq('init_pa_boost_17', c.last(0x09), 0x8F);
    checkEq('init_pa_dac_default', c.last(0x5A), 0x84);
    checkEq('init_irq_cleared', c.last(0x12), 0xFF);
    checkEq('init_op_mode_lora_standby', c.last(0x01), 0x81);
    checkTrue('init_no_modem_config3', c.last(0x26) === null);
    checkEq('init_sleep_then_lora_sleep', c.log.filter((e) => e[0] === 0x01).slice(0, 2).map((e) => e[1]), [0x00, 0x80]);

    [c] = await make(SX1272Minimal, { freq: 915000000, paBoost: false });
    checkEq('init_frf_915', [c.last(0x06), c.last(0x07), c.last(0x08)], [0xE4, 0xC0, 0x00]);
    checkEq('init_rfo_14', c.last(0x09), 0x0F);

    c = new RadioMock();
    c.regs.set(0x42, 0x12);
    await expectRejects('init_rejects_sx1276', () => new SX1272Minimal(c, 868000000).init());
    await expectRejects('init_rejects_low_freq', async () => new SX1272Minimal(new RadioMock(), 433000000));
    await expectRejects('init_rejects_high_freq', async () => new SX1272Minimal(new RadioMock(), 1100000000));

    // --- send ---
    let radio;
    [c, radio] = await make(SX1272Minimal);
    c.clearLog();
    await radio.send(Buffer.from('hello'));
    checkEq('send_fifo_content', c.fifo.toString(), 'hello');
    checkEq('send_payload_length', c.last(0x22), 5);
    checkEq('send_dio0_txdone', c.last(0x40), 0x40);
    checkTrue('send_enters_tx', c.wrote(0x01, 0x83));
    checkEq('send_back_to_standby', c.last(0x01), 0x81);
    checkEq('send_txdone_cleared', c.reg(0x12) & 0x08, 0);
    checkEq('send_fifo_ptr_zero', c.last(0x0D), 0);
    await expectRejects('send_empty_rejected', () => radio.send(Buffer.alloc(0)));
    await expectRejects('send_256_rejected', () => radio.send(Buffer.alloc(256)));
    c.txNeverDone = true;
    await expectRejects('send_timeout_raises', () => radio.send(Buffer.from('x')));
    checkEq('send_timeout_returns_standby', c.last(0x01), 0x81);

    // --- receive ---
    [c, radio] = await make(SX1272Minimal);
    c.rxPacket = Buffer.from([1, 2, 3]);
    c.clearLog();
    checkEq('receive_payload', [...(await radio.receive(500))], [1, 2, 3]);
    checkEq('receive_dio0_rxdone', c.last(0x40), 0x00);
    checkTrue('receive_uses_rxsingle', c.wrote(0x01, 0x86));
    c.rxCrcError = true;
    checkEq('receive_crc_error_null', await radio.receive(500), null);
    c.rxPacket = null;
    checkEq('receive_timeout_null', await radio.receive(100), null);
    checkEq('receive_symb_timeout_lsb', c.last(0x1F), 98);
    checkEq('receive_symb_timeout_msb', c.last(0x1E), 0x74);
    await radio.receive(1);
    checkEq('receive_symb_timeout_min_4', c.last(0x1F), 4);
    await radio.receive(5000);
    checkEq('receive_symb_timeout_max_msb', c.last(0x1E), 0x77);
    checkEq('receive_symb_timeout_max_lsb', c.last(0x1F), 0xFF);

    // --- Full: configure ---
    [c, radio] = await make(SX1272Full);
    await radio.configure(12, 125, 8, false);
    checkEq('configure_cfg1', c.last(0x1D), (4 << 3) | 0x01);
    checkEq('configure_cfg2_sf12', c.last(0x1E) >> 4, 12);
    await radio.configure(7, 500, 6, true);
    checkEq('configure_bw500_cr46_crc', c.last(0x1D), (2 << 6) | (2 << 3) | 0x02);
    await radio.configure(12, 250, 5);
    checkEq('configure_sf12_250_ldro', c.last(0x1D) & 1, 1);
    await radio.configure(12, 500, 5);
    checkEq('configure_sf12_500_no_ldro', c.last(0x1D) & 1, 0);
    await radio.configure(11, 125, 5);
    checkEq('configure_sf11_125_ldro', c.last(0x1D) & 1, 1);
    await radio.configure(10, 125, 5);
    checkEq('configure_sf10_125_no_ldro', c.last(0x1D) & 1, 0);
    await expectRejects('configure_bad_bw', () => radio.configure(7, 62.5, 5));
    await expectRejects('configure_bad_sf', () => radio.configure(13, 125, 5));
    await expectRejects('configure_bad_cr', () => radio.configure(7, 125, 9));
    await expectRejects('configure_sf6_needs_implicit', () => radio.configure(6, 125, 5));
    await radio.configure(6, 125, 5, true, 10);
    checkEq('configure_sf6_implicit_bit', c.last(0x1D) & 0x04, 0x04);
    checkEq('configure_sf6_detect_opt', c.last(0x31) & 7, 5);
    checkEq('configure_sf6_detect_thresh', c.last(0x37), 0x0C);
    checkEq('configure_sf6_payload_len', c.last(0x22), 10);
    await expectRejects('implicit_send_wrong_length', () => radio.send(Buffer.from('abc')));
    await radio.send(Buffer.alloc(10));
    checkEq('implicit_send_ok', c.fifo.length, 10);
    c.rxPacket = Buffer.alloc(10);
    c.clearLog();
    await radio.receive(200);
    checkEq('implicit_receive_writes_payload_len', c.last(0x22), 10);
    await radio.configure(7, 125, 5);
    checkEq('configure_restores_detect_opt', c.last(0x31) & 7, 3);
    checkEq('configure_restores_detect_thresh', c.last(0x37), 0x0A);
    checkEq('configure_explicit_clears_implicit', c.last(0x1D) & 0x04, 0);

    const [, r3] = await make(SX1273Full);
    await expectRejects('sx1273_rejects_sf10', () => r3.configure(10, 125, 5));
    await r3.configure(9, 125, 5);
    checkTrue('sx1273_sf9_accepted', true);

    // --- time on air, preamble, frequency, power, IQ ---
    [c, radio] = await make(SX1272Full);
    checkTrue('time_on_air_sf7_10b', Math.abs(radio.timeOnAir(10) - 0.041216) < 1e-9);
    await radio.configure(12, 125, 5);
    checkTrue('time_on_air_sf12_ldro', Math.abs(radio.timeOnAir(10) - 0.991232) < 1e-9);
    await radio.setPreambleLength(0x1234);
    checkEq('preamble_16bit', [c.last(0x20), c.last(0x21)], [0x12, 0x34]);
    await expectRejects('preamble_too_short', () => radio.setPreambleLength(5));
    await radio.setFrequency(915000000);
    checkEq('set_frequency_frf', [c.last(0x06), c.last(0x07), c.last(0x08)], [0xE4, 0xC0, 0x00]);
    await expectRejects('set_frequency_range', () => radio.setFrequency(100000000));
    await radio.setTxPower(20);
    checkEq('power_20', [c.last(0x5A), c.last(0x0B), c.last(0x09)], [0x87, 0x3B, 0x8F]);
    await radio.setTxPower(19);
    checkEq('power_19_clamped_17', [c.last(0x5A), c.last(0x0B), c.last(0x09)], [0x84, 0x2B, 0x8F]);
    await radio.setTxPower(5);
    checkEq('power_5_boost', c.last(0x09), 0x83);
    await radio.setTxPower(0);
    checkEq('power_0_clamped_to_2', c.last(0x09), 0x80);
    await radio.setTxPower(10, false);
    checkEq('power_rfo_10', c.last(0x09), 0x0B);
    await radio.setTxPower(-5);
    checkEq('power_rfo_kept_min', c.last(0x09), 0x00);
    await radio.setTxPower(30);
    checkEq('power_rfo_kept_max', c.last(0x09), 0x0F);
    await radio.setSyncWord(0x34);
    checkEq('sync_word', c.last(0x39), 0x34);
    await radio.setInvertIq(true, false);
    checkEq('invert_iq_rx', [c.last(0x33), c.last(0x3B)], [0x67, 0x19]);
    await radio.setInvertIq(false, true);
    checkEq('invert_iq_tx', [c.last(0x33), c.last(0x3B)], [0x26, 0x19]);
    await radio.setInvertIq();
    checkEq('invert_iq_none', [c.last(0x33), c.last(0x3B)], [0x27, 0x1D]);
    await radio.sleep();
    checkEq('sleep_mode', c.last(0x01), 0x80);
    await radio.standby();
    checkEq('standby_mode', c.last(0x01), 0x81);
    checkEq('version', await radio.version(), 0x22);

    // --- RSSI / SNR / CAD ---
    c.regs.set(0x1B, 60);
    checkEq('rssi', await radio.rssi(), -79);
    c.regs.set(0x1A, 100);
    c.regs.set(0x19, 20);
    checkEq('snr_positive', await radio.lastPacketSnr(), 5);
    checkEq('packet_rssi_positive_snr', await radio.lastPacketRssi(), -39);
    c.regs.set(0x19, 0xF0);
    checkEq('snr_negative', await radio.lastPacketSnr(), -4);
    checkEq('packet_rssi_negative_snr', await radio.lastPacketRssi(), -43);
    checkEq('cad_idle', await radio.channelActive(), false);
    checkTrue('cad_dio0', c.wrote(0x40, 0x80));
    checkEq('cad_back_to_standby', c.last(0x01), 0x81);
    c.cadDetect = true;
    checkEq('cad_busy', await radio.channelActive(), true);

    // --- continuous receive and pollInterrupt ---
    [c, radio] = await make(SX1272Full);
    await radio.receiveContinuous();
    checkEq('continuous_mode', c.last(0x01), 0x85);
    checkEq('continuous_no_packet', await radio.readPacket(), null);
    c.rxPacket = Buffer.from('abc');
    c.deliver();
    checkEq('continuous_packet', (await radio.readPacket()).toString(), 'abc');
    checkEq('continuous_flags_cleared', c.reg(0x12) & 0x40, 0);
    c.deliver();
    let status = await radio.pollInterrupt();
    checkTrue('poll_returns_rxdone', (status & SOURCE.RX_DONE) !== 0);
    checkEq('poll_clears_flags', c.reg(0x12), 0);
    checkEq('read_packet_after_poll', (await radio.readPacket()).toString(), 'abc');
    checkEq('pending_consumed', await radio.readPacket(), null);
    c.rxCrcError = true;
    c.deliver();
    status = await radio.pollInterrupt();
    checkTrue('poll_returns_crc_error', (status & SOURCE.PAYLOAD_CRC_ERROR) !== 0);
    checkEq('crc_error_not_pending', await radio.readPacket(), null);
    c.deliver();
    checkEq('read_packet_crc_error', await radio.readPacket(), null);
    await radio.stopReceive();
    checkEq('stop_receive', c.last(0x01), 0x81);

    // --- receive with useInterrupt, onInterrupt ---
    const pin = new FakeInputPin();
    [c, radio] = await make(SX1272Full, { pin });
    await expectRejects('use_interrupt_without_pin', async () => (await make(SX1272Full))[1].receive(10, true));
    c.rxPacket = Buffer.from('xyz');
    pin.level = true;
    checkEq('use_interrupt_receive', (await radio.receive(500, true)).toString(), 'xyz');
    c.rxPacket = null;
    pin.level = false;
    checkEq('use_interrupt_timeout', await radio.receive(50, true), null);

    const got = [];
    await radio.onInterrupt((s) => got.push(s));
    checkEq('on_interrupt_registers_handler', pin.handlers.length, 1);
    checkEq('on_interrupt_rising', pin.handlers[0][1], 'rising');
    c.regs.set(0x12, 0x08);
    await pin.handlers[0][0]();
    checkEq('on_interrupt_callback_status', got, [0x08]);
    await radio.offInterrupt();
    checkEq('off_interrupt_removes_handler', pin.handlers.length, 0);

    // --- reset pin ---
    const rp = new FakeOutputPin();
    [c, radio] = await make(SX1272Full, { reset: rp });
    checkEq('reset_pin_pulse_active_high', rp.calls, [true, false]);
    c.clearLog();
    await radio.reset();
    checkEq('reset_pin_second_pulse', rp.calls, [true, false, true, false]);
    checkEq('reset_reruns_init', c.last(0x01), 0x81);
    await expectRejects('reset_requires_pin', async () => (await make(SX1272Full))[1].reset());

    console.log(`===DONE: ${passed} passed, ${failed} failed===`);
    process.exit(failed === 0 ? 0 : 1);
}

main();
