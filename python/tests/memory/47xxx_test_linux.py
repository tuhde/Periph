import os
import sys

from periph.connection.i2c_linux import I2CConnection
from periph.chips.memory._47xxx import EERAM47XXXFull

I2C_BUS  = int(os.environ.get('LINUX_I2C_BUS', '1'))
I2C_ADDR = int(os.environ.get('I2C_ADDR', '0x50'), 16)

passed = 0
failed = 0


def check_eq(label, got, expected):
    global passed, failed
    if got == expected:
        print('PASS', label)
        passed += 1
    else:
        print('FAIL {}: got {!r}, expected {!r}'.format(label, got, expected))
        failed += 1


def check_true(label, condition):
    global passed, failed
    if condition:
        print('PASS', label)
        passed += 1
    else:
        print('FAIL', label)
        failed += 1


connection = I2CConnection(I2C_BUS, I2C_ADDR, reg_bytes=2)
control = I2CConnection(I2C_BUS, I2C_ADDR - 0x38, reg_bytes=1)

ram = EERAM47XXXFull(connection, 512, control)

check_eq('size', ram.size(), 512)

ram.write_byte(0x0010, 0x5A)
check_eq('write_byte/read_byte round-trip', ram.read_byte(0x0010), 0x5A)

DATA = bytes(range(100))
ram.write(0x0100, DATA)
check_eq('chunked write/read round-trip', ram.read(0x0100, len(DATA)), DATA)

ram.fill(0x0100, 100, 0xC3)
check_eq('fill', ram.read(0x0100, 100), bytes([0xC3]) * 100)

ram.write(0x01FE, b'\x12\x34')
check_eq('last bytes round-trip', ram.read(0x01FE, 2), b'\x12\x34')

try:
    ram.read(0x01FF, 2)
    check_true('wrap rejected', False)
except ValueError:
    check_true('wrap rejected', True)

ram.set_auto_store(True)
check_true('auto_store_enabled', ram.auto_store_enabled())
ram.write_byte(0x0020, 0x01)
check_true('array_modified after write', ram.array_modified())
ram.set_block_protect(0)
check_eq('block_protect 0', ram.block_protect(), 0)
ram.clear_event()
check_true('event cleared', not ram.event())

# Store, scramble, Recall: the stored value must return.
ram.write(0x0000, b'\xDE\xAD\xBE\xEF')
ram.store()
check_true('array_modified cleared by store', not ram.array_modified())
ram.write(0x0000, b'\xFF\xFF\xFF\xFF')
ram.recall()
check_eq('recall restores stored data', ram.read(0x0000, 4), b'\xDE\xAD\xBE\xEF')

# Block protect: upper 1/64 (0x1F8-0x1FF) rejects writes with a NACK.
ram.write_byte(0x01FF, 0x11)
ram.set_block_protect(1)
check_eq('block_protect 1', ram.block_protect(), 1)
try:
    ram.write_byte(0x01FF, 0x22)
    check_true('protected write NACKed', False)
except OSError:
    check_true('protected write NACKed', True)
check_eq('protected byte unchanged', ram.read_byte(0x01FF), 0x11)
ram.set_block_protect(0)

connection.close()
control.close()

print('===DONE: {} passed, {} failed==='.format(passed, failed))
sys.exit(0 if failed == 0 else 1)
