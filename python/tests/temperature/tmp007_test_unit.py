"""Unit test for the TMP007 — runs without hardware using the I2C mock.

Verifies the device-ID check, the 14-bit temperature decoding (0.03125 °C/LSB
with arithmetic shift), the nDV error, the wait for the first conversion, the
CONFIG read-modify-write (rate, transient correction, power, alert mode), the
10-bit limit encoding, the coefficient conversion and the interrupt mask
handling.
"""

from periph.connection.i2c_mock import I2CConnectionMock
from periph.chips.temperature.tmp007 import TMP007Minimal, TMP007Full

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


def near(a, b, tol=1e-12):
    return abs(a - b) <= tol


class PointerMock(I2CConnectionMock):
    """Pointer-addressed 16-bit register file: each register holds one word."""

    def __init__(self):
        super().__init__()
        self.words = {0x1F: 0x0078, 0x02: 0x1140, 0x04: 0x4000, 0x05: 0x0000}

    def write(self, data):
        data = bytes(data)
        self.writes.append(data)
        if len(data) == 3:
            self.words[data[0]] = (data[1] << 8) | data[2]

    def write_read(self, data, n):
        self.writes.append(bytes(data))
        w = self.words.get(data[0], 0)
        return bytes([(w >> 8) & 0xFF, w & 0xFF])[:n]


def last(mock, reg):
    for w in reversed(mock.writes):
        if len(w) == 3 and w[0] == reg:
            return (w[1] << 8) | w[2]
    return None


# --- Minimal ---
mock = PointerMock()
sensor = TMP007Minimal(mock)
check_true('init_reads_device_id_only', mock.writes == [bytes([0x1F])])
mock.words[0x03] = 0x0C80
check_true('tobj_25c', near(sensor.object_temperature(), 25.0))
mock.words[0x03] = 0x3200
check_true('tobj_100c', near(sensor.object_temperature(), 100.0))
mock.words[0x03] = 0xE000
check_true('tobj_negative', near(sensor.object_temperature(), -64.0))
mock.words[0x03] = 0xFFFC
check_true('tobj_minus_one_lsb', near(sensor.object_temperature(), -0.03125))
mock.words[0x03] = 0x3201
try:
    sensor.object_temperature()
    check_true('ndv_raises', False)
except RuntimeError:
    check_true('ndv_raises', True)
mock.words[0x01] = 0x0C80
check_true('tdie_25c', near(sensor.die_temperature(), 25.0))
mock.words[0x01] = 0xF300
check_true('tdie_negative', near(sensor.die_temperature(), -(0x10000 - 0xF300) / 4 * 0.03125))
check_true('minimal_no_config_write', all(w[0] == 0x1F or len(w) == 1 for w in mock.writes))

bad = PointerMock()
bad.words[0x1F] = 0x0000
try:
    TMP007Minimal(bad)
    check_true('wrong_device_id_raises', False)
except RuntimeError:
    check_true('wrong_device_id_raises', True)

# --- Full ---
mock = PointerMock()
full = TMP007Full(mock)
check_true('device_id', full.device_id() == 0x0078)
mock.words[0x03] = 0x3200
mock.words[0x01] = 0x1900
mock.words[0x00] = 0x0100
check_true('raw_object', full.object_temperature_raw() == 0x0C80)
check_true('raw_die', full.die_temperature_raw() == 0x0640)
check_true('sensor_voltage', near(full.sensor_voltage(), 256 * 156.25e-9))
mock.words[0x00] = 0xFF00
check_true('sensor_voltage_negative', near(full.sensor_voltage(), -256 * 156.25e-9))
check_true('data_valid', full.data_valid())
mock.words[0x03] = 0x3201
check_true('data_invalid', not full.data_valid())
check_true('data_ready_set', full.data_ready())
mock.words[0x04] = 0x0000
check_true('data_ready_clear', not full.data_ready())
mock.words[0x04] = 0xE200
check_true('read_status', full.read_status() == 0xE200)

# conversion rate and CONFIG read-modify-write
mock.words[0x02] = 0x1140
full.set_conversion_rate(3)
check_true('rate_3_write', last(mock, 0x02) == 0x1140 | (3 << 9))
check_true('conversion_time_2_01', full.conversion_time() == 2.01)
full.set_conversion_rate(7)
check_true('rate_7_clears_old_bits', last(mock, 0x02) == 0x1140 | (7 << 9))
check_true('conversion_time_4_0', full.conversion_time() == 4.0)
full.set_conversion_rate(0)
check_true('rate_0_conv_time', full.conversion_time() == 0.26)
try:
    full.set_conversion_rate(8)
    check_true('rate_8_rejected', False)
except ValueError:
    check_true('rate_8_rejected', True)
