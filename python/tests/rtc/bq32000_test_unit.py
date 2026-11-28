"""Unit test for the BQ32000 — runs without hardware using the I2C mock.

Verifies the init read-only presence check, BCD and weekday conversion, the
one-transaction set_datetime with STOP/OF/CENT_EN cleared, the read-modify-
write bit helpers, ppm calibration encoding, the IRQ / calibration output
with the special-function key sequence, the trickle charger with preserved
reserved bits, and raw register access, by observing what the driver
writes to the mock.
"""

from periph.connection.i2c_mock import I2CConnectionMock
from periph.chips.rtc.bq32000 import (
    BQ32000Minimal, BQ32000Full, calibration_to_ppm, ppm_to_calibration,
)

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


def data_writes(mock):
    # Register writes carry the register byte plus at least one data byte.
    return [w for w in mock.writes if len(w) >= 2]


# init: reads the clock block once, writes nothing.
mock = I2CConnectionMock()
BQ32000Minimal(mock)
check_true('init_reads_clock', mock.writes == [bytes([0x00])])
check_true('init_no_write', not data_writes(mock))

# get_datetime: 2026-11-28 Saturday 14:30:45 with STOP, OF, CENT_EN, CENT set (masked off).
mock = I2CConnectionMock()
mock.set_register(0x00, 0xC5, 0xB0, 0xD4, 0x07, 0x28, 0x11, 0x26)
rtc = BQ32000Minimal(mock)
check_true('get_datetime', rtc.get_datetime() == (2026, 11, 28, 6, 14, 30, 45))
mock.set_register(0x03, 0x01)
check_true('get_datetime_sunday', rtc.get_datetime()[3] == 0)

# set_datetime: one 7-byte write at 0x00, STOP = OF = CENT_EN = CENT = 0, weekday + 1.
mock = I2CConnectionMock()
mock.set_register(0x00, 0x80, 0x80, 0xC0)
rtc = BQ32000Minimal(mock)
mock.writes.clear()
rtc.set_datetime(2026, 11, 28, 6, 23, 59, 58)
check_true('set_datetime_one_write', data_writes(mock) == [bytes([0x00, 0x58, 0x59, 0x23, 0x07, 0x28, 0x11, 0x26])])
check_true('set_datetime_sunday', (rtc.set_datetime(2000, 1, 2, 0, 0, 0, 0), mock.registers[0x03])[1] == 0x01)
check_true('set_datetime_rejects_2100', raises(lambda: rtc.set_datetime(2100, 1, 1, 5, 0, 0, 0)))
check_true('set_datetime_rejects_1999', raises(lambda: rtc.set_datetime(1999, 1, 1, 5, 0, 0, 0)))
check_true('set_datetime_rejects_weekday_7', raises(lambda: rtc.set_datetime(2026, 1, 1, 7, 0, 0, 0)))

# Oscillator-fail flag and STOP bit: read-modify-write keeps the BCD values.
mock = I2CConnectionMock()
mock.set_register(0x00, 0x42, 0xB7)
rtc = BQ32000Full(mock)
check_true('oscillator_failed_true', rtc.oscillator_failed())
rtc.clear_oscillator_fail()
check_true('clear_oscillator_fail', mock.registers[0x01] == 0x37)
check_true('oscillator_failed_false', not rtc.oscillator_failed())
rtc.stop_oscillator()
check_true('stop_oscillator', mock.registers[0x00] == 0xC2)
rtc.start_oscillator()
check_true('start_oscillator', mock.registers[0x00] == 0x42)

# Century bits keep the hours.
mock = I2CConnectionMock()
mock.set_register(0x02, 0x23)
rtc = BQ32000Full(mock)
rtc.set_century(True, 1)
check_true('set_century', mock.registers[0x02] == 0xE3)
check_true('get_century', rtc.get_century() == (True, 1))
rtc.set_century(False)
check_true('clear_century', mock.registers[0x02] == 0x23 and rtc.get_century() == (False, 0))

