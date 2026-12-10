"""Unit test for the SSD1312 driver — mocked I²C and display connections, no hardware."""

from periph.chips.display.ssd1312 import SSD1312Full, SSD1312Minimal, SSD1312SpiFull, SSD1312SpiMinimal
from periph.connection.display_mock import DisplayConnectionMock
from periph.connection.i2c_mock import I2CConnectionMock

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


def raises(exc, fn):
    try:
        fn()
    except exc:
        return True
    return False


# ---- Minimal: initialization (I²C) ------------------------------------------------
c = I2CConnectionMock()
lcd = SSD1312Minimal(c)
check_true('geometry_128x64', lcd.width == 128 and lcd.height == 64)
SETUP = bytes((0x00, 0xAE, 0xD5, 0x80, 0xA8, 0x3F, 0xD3, 0x00, 0x40, 0x8D, 0x12, 0x20, 0x02, 0xA0, 0xC0,
               0xDA, 0x12, 0x81, 0x7F, 0xD9, 0x22, 0xDB, 0x20, 0xA4, 0xA6))
check_true('init_setup_stream_pump_0x12', c.writes[0] == SETUP)
o = I2CConnectionMock()
SSD1312Minimal(o, 128, 64, True)
check_true('external_vcc_pump_off', o.writes[0][9:11] == bytes((0x8D, 0x10)))
o = I2CConnectionMock()
SSD1312Minimal(o, 128, 64, False, True)
check_true('internal_iref', o.writes[0][-4:] == bytes((0xAD, 0x50, 0xA4, 0xA6)))

# ---- Full: inherited SSD1306 behaviour --------------------------------------------
fc = I2CConnectionMock()
full = SSD1312Full(fc)


def last(conn):
    return conn.writes[-1]


def cmd(label, call, expected):
    call()
    check_true(label, last(fc) == bytes((0x00,) + expected))


cmd('display_off', lambda: full.set_display(False), (0xAE,))
cmd('display_on', lambda: full.set_display(True), (0xAF,))
cmd('invert_on', lambda: full.set_invert(True), (0xA7,))
cmd('flip_both', lambda: full.set_flip(True, True), (0xA1, 0xC8))
cmd('start_line_40', lambda: full.set_start_line(40), (0x68,))
cmd('multiplex_48', lambda: full.set_multiplex(48), (0xA8, 47))
cmd('clock', lambda: full.set_clock(3, 8), (0xD5, 0x82))
cmd('send_command_raw', lambda: full.send_command(0xE3, 0xE3), (0xE3, 0xE3))
full.set_pixel(3, 10)
check_true('get_pixel', full.get_pixel(3, 10) and not full.get_pixel(4, 10))
n0 = len(fc.writes)
full.show()
check_true('show_page_mode_48_writes', len(fc.writes) - n0 == 48)
check_true('show_pixel_page1_col3_bit2', fc.writes[n0 + 6 + 1][1 + 3] == 0x04)
n0 = len(fc.writes)
full.show_page(2)
check_true('show_page_2', fc.writes[n0] == bytes((0x00, 0xB2, 0x00, 0x10)) and len(fc.writes) - n0 == 6)
full.fill(True)
check_true('fill_on', full.get_pixel(0, 0) and full.get_pixel(127, 63))
full.draw_line(0, 0, 9, 9, False)
check_true('draw_line_clears', not full.get_pixel(5, 5))
for label, args in (('invalid_width', (129, 64)), ('invalid_height_multiple', (128, 60)), ('invalid_height_max', (128, 72))):
    check_true(label, raises(ValueError, lambda: SSD1312Minimal(I2CConnectionMock(), *args)))
o = I2CConnectionMock()
SSD1312Minimal(o, 128, 32)
check_true('height_32_multiplex', o.writes[0][4] == 0xA8 and o.writes[0][5] == 0x1F)
check_true('init_clears_8_pages', len(o.writes) == 1 + 8 * 6 + 1)
check_true('init_display_on_last', o.writes[-1] == bytes((0x00, 0xAF)))

