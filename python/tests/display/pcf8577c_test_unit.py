"""Unit test for the PCF8577C driver — mocked I²C, no hardware."""

import sys

from periph.connection.i2c_mock import I2CConnectionMock
from periph.chips.display.pcf8577c import PCF8577CMinimal, PCF8577CFull, I2C_ADDRESS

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


check_true('i2c_address', I2C_ADDRESS == 0x3A)

# --- Minimal ---------------------------------------------------------------
conn = I2CConnectionMock()
lcd = PCF8577CMinimal(conn)
check_true('init_single_transaction', len(conn.writes) == 1)
check_true('init_sequence', conn.writes[0] == bytes([0x00, 0, 0, 0, 0]))

lcd.write_segments(0x80000001)
check_true('write_segments', conn.writes[-1] == bytes([0x00, 0x01, 0x00, 0x00, 0x80]))
lcd.write_segments(0x04030201)
check_true('write_segments_byte_order', conn.writes[-1] == bytes([0x00, 0x01, 0x02, 0x03, 0x04]))
lcd.write_segments(0x1FFFFFFFF)
check_true('write_segments_masks_32_bit', conn.writes[-1] == bytes([0x00, 0xFF, 0xFF, 0xFF, 0xFF]))

lcd.clear()
check_true('clear', conn.writes[-1] == bytes([0x00, 0, 0, 0, 0]))
lcd.set_segment(1)
check_true('set_segment_1', conn.writes[-1] == bytes([0x00, 0x01, 0, 0, 0]))
lcd.set_segment(32)
check_true('set_segment_keeps_others', conn.writes[-1] == bytes([0x00, 0x01, 0, 0, 0x80]))
lcd.set_segment(9)
check_true('set_segment_9', conn.writes[-1] == bytes([0x00, 0x01, 0x01, 0, 0x80]))
lcd.set_segment(1, False)
check_true('set_segment_off', conn.writes[-1] == bytes([0x00, 0x00, 0x01, 0, 0x80]))
check_raises('set_segment_0_raises', lambda: lcd.set_segment(0))
check_raises('set_segment_33_raises', lambda: lcd.set_segment(33))

lcd.write_raw(b'\xAA')
check_true('write_raw_one_byte', conn.writes[-1] == bytes([0x00, 0xAA]))
lcd.set_segment(2)
check_true('write_raw_updates_shadow', conn.writes[-1] == bytes([0x00, 0xAA, 0x01, 0, 0x80]))
lcd.write_raw([1, 2, 3, 4])
check_true('write_raw_four_bytes', conn.writes[-1] == bytes([0x00, 1, 2, 3, 4]))
check_raises('write_raw_empty_raises', lambda: lcd.write_raw(b''))
check_raises('write_raw_five_raises', lambda: lcd.write_raw(bytes(5)))
check_true('segments_constant', PCF8577CMinimal.SEGMENTS == 32)

# --- Full: direct drive ----------------------------------------------------
conn = I2CConnectionMock()
lcd = PCF8577CFull(conn)
check_true('full_init_sequence', conn.writes == [bytes([0x00, 0, 0, 0, 0])])
lcd.write_segments(0x00000003)
check_true('full_write_segments', conn.writes[-1] == bytes([0x00, 0x03, 0, 0, 0]))

lcd.write_bank(1, 0x0000FF00)
check_true('write_bank_b', conn.writes[-1] == bytes([0x01, 0x00, 0xFF, 0x00, 0x00]))
lcd.write_bank(0, 0x01020304)
check_true('write_bank_a', conn.writes[-1] == bytes([0x00, 0x04, 0x03, 0x02, 0x01]))
check_raises('write_bank_2_raises', lambda: lcd.write_bank(2, 0))

n = len(conn.writes)
lcd.show_bank(1)
check_true('show_bank_b_control_only', conn.writes[-1] == bytes([0x40]) and len(conn.writes) == n + 1)
lcd.write_bank(0, 0x11)
check_true('write_bank_keeps_displayed_bank', conn.writes[-1] == bytes([0x40, 0x11, 0, 0, 0]))
lcd.write_bank(1, 0x22)
check_true('write_bank_b_while_b_shown', conn.writes[-1] == bytes([0x41, 0x22, 0, 0, 0]))
lcd.set_segment(1)
check_true('set_segment_targets_displayed_bank', conn.writes[-1] == bytes([0x41, 0x23, 0, 0, 0]))
lcd.show_bank(0)
check_true('show_bank_a_control_only', conn.writes[-1] == bytes([0x00]))
check_raises('show_bank_2_raises', lambda: lcd.show_bank(2))

