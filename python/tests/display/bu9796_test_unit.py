"""Unit test for the BU9796 — runs without hardware using the I2C mock.

Verifies the start sequence, the C bit on command and data transfers, the
shadow RAM, the ICSET/EVRSET/DISCTL/MODESET/APCTL encodings, the register
read selection and the argument checks by observing what the driver
writes to the mock.
"""

import periph.chips.display.bu9796 as bu9796
from periph.connection.i2c_mock import I2CConnectionMock
from periph.chips.display.bu9796 import (
    BU9796Minimal, BU9796Full, I2C_ADDRESS, SEGMENTS, COMMONS,
)

bu9796._WAIT_FACTOR = 0.0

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


def expect_value_error(label, fn):
    try:
        fn()
        check_true(label, False)
    except ValueError:
        check_true(label, True)


check_true('constants', I2C_ADDRESS == 0x3E and SEGMENTS == 15 and COMMONS == 8)

conn = I2CConnectionMock()
lcd = BU9796Minimal(conn)
check_true('init_sequence', conn.writes[0] == bytes([0xF2, 0xE2, 0xC0, 0xFC, 0x00]) + bytes(15))
check_true('init_display_on', conn.writes[1] == bytes([0xF5]))
check_true('init_two_writes', len(conn.writes) == 2)

lcd.set_segment(3, 5)
check_true('set_segment_on', conn.writes[-1] == bytes([0x03, 0x20]))
lcd.set_segment(3, 0)
check_true('set_segment_accumulates', conn.writes[-1] == bytes([0x03, 0x21]))
lcd.set_segment(3, 5, False)
check_true('set_segment_off', conn.writes[-1] == bytes([0x03, 0x01]))
lcd.set_segment(14, 7)
check_true('set_segment_last', conn.writes[-1] == bytes([0x0E, 0x80]))
expect_value_error('set_segment_seg_range', lambda: lcd.set_segment(15, 0))
expect_value_error('set_segment_com_range', lambda: lcd.set_segment(0, 8))
expect_value_error('set_segment_negative', lambda: lcd.set_segment(-1, 0))

lcd.update()
check_true('update', conn.writes[-1] == bytes([0x00, 0, 0, 0, 0x01] + [0] * 10 + [0x80]))

lcd.write_raw(13, bytes([0xAA, 0x55]))
check_true('write_raw', conn.writes[-1] == bytes([0x0D, 0xAA, 0x55]))
lcd.update()
check_true('write_raw_updates_shadow', conn.writes[-1][14:16] == bytes([0xAA, 0x55]))
expect_value_error('write_raw_overflow', lambda: lcd.write_raw(14, bytes([1, 2])))
expect_value_error('write_raw_address', lambda: lcd.write_raw(15, b''))
expect_value_error('write_raw_negative', lambda: lcd.write_raw(-1, b'\x00'))

lcd.clear()
check_true('clear', conn.writes[-1] == bytes([0x00]) + bytes(15))
lcd.update()
check_true('clear_resets_shadow', conn.writes[-1] == bytes([0x00]) + bytes(15))

conn = I2CConnectionMock()
full = BU9796Full(conn)
check_true('full_init_sequence', conn.writes[0] == bytes([0xF2, 0xE2, 0xC0, 0xFC, 0x00]) + bytes(15))

full.display_off()
check_true('display_off', conn.writes[-1] == bytes([0xF4]))
full.display_on()
check_true('display_on', conn.writes[-1] == bytes([0xF5]))
full.set_inversion(True)
check_true('line_inversion_keeps_display', conn.writes[-1] == bytes([0xF1]))
full.display_off()
check_true('display_off_keeps_line_inversion', conn.writes[-1] == bytes([0xF0]))
full.set_inversion(False)
check_true('frame_inversion', conn.writes[-1] == bytes([0xF4]))
full.display_on()

full.set_contrast(0)
check_true('contrast_0', conn.writes[-1] == bytes([0xC0]))
full.set_contrast(31)
check_true('contrast_31', conn.writes[-1] == bytes([0xDF]))
expect_value_error('contrast_range', lambda: full.set_contrast(32))
expect_value_error('contrast_negative', lambda: full.set_contrast(-1))

full.set_duty(False)
check_true('duty_quarter', conn.writes[-1] == bytes([0xFD]))
full.set_duty(True)
check_true('duty_eighth', conn.writes[-1] == bytes([0xFC]))

expected_rates = {80: (0xE2, 0xFC), 71: (0xE6, 0xFC), 64: (0xEA, 0xFC), 50: (0xEE, 0xFC),
                  233: (0xE2, 0xFE), 197: (0xE6, 0xFE), 160: (0xEA, 0xFE), 122: (0xEE, 0xFE)}
ok = True
for hz, wire in expected_rates.items():
    full.set_frame_rate(hz)
    ok = ok and conn.writes[-1] == bytes(wire)
check_true('frame_rates', ok)
full.set_duty(False)
check_true('duty_keeps_frsel', conn.writes[-1] == bytes([0xFF]))
full.set_duty(True)
expect_value_error('frame_rate_invalid', lambda: full.set_frame_rate(100))

full.all_pixels('on')
check_true('all_pixels_on', conn.writes[-1] == bytes([0xFA]))
full.all_pixels('off')
check_true('all_pixels_off', conn.writes[-1] == bytes([0xF9]))
full.all_pixels('normal')
check_true('all_pixels_normal', conn.writes[-1] == bytes([0xF8]))
expect_value_error('all_pixels_invalid', lambda: full.all_pixels('blink'))

conn.queue_read(bytes([0x4A]))
check_true('read_register_1_value', full.read_register(1) == 0x4A)
check_true('read_register_1_select', conn.writes[-1] == bytes([0x8F]))
conn.queue_read(bytes([0x24]))
check_true('read_register_2_value', full.read_register(2) == 0x24)
check_true('read_register_2_select', conn.writes[-1] == bytes([0x90]))
expect_value_error('read_register_invalid', lambda: full.read_register(3))

full.set_segment(7, 2)
check_true('get_pixel_set', full.get_pixel(7, 2))
check_true('get_pixel_clear', not full.get_pixel(7, 3))
n = len(conn.writes)
full.get_pixel(0, 0)
check_true('get_pixel_no_bus', len(conn.writes) == n)
expect_value_error('get_pixel_range', lambda: full.get_pixel(15, 0))

full.set_inversion(True)
full.set_frame_rate(122)
full.set_duty(False)
full.software_reset()
check_true('software_reset', conn.writes[-1] == bytes([0xF2]))
full.display_on()
check_true('reset_restores_frame_inversion', conn.writes[-1] == bytes([0xF5]))
full.set_duty(False)
check_true('reset_restores_frsel', conn.writes[-1] == bytes([0xFD]))
check_true('reset_keeps_shadow', full.get_pixel(7, 2))

print('===DONE: %d passed, %d failed===' % (passed, failed))