# ---- Full: overridden commands ----------------------------------------------------
cmd('contrast', lambda: full.set_contrast(0x55), (0x81, 0x55))
cmd('contrast_zero_raised_to_1', lambda: full.set_contrast(0), (0x81, 0x01))
cmd('precharge_dclk_units', lambda: full.set_precharge(4, 10), (0xD9, 0x52))
cmd('precharge_odd_rounds_up', lambda: full.set_precharge(3, 5), (0xD9, 0x32))
cmd('vcomh_masked', lambda: full.set_vcomh(0xFF), (0xDB, 0x30))
cmd('charge_pump_7v5', lambda: full.set_charge_pump(True), (0x8D, 0x12))
cmd('charge_pump_8v', lambda: full.set_charge_pump(True, 8.0), (0x8D, 0x52))
cmd('charge_pump_9v', lambda: full.set_charge_pump(True, 9.0), (0x8D, 0x72))
cmd('charge_pump_10v', lambda: full.set_charge_pump(True, 10.0), (0x8D, 0x92))
cmd('charge_pump_off', lambda: full.set_charge_pump(False), (0x8D, 0x10))
check_true('charge_pump_bad_voltage', raises(ValueError, lambda: full.set_charge_pump(True, 8.5)))
cmd('seg_config_default', lambda: full.set_com_config(), (0xDA, 0x10))
cmd('seg_config_sequential', lambda: full.set_com_config(False), (0xDA, 0x00))
cmd('seg_config_swap', lambda: full.set_com_config(True, True), (0xDA, 0x30))
cmd('addr_mode_vertical', lambda: full.set_addressing_mode('vertical'), (0x20, 0x01))
n0 = len(fc.writes)
full.show()
check_true('show_vertical_ranges', fc.writes[n0] == bytes((0x00, 0x21, 0, 127, 0x22, 0, 7)))
cmd('addr_mode_seg_page', lambda: full.set_addressing_mode('seg_page'), (0x20, 0x09))
n0 = len(fc.writes)
check_true('show_raises_in_seg_page', raises(RuntimeError, full.show))
check_true('show_page_raises_in_seg_page', raises(RuntimeError, lambda: full.show_page(0)))
check_true('no_traffic_when_refused', len(fc.writes) == n0)
cmd('addr_mode_page', lambda: full.set_addressing_mode('page'), (0x20, 0x02))
check_true('addr_mode_horizontal_raises', raises(ValueError, lambda: full.set_addressing_mode('horizontal')))
n0 = len(fc.writes)
full.show()
check_true('show_page_mode_again', len(fc.writes) - n0 == 48)
n0 = len(fc.writes)
check_true('scroll_horizontal_unsupported', raises(NotImplementedError, lambda: full.set_scroll_horizontal(True, 0, 7, 0)))
check_true('scroll_vertical_unsupported', raises(NotImplementedError, lambda: full.set_scroll_vertical(True, 0, 7, 0, 1)))
check_true('scroll_area_unsupported', raises(NotImplementedError, lambda: full.set_scroll_area(0, 8)))
check_true('scroll_start_unsupported', raises(NotImplementedError, full.scroll_start))
check_true('scroll_stop_unsupported', raises(NotImplementedError, full.scroll_stop))
check_true('unsupported_sends_nothing', len(fc.writes) == n0)

# ---- Full: new commands -----------------------------------------------------------
cmd('iref_internal', lambda: full.set_internal_iref(True), (0xAD, 0x50))
cmd('iref_external', lambda: full.set_internal_iref(False), (0xAD, 0x40))
cmd('command_lock', lambda: full.set_command_lock(True), (0xFD, 0x16))
cmd('command_unlock', lambda: full.set_command_lock(False), (0xFD, 0x12))

# ---- SPI --------------------------------------------------------------------------
sm = DisplayConnectionMock()
spi = SSD1312SpiMinimal(sm, 128, 64, False, True)
cmds = [e[1] for e in sm.events if e[0] == 'command']
check_true('spi_reset_first', sm.events[0] == ('reset',))
check_true('spi_setup_stream_bytes', bytes(cmds[:26]) == SETUP[1:][:22] + bytes((0xAD, 0x50, 0xA4, 0xA6)))
check_true('spi_display_on_last_command', cmds[-1] == 0xAF)
sm2 = DisplayConnectionMock()
sf2 = SSD1312SpiFull(sm2)
sf2.set_command_lock(True)
check_true('spi_full_command_lock', [e[1] for e in sm2.events[-2:]] == [0xFD, 0x16])

print('===DONE: {} passed, {} failed==='.format(passed, failed))
