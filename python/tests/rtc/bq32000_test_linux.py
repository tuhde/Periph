"""Linux hardware test for the BQ32000 — runs against a Raspberry Pi.

Writes and reads back the calendar clock, confirms set_datetime clears the
oscillator-fail flag, and round-trips the century bits, the calibration,
the IRQ level and raw register access. The trickle charger is not enabled.
"""

import os
from periph.connection.i2c_linux import I2CConnection
from periph.chips.rtc.bq32000 import BQ32000Minimal, BQ32000Full, I2C_ADDRESS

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


I2C_BUS = int(os.environ.get('LINUX_I2C_BUS', '1'))
I2C_ADDR = int(os.environ.get('I2C_ADDR', hex(I2C_ADDRESS)), 16)

connection = I2CConnection(I2C_BUS, I2C_ADDR)

rtc = BQ32000Minimal(connection)
check_true('construct_minimal', isinstance(rtc, BQ32000Minimal))

rtc.set_datetime(2026, 11, 28, 6, 12, 0, 0)
year, month, day, weekday, hour, minute, second = rtc.get_datetime()
check_true('datetime_roundtrip_date', (year, month, day, weekday) == (2026, 11, 28, 6))
check_true('datetime_roundtrip_time', (hour, minute) == (12, 0) and second <= 2)

rtc_full = BQ32000Full(connection)
check_true('oscillator_fail_cleared_by_set_datetime', not rtc_full.oscillator_failed())

rtc_full.set_century(True, 1)
check_true('century_roundtrip', rtc_full.get_century() == (True, 1))
check_true('century_keeps_hour', rtc_full.get_datetime()[4] == 12)
rtc_full.set_century(False, 0)

rtc_full.set_calibration(12.2)
check_true('calibration_positive', abs(rtc_full.get_calibration() - 12.207) < 0.01)
rtc_full.set_calibration(-20)
check_true('calibration_negative', abs(rtc_full.get_calibration() + 20.345) < 0.01)
rtc_full.set_calibration(0)

rtc_full.set_irq(False)
check_true('irq_low', (rtc_full.read_register(0x07) & 0xC0) == 0x00)
rtc_full.set_irq(True)
check_true('irq_high', (rtc_full.read_register(0x07) & 0xC0) == 0x80)

rtc_full.disable_trickle_charge()
check_true('trickle_disabled', (rtc_full.read_register(0x09) & 0x0F) == 0x0A
           and not rtc_full.read_register(0x08) & 0x20)

print('===DONE: %d passed, %d failed===' % (passed, failed))
