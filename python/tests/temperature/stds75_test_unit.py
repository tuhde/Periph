"""Unit test for the STDS75 — runs without hardware using the I2C mock.

Verifies 16-bit temperature decoding (datasheet format table), the 12-bit
TOS/THYS encoding and rounding, CONF read-modify-write through the shadow
(resolution, fault tolerance, polarity, thermostat mode, shutdown/wake), the
reserved-bit mask, the conversion times and the poll_interrupt model with
hysteresis.
"""

from periph.connection.i2c_mock import I2CConnectionMock
from periph.chips.temperature.stds75 import STDS75Minimal, STDS75Full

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


class PointerMock(I2CConnectionMock):
    """Pointer-addressed variant of the byte-slot mock: each pointer holds its own bytes."""

    def __init__(self):
        super().__init__()
        self.regs = {0x00: b'\x00\x00', 0x01: b'\x00', 0x02: b'\x4B\x00', 0x03: b'\x50\x00'}

    def write(self, data):
        data = bytes(data)
        self.writes.append(data)
        if len(data) > 1:
            self.regs[data[0]] = data[1:]

    def write_read(self, data, n):
        self.writes.append(bytes(data))
        return self.regs.get(data[0], bytes(n))[:n]

    def temp(self, word):
        self.regs[0x00] = bytes([(word >> 8) & 0xFF, word & 0xFF])


def word(mock, reg):
    b = mock.regs[reg]
    return (b[0] << 8) | b[1]


mock = PointerMock()
sensor = STDS75Minimal(mock)
check_true('init_no_bus_access', mock.writes == [])

mock.temp(0x7D00)
check_true('temp_125c', sensor.read_temperature() == 125.0)
mock.temp(0x1900)
check_true('temp_25c', sensor.read_temperature() == 25.0)
mock.temp(0x0A20)
check_true('temp_10_125c', sensor.read_temperature() == 10.125)
mock.temp(0x0080)
check_true('temp_half', sensor.read_temperature() == 0.5)
mock.temp(0x0010)
check_true('temp_lsb_12bit', sensor.read_temperature() == 0.0625)
mock.temp(0x0000)
check_true('temp_zero', sensor.read_temperature() == 0.0)
mock.temp(0xFF80)
check_true('temp_minus_half', sensor.read_temperature() == -0.5)
mock.temp(0xE700)
check_true('temp_minus25c', sensor.read_temperature() == -25.0)
mock.temp(0xC900)
check_true('temp_minus55c', sensor.read_temperature() == -55.0)
check_true('temp_reads_pointer_0', mock.writes[-1] == b'\x00')

mock = PointerMock()
mock.regs[0x01] = b'\xFA'
full = STDS75Full(mock)
check_true('full_init_reads_conf', mock.writes == [b'\x01'])
mock.temp(0x1900)
check_true('raw_value', full.read_raw() == 0x1900)
mock.temp(0xC900)
check_true('raw_negative', full.read_raw() == -0x3700)
check_true('read_config', full.read_config() == 0xFA)

mock = PointerMock()
full = STDS75Full(mock)
for bits, code, tc in ((10, b'\x20', 0.3), (11, b'\x40', 0.6), (12, b'\x60', 1.2), (9, b'\x00', 0.15)):
    full.set_resolution(bits)
    check_true('resolution_%d' % bits, mock.regs[0x01] == code)
    check_true('resolution_%d_readback' % bits, full.get_resolution() == bits)
    check_true('conversion_time_%d' % bits, abs(full.conversion_time() - tc) < 1e-9)
for bad in (8, 13):
    try:
        full.set_resolution(bad)
        check_true('resolution_invalid_%d_raises' % bad, False)
    except ValueError:
        check_true('resolution_invalid_%d_raises' % bad, True)

full.set_fault_tolerance(6)
check_true('fault_tolerance_6', mock.regs[0x01] == b'\x18')
full.set_fault_tolerance(4)
check_true('fault_tolerance_4', mock.regs[0x01] == b'\x10')
full.set_fault_tolerance(2)
check_true('fault_tolerance_2', mock.regs[0x01] == b'\x08')
full.set_fault_tolerance(1)
check_true('fault_tolerance_1', mock.regs[0x01] == b'\x00')
try:
    full.set_fault_tolerance(3)
    check_true('fault_tolerance_invalid_raises', False)