full.set_transient_correction(False)
check_true('tc_off', last(mock, 0x02) & 0x0040 == 0 and last(mock, 0x02) & 0x1000)
full.set_transient_correction(True)
check_true('tc_on', last(mock, 0x02) & 0x0040 == 0x0040)
full.set_alert_mode(True)
check_true('comparator_mode', last(mock, 0x02) & 0x0020 == 0x0020)
full.set_alert_mode(False)
check_true('interrupt_mode', last(mock, 0x02) & 0x0020 == 0)
full.power_down()
check_true('power_down_clears_mod', last(mock, 0x02) & 0x1000 == 0)
full.power_up()
check_true('power_up_sets_mod', last(mock, 0x02) & 0x1000 == 0x1000)
check_true('config_write_keeps_alrten', last(mock, 0x02) & 0x0100 == 0x0100)
mock.writes.clear()
full.reset()
check_true('reset_writes_rst', mock.writes[0] == bytes([0x02, 0x80, 0x00]))
check_true('reset_checks_id', mock.writes[-1] == bytes([0x1F]))

# limits
full.set_object_limits(20.0, 40.0)
check_true('obj_low_20c', last(mock, 0x07) == (40 << 6))
check_true('obj_high_40c', last(mock, 0x06) == (80 << 6))
check_true('get_object_limits', full.get_object_limits() == (20.0, 40.0))
full.set_die_limits(-10.0, 85.5)
check_true('die_low_negative', last(mock, 0x09) == ((-20 & 0x3FF) << 6))
check_true('die_high_85_5', last(mock, 0x08) == (171 << 6))
check_true('get_die_limits', full.get_die_limits() == (-10.0, 85.5))
full.set_object_limits(-300.0, 300.0)
check_true('limits_clamped', full.get_object_limits() == (-256.0, 255.5))
full.set_object_limits(0.24, 0.26)
check_true('limits_rounded', full.get_object_limits() == (0.0, 0.5))

# coefficients
mock.words.update({0x0A: 0x260E, 0x0B: 0x0106, 0x0C: 0xFF9B, 0x0D: 0xFF3A, 0x0E: 0xFF71, 0x0F: 0x0553, 0x10: 0x0000, 0x11: 0x0034, 0x12: 0x0000})
co = full.get_coefficients()
check_true('coef_keys', sorted(co) == ['A1', 'A2', 'B0', 'B1', 'B2', 'C2', 'S0', 'TC0', 'TC1'])
check_true('coef_s0', near(co['S0'], 0x260E * 4.5475e-18, 1e-24))
check_true('coef_a2_signed', near(co['A2'], -101 * 5.96e-08, 1e-15))
check_true('coef_b0_signed', near(co['B0'], -198 * 1.5625e-07, 1e-15))
check_true('coef_tc0', near(co['TC0'], 52 * 5e-06, 1e-15))
mock.words[0x10] = 0xFFF0
check_true('coef_c2_12bit_signed', near(full.get_coefficients()['C2'], -1 * 4.768e-02, 1e-12))
full.set_coefficients(A1=0.001, C2=-0.0477)
check_true('set_a1', last(mock, 0x0B) == round(0.001 / 3.815e-06))
check_true('set_c2_in_bits_15_4', last(mock, 0x10) == ((-1 & 0xFFF) << 4))
try:
    full.set_coefficients(X1=1.0)
    check_true('unknown_coefficient_rejected', False)
except ValueError:
    check_true('unknown_coefficient_rejected', True)

# interrupts
mock.words[0x05] = 0x0000
full.enable_interrupt(TMP007Full.SOURCE_OBJECT_HIGH)
check_true('enable_sets_alrten_and_source', last(mock, 0x05) == 0xA000)
full.enable_interrupt(TMP007Full.SOURCE_OBJECT_LOW | TMP007Full.SOURCE_DATA_INVALID)
check_true('enable_combination', last(mock, 0x05) == 0xB200)
full.disable_interrupt(TMP007Full.SOURCE_OBJECT_HIGH)
check_true('disable_clears_source_keeps_rest', last(mock, 0x05) == 0x9200)
for bad_source in (0, 0x0001, 0x8000):
    try:
        full.enable_interrupt(bad_source)
        check_true('bad_source_rejected_%x' % bad_source, False)
    except ValueError:
        check_true('bad_source_rejected_%x' % bad_source, True)
mock.words[0x04] = 0xA000
check_true('poll_interrupt', full.poll_interrupt() == 0xA000)


class FakePin:
    def __init__(self):
        self.handler = None
        self.edge = None

    def on_edge(self, handler, edge):
        self.handler = handler
        self.edge = edge

    def off_edge(self, handler):
        self.handler = None


pin = FakePin()
got = []
full.on_interrupt(got.append, pin)
from periph.connection.input_pin import InputPin
check_true('on_interrupt_falling_edge', pin.edge == InputPin.FALLING)
pin.handler()
check_true('handler_delivers_status', got == [0xA000])
full.off_interrupt()
check_true('off_interrupt_unsubscribes', pin.handler is None)

# first-read wait
mock = PointerMock()
mock.words[0x04] = 0x0000
late = TMP007Minimal(mock)
mock.words[0x03] = 0x3200
import time
start = time.time()
mock.words[0x04] = 0x4000
late.object_temperature()
check_true('ready_flag_ends_wait', time.time() - start < 0.5)

print('===DONE: {} passed, {} failed==='.format(passed, failed))