# Calibration encoding: +12.2 -> CAL 6 S 0; -20 -> CAL 5 S 1; extremes; -1 -> 0 with S = 0.
check_true('ppm_positive', ppm_to_calibration(12.2) == 0x06)
check_true('ppm_negative', ppm_to_calibration(-20) == 0x25)
check_true('ppm_max', ppm_to_calibration(63) == 0x1F)
check_true('ppm_min', ppm_to_calibration(-126) == 0x3F)
check_true('ppm_small_negative', ppm_to_calibration(-1) == 0x00)
check_true('ppm_rejects_high', raises(lambda: ppm_to_calibration(64)))
check_true('ppm_rejects_low', raises(lambda: ppm_to_calibration(-127)))
check_true('cal_to_ppm_positive', abs(calibration_to_ppm(0x1E) - 61.035) < 0.001)
check_true('cal_to_ppm_negative', abs(calibration_to_ppm(0x3F) + 126.139) < 0.001)
check_true('cal_to_ppm_ignores_out_ft', calibration_to_ppm(0xC0) == 0.0)

mock = I2CConnectionMock()
mock.set_register(0x07, 0x80)
rtc = BQ32000Full(mock)
rtc.set_calibration(-20)
check_true('set_calibration_keeps_out', mock.registers[0x07] == 0xA5)
check_true('get_calibration', abs(rtc.get_calibration() + 20.345) < 0.001)
check_true('set_calibration_rejects', raises(lambda: rtc.set_calibration(100)))

# IRQ level and calibration output (key sequence before every SFR write).
mock = I2CConnectionMock()
mock.set_register(0x07, 0xC5)
rtc = BQ32000Full(mock)
rtc.set_irq(False)
check_true('set_irq_low', mock.registers[0x07] == 0x05)
rtc.set_irq(True)
check_true('set_irq_high', mock.registers[0x07] == 0x85)
mock.writes.clear()
rtc.set_calibration_output(1)
w = data_writes(mock)
check_true('cal_output_key_sequence', w[:3] == [bytes([0x20, 0x5E]), bytes([0x21, 0xC7]), bytes([0x22, 0x01])])
check_true('cal_output_ft', mock.registers[0x07] == 0xC5)
mock.writes.clear()
rtc.set_calibration_output(512)
check_true('cal_output_512', data_writes(mock)[:3] == [bytes([0x20, 0x5E]), bytes([0x21, 0xC7]), bytes([0x22, 0x00])])
rtc.set_calibration_output(None)
check_true('cal_output_off', mock.registers[0x07] == 0x85)
check_true('cal_output_rejects', raises(lambda: rtc.set_calibration_output(32768)))

# Trickle charger: reset values 0x90 / 0xAA keep their reserved bits.
mock = I2CConnectionMock()
mock.set_register(0x08, 0x90, 0xAA)
rtc = BQ32000Full(mock)
rtc.enable_trickle_charge()
check_true('trickle_enable_cfg2', mock.registers[0x09] == 0xA5)
check_true('trickle_enable_tch2', mock.registers[0x08] == 0xB0)
rtc.enable_trickle_charge(fet_bypass=True)
check_true('trickle_enable_fet', mock.registers[0x09] == 0xE5)
rtc.disable_trickle_charge()
check_true('trickle_disable', mock.registers[0x08] == 0x90 and mock.registers[0x09] == 0xAA)

# Raw access: reserved bits preserved on 0x08 / 0x09; range check.
mock = I2CConnectionMock()
mock.set_register(0x08, 0x90, 0xAA)
rtc = BQ32000Full(mock)
rtc.write_register(0x08, 0xFF)
check_true('write_register_tch2', mock.registers[0x08] == 0xB0)
rtc.write_register(0x09, 0x00)
check_true('write_register_cfg2', mock.registers[0x09] == 0xA0)
rtc.write_register(0x07, 0x5A)
check_true('write_register_plain', mock.registers[0x07] == 0x5A and rtc.read_register(0x07) == 0x5A)
check_true('register_range', raises(lambda: rtc.read_register(0x0A)) and raises(lambda: rtc.write_register(0x22, 1)))

print('===DONE: %d passed, %d failed===' % (passed, failed))