except ValueError:
    check_true('fault_tolerance_invalid_raises', True)

full.set_polarity(True)
check_true('polarity_high', mock.regs[0x01] == b'\x04')
full.set_thermostat_mode(True)
check_true('thermostat_interrupt', mock.regs[0x01] == b'\x06')
full.set_resolution(12)
check_true('resolution_preserves_bits', mock.regs[0x01] == b'\x66')
full.shutdown()
check_true('shutdown_bit', mock.regs[0x01] == b'\x67')
mock.writes = []
check_true('is_shutdown', full.is_shutdown() is True)
check_true('is_shutdown_reads_conf', mock.writes == [b'\x01'])
full.wake()
check_true('wake_clears_bit', mock.regs[0x01] == b'\x66')
check_true('is_shutdown_false', full.is_shutdown() is False)
full.set_polarity(False)
full.set_thermostat_mode(False)
full.set_resolution(9)
check_true('rmw_preserves_bits', mock.regs[0x01] == b'\x00')
mock.writes = []
full.set_fault_tolerance(2)
check_true('rmw_single_write_no_read', mock.writes == [b'\x01\x08'])

full.write_config(0xFF)
check_true('write_config_masks_reserved', mock.regs[0x01] == b'\x7F')
mock.regs[0x01] = b'\x01'
full.read_config()
full.set_thermostat_mode(True)
check_true('read_config_refreshes_shadow', mock.regs[0x01] == b'\x03')

mock = PointerMock()
full = STDS75Full(mock)
check_true('default_tos', full.get_tos() == 80.0)
check_true('default_thys', full.get_thys() == 75.0)
full.set_tos(80.0)
check_true('tos_80_encoding', word(mock, 0x03) == 0x5000)
full.set_thys(75.0)
check_true('thys_75_encoding', word(mock, 0x02) == 0x4B00)
full.set_tos(30.5)
check_true('tos_half_degree', full.get_tos() == 30.5)
full.set_tos(30.0625)
check_true('tos_one_lsb', full.get_tos() == 30.0625 and word(mock, 0x03) == 0x1E10)
full.set_tos(30.03)
check_true('tos_rounds_down', full.get_tos() == 30.0)
full.set_tos(30.04)
check_true('tos_rounds_up', full.get_tos() == 30.0625)
full.set_thys(-25.0)
check_true('thys_negative_encoding', word(mock, 0x02) == 0xE700)
check_true('thys_negative_roundtrip', full.get_thys() == -25.0)
full.set_thys(-10.5)
check_true('thys_negative_half', full.get_thys() == -10.5)
full.set_tos(500.0)
check_true('tos_clamped_high', full.get_tos() == 125.0 and word(mock, 0x03) == 0x7D00)
full.set_tos(-500.0)
check_true('tos_clamped_low', full.get_tos() == -55.0 and word(mock, 0x03) == 0xC900)
mock.regs[0x03] = b'\x50\x0F'
check_true('limit_ignores_low_bits', full.get_tos() == 80.0)

mock = PointerMock()
full = STDS75Full(mock)
full.set_tos(30.0)
full.set_thys(28.0)
mock.temp(25 << 8)
check_true('poll_inactive_below', full.poll_interrupt() is False)
mock.temp(30 << 8)
check_true('poll_inactive_at_tos', full.poll_interrupt() is False)
mock.temp(31 << 8)
mock.writes = []
check_true('poll_active_above_tos', full.poll_interrupt() is True)
check_true('poll_reads_temp_first', mock.writes[0] == b'\x00')
mock.temp(29 << 8)
check_true('poll_hysteresis_holds', full.poll_interrupt() is True)
mock.temp(28 << 8)
check_true('poll_clears_at_thys', full.poll_interrupt() is False)
mock.temp(29 << 8)
check_true('poll_stays_clear', full.poll_interrupt() is False)

print('===DONE: %d passed, %d failed===' % (passed, failed))
