'use strict';
const { I2CConnectionMock } = require('../../packages/periph/src/connection/i2c_mock');
const { MLX90614Minimal, MLX90614Full, crc8 } = require('../../packages/periph/src/chips/temperature/mlx90614');

MLX90614Full.EEPROM_WAIT_MS = 0;
MLX90614Full.WAKE_LOW_MS = 0;
MLX90614Full.WAKE_VALID_MS = 0;

let passed = 0;
let failed = 0;

function checkTrue(label, condition) {
    if (condition) { console.log('PASS', label); passed++; }
    else { console.log('FAIL', label); failed++; }
}

function close(a, b) { return Math.abs(a - b) < 1e-9; }

async function checkRejects(label, fn, type) {
    try {
        await fn();
        console.log(`FAIL ${label}: did not reject`); failed++;
    } catch (e) {
        checkTrue(label, !type || e instanceof type);
    }
}

// MLX90614 model: RAM/EEPROM words, flags and a PEC on every transfer.
class SMBusMock extends I2CConnectionMock {
    constructor(sa = 0x5A) {
        super();
        this.sa = sa;
        this.ram = { 0x04: 0x0010, 0x05: 0x8020, 0x06: 0x3AD2, 0x07: 0x3AD2, 0x08: 0x3B00 };
        this.eeprom = { 0x00: 0x9993, 0x01: 0x62E3, 0x04: 0xFFFF, 0x05: 0x9FB4, 0x0E: 0xBE5A,
            0x1C: 0x1111, 0x1D: 0x2222, 0x1E: 0x3333, 0x1F: 0x4444 };
        this.flags = 0x0010;
        this.corrupt = false;
        this.eeWrites = [];
        this.stuck = false;
    }

    word(cmd) {
        if (cmd === 0xF0) return this.flags;
        if (cmd < 0x20) return this.ram[cmd] || 0;
        return this.eeprom[cmd - 0x20] || 0;
    }

    async writeRead(data, n) {
        const buf = Buffer.from(data);
        this.writes.push(buf);
        const cmd = buf[0];
        const w = this.word(cmd);
        let pec = crc8([this.sa << 1, cmd, (this.sa << 1) | 1, w & 0xFF, w >> 8]);
        if (this.corrupt) pec ^= 1;
        return Buffer.from([w & 0xFF, w >> 8, pec]).subarray(0, n);
    }

    async write(data) {
        const buf = Buffer.from(data);
        this.writes.push(buf);
        if (buf.length === 4 && buf[0] >= 0x20 && buf[0] < 0x40 && !this.stuck) {
            if (buf[3] !== crc8([this.sa << 1, buf[0], buf[1], buf[2]])) throw new Error('bad PEC');
            const value = buf[1] | (buf[2] << 8);
            this.eeprom[buf[0] - 0x20] = value;
            this.eeWrites.push([buf[0] - 0x20, value]);
        }
    }
}

class Pin { constructor() { this.levels = []; } async set(h) { this.levels.push(!!h); } }

