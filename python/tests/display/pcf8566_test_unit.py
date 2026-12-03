"""Unit test for the PCF8566 driver — mocked I²C, no hardware."""

import sys

from periph.connection.i2c_mock import I2CConnectionMock
from periph.chips.display.pcf8566 import PCF8566Minimal, PCF8566Full, SEVEN_SEG, SEG_DP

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


def check_raises(label, fn):
    try:
        fn()
        check_true(label, False)
    except ValueError:
        check_true(label, True)


# --- Minimal ---------------------------------------------------------------
conn = I2CConnectionMock()
lcd = PCF8566Minimal(conn)
check_true('init_single_transaction', len(conn.writes) == 1)
check_true('init_sequence', conn.writes[0] == bytes([0xC8, 0x00] + [0] * 12))

lcd.clear()
check_true('clear_1_4', conn.writes[-1] == bytes([0x00] + [0] * 12))

lcd.write_raw(5, bytes([0xAB, 0xCD]))
check_true('write_raw', conn.writes[-1] == bytes([0x05, 0xAB, 0xCD]))
lcd.write_raw(23, [0x01])
check_true('write_raw_last_column', conn.writes[-1] == bytes([0x17, 0x01]))

n = len(conn.writes)
lcd.write_raw(3, b'')
check_true('write_raw_empty_is_noop', len(conn.writes) == n)
check_raises('write_raw_negative_raises', lambda: lcd.write_raw(-1, b'\x01'))
check_raises('write_raw_24_raises', lambda: lcd.write_raw(24, b'\x01'))

lcd.set_digit_7seg(3, SEVEN_SEG[7])
check_true('set_digit_7seg', conn.writes[-1] == bytes([0x06, 0xE0]))
lcd.set_digit_7seg(11, SEVEN_SEG[8] | SEG_DP)
check_true('set_digit_7seg_dp_last', conn.writes[-1] == bytes([0x16, 0xFF]))
check_raises('set_digit_7seg_12_raises', lambda: lcd.set_digit_7seg(12, 0))
check_true('seven_seg_table', SEVEN_SEG == (0xED, 0x60, 0xA7, 0xE3, 0x6A, 0xCB, 0xCF, 0xE0, 0xEF, 0xEB))

# --- Full ------------------------------------------------------------------
conn = I2CConnectionMock()
lcd = PCF8566Full(conn)
check_true('full_init_sequence', conn.writes[0] == bytes([0xC8, 0x00] + [0] * 12))
check_true('columns_per_byte_default', lcd.columns_per_byte() == 2)

lcd.disable()
check_true('disable', conn.writes[-1] == bytes([0x40]))
lcd.enable()
check_true('enable', conn.writes[-1] == bytes([0x48]))

lcd.set_mode(1, PCF8566Full.BIAS_1_2)
check_true('set_mode_static_half_bias', conn.writes[-1] == bytes([0x4D]))
check_true('columns_per_byte_static', lcd.columns_per_byte() == 8)
lcd.clear()
check_true('clear_static', conn.writes[-1] == bytes([0x00, 0, 0, 0]))
lcd.set_mode(2)
check_true('set_mode_1_2', conn.writes[-1] == bytes([0x4A]))
check_true('columns_per_byte_1_2', lcd.columns_per_byte() == 4)
lcd.clear()
check_true('clear_1_2', conn.writes[-1] == bytes([0x00] + [0] * 6))
lcd.set_mode(3)
check_true('set_mode_1_3', conn.writes[-1] == bytes([0x4B]))
check_true('columns_per_byte_1_3', lcd.columns_per_byte() == 3)
lcd.clear()
check_true('clear_1_3', conn.writes[-1] == bytes([0x00] + [0] * 8))
lcd.set_mode(4, PCF8566Full.BIAS_1_3)
check_true('set_mode_1_4', conn.writes[-1] == bytes([0x48]))
check_raises('set_mode_backplanes_raises', lambda: lcd.set_mode(5))
check_raises('set_mode_bias_raises', lambda: lcd.set_mode(4, 2))

lcd.set_power_saving(True)
check_true('power_saving_on', conn.writes[-1] == bytes([0x58]))
lcd.set_mode(2, 1)
check_true('set_mode_keeps_lp', conn.writes[-1] == bytes([0x5E]))
lcd.disable()
check_true('disable_keeps_lp_mode', conn.writes[-1] == bytes([0x56]))
lcd.enable()
lcd.set_power_saving(False)
check_true('power_saving_off', conn.writes[-1] == bytes([0x4E]))

lcd.set_blink(PCF8566Full.BLINK_1_HZ)
check_true('set_blink', conn.writes[-1] == bytes([0x72]))
lcd.set_blink(PCF8566Full.BLINK_0_5_HZ, alternate_bank=True)
check_true('set_blink_alternate', conn.writes[-1] == bytes([0x77]))
lcd.set_blink(PCF8566Full.BLINK_OFF)
check_true('set_blink_off', conn.writes[-1] == bytes([0x70]))
check_raises('set_blink_raises', lambda: lcd.set_blink(4))

lcd.set_bank(1, 0)
check_true('set_bank_1_0', conn.writes[-1] == bytes([0x7A]))
lcd.set_bank(0, 1)
check_true('set_bank_0_1', conn.writes[-1] == bytes([0x79]))
check_raises('set_bank_raises', lambda: lcd.set_bank(2, 0))

lcd.device_select(5)
check_true('device_select', conn.writes[-1] == bytes([0x65]))
check_raises('device_select_raises', lambda: lcd.device_select(8))

print('===DONE: {} passed, {} failed==='.format(passed, failed))
sys.exit(0 if failed == 0 else 1)
