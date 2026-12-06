"""47XXX unit test for Python/Linux — exercises the driver against
I2CConnectionMock, with no hardware required.

Run via ``python/test_linux.sh --level unit memory/47xxx``.
"""

import sys

from periph.connection.i2c_mock import I2CConnectionMock
from periph.chips.memory._47xxx import EERAM47XXXMinimal, EERAM47XXXFull

passed = 0
failed = 0


def check_true(label, condition):
    global passed, failed
    if condition:
        print('PASS', label)
        passed += 1
    else:
        print('FAIL', label)
        failed += 1


def raises(fn):
    try:
        fn()
    except ValueError:
        return True
    return False


sram = I2CConnectionMock(reg_bytes=2)
ctrl = I2CConnectionMock()
ram = EERAM47XXXFull(sram, 512, ctrl)
check_true('init_no_traffic', sram.writes == [] and ctrl.writes == [])
check_true('size_512', ram.size() == 512)
check_true('size_2048', EERAM47XXXFull(sram, 2048, ctrl).size() == 2048)
check_true('size_invalid', raises(lambda: EERAM47XXXMinimal(sram, 100)))
check_true('control_required', raises(lambda: EERAM47XXXFull(sram, 512)))

sram.set_register(0x01FF, 0x42)
check_true('read_byte', ram.read_byte(0x01FF) == 0x42)
check_true('read_byte_address_bytes', sram.writes[-1] == bytes([0x01, 0xFF]))
ram.write_byte(0x0010, 0x99)
check_true('write_byte', sram.registers[0x0010] == 0x99)
check_true('write_byte_frame', sram.writes[-1] == bytes([0x00, 0x10, 0x99]))
check_true('minimal_class', isinstance(EERAM47XXXMinimal(sram), EERAM47XXXMinimal))
check_true('read_range_512', raises(lambda: ram.read_byte(512)))
check_true('write_range_neg', raises(lambda: ram.write_byte(-1, 1)))
check_true('read_ok_2048', EERAM47XXXMinimal(sram, 2048).read_byte(0x7FF) == 0)

# Chunking: 70 bytes at max_chunk=30 -> 30 + 30 + 10.
check_true('max_chunk_default', ram.max_chunk == 30)
data = bytes(range(70))
del sram.writes[:]
ram.write(0x0100, data)
check_true('write_chunk_count', len(sram.writes) == 3)
check_true('write_chunk_0', sram.writes[0] == bytes([0x01, 0x00]) + data[:30])
check_true('write_chunk_2', sram.writes[2] == bytes([0x01, 60]) + data[60:])
del sram.writes[:]
check_true('read_roundtrip', ram.read(0x0100, 70) == data)
check_true('read_chunk_count', len(sram.writes) == 3)
check_true('max_chunk_invalid', raises(lambda: setattr(ram, 'max_chunk', 0)))
ram.fill(0x0000, 65, 0xAB)
check_true('fill', all(sram.registers[i] == 0xAB for i in range(65)))
check_true('fill_end', sram.registers.get(65, 0) == 0)
ram.fill(0x0000, 4)
check_true('fill_default_zero', all(sram.registers[i] == 0 for i in range(4)))

# Range rules.
ram.write(0x01FE, bytes([1, 2]))
check_true('write_last_bytes', ram.read(0x01FE, 2) == bytes([1, 2]))
check_true('write_wrap_rejected', raises(lambda: ram.write(0x01FF, bytes([1, 2]))))
check_true('read_wrap_rejected', raises(lambda: ram.read(0x01F0, 0x20)))
check_true('fill_wrap_rejected', raises(lambda: ram.fill(0x01FF, 2)))
check_true('read_zero_length', ram.read(0, 0) == b'')

# Status: AM=1, BP=0b101, ASE=1, EVENT=1.
ctrl.set_register(0x00, 0x80 | (5 << 2) | 0x02 | 0x01)
check_true('read_status', ram.read_status() == 0x97)
check_true('array_modified', ram.array_modified())
check_true('auto_store_enabled', ram.auto_store_enabled())
check_true('event', ram.event())
check_true('block_protect', ram.block_protect() == 5)

ctrl.set_register(0x00, 0x00)
check_true('am_clear', not ram.array_modified())
del ctrl.writes[:]
ram.set_auto_store(True)
check_true('set_auto_store_on', ctrl.writes[-1] == bytes([0x00, 0x02]))
ram.set_block_protect(3)
check_true('set_bp_keeps_ase', ctrl.writes[-1] == bytes([0x00, 0x02 | (3 << 2)]))
ram.set_auto_store(False)
check_true('set_auto_store_off_keeps_bp', ctrl.writes[-1] == bytes([0x00, 3 << 2]))
ctrl.set_register(0x00, 0x80 | (3 << 2) | 0x02 | 0x01)
ram.clear_event()
check_true('clear_event', ctrl.writes[-1] == bytes([0x00, (3 << 2) | 0x02]))
check_true('bp_invalid', raises(lambda: ram.set_block_protect(8)))
ram.set_block_protect(0)
check_true('bp_zero', ctrl.writes[-1] == bytes([0x00, 0x02]))

del ctrl.writes[:]
ram.store()
check_true('store', ctrl.writes == [bytes([0x55, 0x33])])
ram.recall()
check_true('recall', ctrl.writes[-1] == bytes([0x55, 0xDD]))

print('===DONE: {} passed, {} failed==='.format(passed, failed))
sys.exit(0 if failed == 0 else 1)