(async () => {
    checkTrue('pec_read_example', crc8([0xB4, 0x07, 0xB5, 0xD2, 0x3A]) === 0x30);
    checkTrue('pec_write_example', crc8([0xB4, 0x22, 0x07, 0xC8]) === 0x48);
    checkTrue('pec_sleep_example', crc8([0xB4, 0xFF]) === 0xE8);

    let mock = new SMBusMock();
    const sensor = new MLX90614Minimal(mock);
    await sensor.init();
    checkTrue('init_no_bus_access', mock.writes.length === 0);
    const t = await sensor.readObjectTemperature();
    checkTrue('object_temperature', close(t, 0x3AD2 * 0.02 - 273.15));
    checkTrue('object_read_command', mock.writes[mock.writes.length - 1].equals(Buffer.from([0x07])));
    mock.ram[0x07] = 0x27AD;
    checkTrue('object_min', Math.abs((await sensor.readObjectTemperature()) + 70.01) < 0.005);
    mock.ram[0x07] = 0x7FFF;
    checkTrue('object_max', Math.abs((await sensor.readObjectTemperature()) - 382.19) < 0.005);
    mock.ram[0x07] = 0x8000;
    await checkRejects('error_flag', () => sensor.readObjectTemperature());
    mock.ram[0x07] = 0x3AD2;
    mock.corrupt = true;
    await checkRejects('pec_mismatch', () => sensor.readObjectTemperature());
    mock.corrupt = false;

    const other = new SMBusMock(0x5B);
    checkTrue('custom_address_pec', close(await new MLX90614Minimal(other, 0x5B).readObjectTemperature(), t));
    await checkRejects('wrong_address_pec', () => new MLX90614Minimal(other).readObjectTemperature());

    mock = new SMBusMock();
    const pin = new Pin();
    const full = new MLX90614Full(mock, 0x5A, pin);
    checkTrue('ambient', close(await full.readAmbientTemperature(), 0x3AD2 * 0.02 - 273.15));
    await checkRejects('object2_single_zone', () => full.readObject2Temperature());
    mock.eeprom[0x05] |= 0x0040;
    checkTrue('object2_dual_zone', close(await full.readObject2Temperature(), 0x3B00 * 0.02 - 273.15));
    checkTrue('raw_ir1_positive', (await full.readRawIr(1)) === 16);
    checkTrue('raw_ir2_negative', (await full.readRawIr(2)) === -32);
    await checkRejects('raw_ir_channel', () => full.readRawIr(0), RangeError);
    checkTrue('read_ram', (await full.readRam(0x06)) === 0x3AD2);
    checkTrue('read_eeprom', (await full.readEeprom(0x05)) === mock.eeprom[0x05]);
    checkTrue('read_eeprom_command', mock.writes[mock.writes.length - 1].equals(Buffer.from([0x25])));
    await checkRejects('read_ram_range', () => full.readRam(0x20), RangeError);
    await checkRejects('read_eeprom_range', () => full.readEeprom(-1), RangeError);

    mock.eeWrites = [];
    await full.writeEeprom(0x02, 0xC807);
    checkTrue('write_erase_then_write', JSON.stringify(mock.eeWrites) === JSON.stringify([[2, 0], [2, 0xC807]]));
    checkTrue('write_frame', mock.writes.some((w) => w.equals(Buffer.from([0x22, 0x07, 0xC8, 0x48]))));
    for (const cell of [0x0F, 0x19, 0x1C, 0x1D, 0x1E, 0x1F, 0x20]) {
        await checkRejects(`write_refused_0x${cell.toString(16)}`, () => full.writeEeprom(cell, 0), RangeError);
    }
    await checkRejects('write_value_range', () => full.writeEeprom(0x02, 0x10000), RangeError);
    const stuck = new SMBusMock();
    stuck.stuck = true;
    await checkRejects('write_verify_fails', () => new MLX90614Full(stuck).writeEeprom(0x02, 1));

    checkTrue('emissivity_default', (await full.getEmissivity()) === 1.0);
    await full.setEmissivity(0.95);
    checkTrue('emissivity_word', mock.eeprom[0x04] === Math.round(65535 * 0.95));
    await checkRejects('emissivity_low', () => full.setEmissivity(0.05), RangeError);
    await checkRejects('emissivity_high', () => full.setEmissivity(1.01), RangeError);

    mock.eeprom[0x05] = 0x9FB4;
    await full.setFilters(128, 1);
    const filtered = (0x9FB4 & ~0x0707) | 0x0401;
    checkTrue('set_filters_mask', mock.eeprom[0x05] === filtered);
    await checkRejects('set_filters_fir', () => full.setFilters(64, 0), RangeError);
    await checkRejects('set_filters_iir', () => full.setFilters(128, 8), RangeError);
    await full.setGain(3);
    checkTrue('set_gain_mask', mock.eeprom[0x05] === ((filtered & ~0x3800) | (3 << 11)));
    await checkRejects('set_gain_range', () => full.setGain(8), RangeError);
    checkTrue('get_config', (await full.getConfig()) === mock.eeprom[0x05]);

    checkTrue('get_address', (await full.getAddress()) === 0x5A);
    await full.setAddress(0x5B);
    checkTrue('set_address_keeps_msb', mock.eeprom[0x0E] === 0xBE5B);
    await checkRejects('set_address_range', () => full.setAddress(0x80), RangeError);
    await checkRejects('set_address_zero', () => full.setAddress(0), RangeError);

    await full.setRange(0.0, 50.0);
    checkTrue('set_range_words', mock.eeprom[0x01] === 27315 && mock.eeprom[0x00] === 32315);
    const [lo, hi] = await full.getRange();
    checkTrue('get_range', close(lo, 0) && close(hi, 50));
    await checkRejects('set_range_order', () => full.setRange(50.0, 0.0), RangeError);

    checkTrue('read_flags', (await full.readFlags()) === 0x0010);
    checkTrue('read_id', (await full.readId()) === 0x4444333322221111n);

    await full.sleep();
    checkTrue('sleep_frame', mock.writes[mock.writes.length - 1].equals(Buffer.from([0xFF, 0xE8])));
    await full.wake();
    checkTrue('wake_pulse', JSON.stringify(pin.levels) === '[false,true]');
    await checkRejects('wake_without_pin', () => new MLX90614Full(mock).wake());

    console.log(`===DONE: ${passed} passed, ${failed} failed===`);
    process.exit(failed ? 1 : 0);
})();