lcd.write_raw(b'\x5A')
check_true('full_write_raw_bank_a', conn.writes[-1] == bytes([0x00, 0x5A]))

# --- Full: duplex ----------------------------------------------------------
conn = I2CConnectionMock()
lcd = PCF8577CFull(conn)
lcd.set_mode(True)
check_true('set_mode_duplex', conn.writes[-1] == bytes([0x80]) and len(conn.writes) == 2)
lcd.write_duplex(0x04030201, 0x08070605)
check_true('write_duplex', conn.writes[-1] == bytes([0x80, 0x01, 0x05, 0x02, 0x06, 0x03, 0x07, 0x04, 0x08]))
lcd.set_segment_duplex(1, 2)
check_true('set_segment_duplex_bp2', conn.writes[-1] == bytes([0x80, 0x01, 0x05, 0x02, 0x06, 0x03, 0x07, 0x04, 0x08]))
lcd.set_segment_duplex(1, 2, False)
check_true('set_segment_duplex_off', conn.writes[-1] == bytes([0x80, 0x01, 0x04, 0x02, 0x06, 0x03, 0x07, 0x04, 0x08]))
lcd.set_segment_duplex(32, 1)
check_true('set_segment_duplex_32', conn.writes[-1][-2] == 0x84 and conn.writes[-1][-1] == 0x08)
check_raises('set_segment_duplex_bp3_raises', lambda: lcd.set_segment_duplex(1, 3))
check_raises('set_segment_duplex_0_raises', lambda: lcd.set_segment_duplex(0, 1))
lcd.write_segments(0x0000000F)
check_true('duplex_write_segments_is_bp1', conn.writes[-1] == bytes([0x80, 0x0F, 0x04, 0x00, 0x06, 0x00, 0x07, 0x00, 0x08]))
lcd.write_bank(1, 0)
check_true('duplex_write_bank_is_bp2', conn.writes[-1] == bytes([0x80, 0x0F, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00]))
lcd.set_mode(False)
check_true('set_mode_direct', conn.writes[-1] == bytes([0x00]))

# write_duplex in direct drive stores both banks
conn = I2CConnectionMock()
lcd = PCF8577CFull(conn)
lcd.write_duplex(0x01, 0x02)
check_true('write_duplex_direct_two_transfers',
           conn.writes[1:] == [bytes([0x00, 0x01, 0, 0, 0]), bytes([0x01, 0x02, 0, 0, 0])])

# --- Full: cascade, raw, expander ------------------------------------------
conn = I2CConnectionMock()
lcd = PCF8577CFull(conn)
n = len(conn.writes)
lcd.set_subaddress(5)
check_true('set_subaddress_no_bus_access', len(conn.writes) == n)
lcd.write_segments(0x01)
check_true('subaddress_in_control_byte', conn.writes[-1] == bytes([0x28, 0x01, 0, 0, 0]))
lcd.show_bank(1)
check_true('subaddress_with_bank', conn.writes[-1] == bytes([0x68]))
check_raises('subaddress_8_raises', lambda: lcd.set_subaddress(8))
check_raises('subaddress_negative_raises', lambda: lcd.set_subaddress(-1))

conn = I2CConnectionMock()
lcd = PCF8577CFull(conn)
lcd.write_raw_at(0x13, b'\x01\x02\x03')
check_true('write_raw_at', conn.writes[-1] == bytes([0x13, 0x01, 0x02, 0x03]))
lcd.show_bank(1)
lcd.write_raw_at(0x3F, b'\xFF')
check_true('write_raw_at_keeps_bank', conn.writes[-1] == bytes([0x7F, 0xFF]))
lcd.write_raw_at(0x08, b'')
check_true('write_raw_at_control_only', conn.writes[-1] == bytes([0x48]))
check_raises('write_raw_at_64_raises', lambda: lcd.write_raw_at(64, b'\x00'))
lcd.show_bank(0)
lcd.output_expander(0xA5A5A5A5)
check_true('output_expander', conn.writes[-1] == bytes([0x00, 0xA5, 0xA5, 0xA5, 0xA5]))

print('===DONE: {} passed, {} failed==='.format(passed, failed))
sys.exit(0 if failed == 0 else 1)
