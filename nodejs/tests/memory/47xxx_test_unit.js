'use strict';
const { I2CConnectionMock } = require('../../packages/periph/src/connection/i2c_mock');
const { EERAM47XXXMinimal, EERAM47XXXFull } = require('../../packages/periph/src/chips/memory/_47xxx');

let passed = 0;
let failed = 0;

function checkTrue(label, condition) {
    if (condition) { console.log('PASS', label); passed++; }
    else { console.log('FAIL', label); failed++; }
}

function eq(a, b) { return Buffer.compare(Buffer.from(a), Buffer.from(b)) === 0; }

async function rejects(fn) {
    try { await fn(); } catch (e) { return e instanceof RangeError; }
    return false;
}

async function main() {
    const sram = new I2CConnectionMock();
    sram.setAddressWidth(2);
    const ctrl = new I2CConnectionMock();
    const ram = new EERAM47XXXFull(sram, 512, ctrl);
    const lastW = (c) => c.writes[c.writes.length - 1];
    checkTrue('init_no_traffic', sram.writes.length === 0 && ctrl.writes.length === 0);
    checkTrue('size_512', ram.size() === 512);
    checkTrue('size_2048', new EERAM47XXXFull(sram, 2048, ctrl).size() === 2048);
    let threw = false;
    try { new EERAM47XXXMinimal(sram, 100); } catch (e) { threw = e instanceof RangeError; }
    checkTrue('size_invalid', threw);
    threw = false;
    try { new EERAM47XXXFull(sram, 512); } catch (e) { threw = e instanceof TypeError; }
    checkTrue('control_required', threw);

    sram.setRegister(0x01FF, [0x42]);
    checkTrue('read_byte', (await ram.readByte(0x01FF)) === 0x42);
    checkTrue('read_byte_address_bytes', eq(lastW(sram), [0x01, 0xFF]));
    await ram.writeByte(0x0010, 0x99);
    checkTrue('write_byte', sram.registers.get(0x0010) === 0x99);
    checkTrue('write_byte_frame', eq(lastW(sram), [0x00, 0x10, 0x99]));
    checkTrue('minimal_class', new EERAM47XXXMinimal(sram) instanceof EERAM47XXXMinimal);
    checkTrue('read_range_512', await rejects(() => ram.readByte(512)));
    checkTrue('write_range_neg', await rejects(() => ram.writeByte(-1, 1)));
    checkTrue('read_ok_2048', (await new EERAM47XXXMinimal(sram, 2048).readByte(0x7FF)) === 0);

    checkTrue('max_chunk_default', ram.maxChunk === 30);
    const data = Buffer.from(Array.from({ length: 70 }, (_, i) => i));
    sram.writes.length = 0;
    await ram.write(0x0100, data);
    checkTrue('write_chunk_count', sram.writes.length === 3);
    checkTrue('write_chunk_0', eq(sram.writes[0], Buffer.concat([Buffer.from([0x01, 0x00]), data.subarray(0, 30)])));
    checkTrue('write_chunk_2', eq(sram.writes[2], Buffer.concat([Buffer.from([0x01, 60]), data.subarray(60)])));
    sram.writes.length = 0;
    checkTrue('read_roundtrip', eq(await ram.read(0x0100, 70), data));
    checkTrue('read_chunk_count', sram.writes.length === 3);
    threw = false;
    try { ram.maxChunk = 0; } catch (e) { threw = e instanceof RangeError; }
    checkTrue('max_chunk_invalid', threw);

    await ram.fill(0x0000, 65, 0xAB);
    let all = true;
    for (let i = 0; i < 65; i++) if (sram.registers.get(i) !== 0xAB) all = false;
    checkTrue('fill', all);
    checkTrue('fill_end', (sram.registers.get(65) || 0) === 0);
    await ram.fill(0x0000, 4);
    checkTrue('fill_default_zero', [0, 1, 2, 3].every(i => sram.registers.get(i) === 0));

    await ram.write(0x01FE, [1, 2]);
    checkTrue('write_last_bytes', eq(await ram.read(0x01FE, 2), [1, 2]));
    checkTrue('write_wrap_rejected', await rejects(() => ram.write(0x01FF, [1, 2])));
    checkTrue('read_wrap_rejected', await rejects(() => ram.read(0x01F0, 0x20)));
    checkTrue('fill_wrap_rejected', await rejects(() => ram.fill(0x01FF, 2)));
    checkTrue('read_zero_length', (await ram.read(0, 0)).length === 0);

    ctrl.setRegister(0x00, [0x80 | (5 << 2) | 0x02 | 0x01]);
    checkTrue('read_status', (await ram.readStatus()) === 0x97);
    checkTrue('array_modified', (await ram.arrayModified()) === true);
    checkTrue('auto_store_enabled', (await ram.autoStoreEnabled()) === true);
    checkTrue('event', (await ram.event()) === true);
    checkTrue('block_protect', (await ram.blockProtect()) === 5);

    ctrl.setRegister(0x00, [0x00]);
    checkTrue('am_clear', (await ram.arrayModified()) === false);
    ctrl.writes.length = 0;
    await ram.setAutoStore(true);
    checkTrue('set_auto_store_on', eq(lastW(ctrl), [0x00, 0x02]));
    await ram.setBlockProtect(3);
    checkTrue('set_bp_keeps_ase', eq(lastW(ctrl), [0x00, 0x02 | (3 << 2)]));
    await ram.setAutoStore(false);
    checkTrue('set_auto_store_off_keeps_bp', eq(lastW(ctrl), [0x00, 3 << 2]));
    ctrl.setRegister(0x00, [0x80 | (3 << 2) | 0x02 | 0x01]);
    await ram.clearEvent();
    checkTrue('clear_event', eq(lastW(ctrl), [0x00, (3 << 2) | 0x02]));
    checkTrue('bp_invalid', await rejects(() => ram.setBlockProtect(8)));
    await ram.setBlockProtect(0);
    checkTrue('bp_zero', eq(lastW(ctrl), [0x00, 0x02]));

    ctrl.writes.length = 0;
    await ram.store();
    checkTrue('store', ctrl.writes.length === 1 && eq(ctrl.writes[0], [0x55, 0x33]));
    await ram.recall();
    checkTrue('recall', eq(lastW(ctrl), [0x55, 0xDD]));

    console.log('===DONE: ' + passed + ' passed, ' + failed + ' failed===');
    process.exit(failed === 0 ? 0 : 1);
}

main().catch(e => { console.error(e); process.exit(1); });
