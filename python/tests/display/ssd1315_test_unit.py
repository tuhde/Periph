"""Unit test for the SSD1315 driver — mocked I²C and display connections, no hardware."""

from periph.chips.display.ssd1315 import SSD1315Full, SSD1315Minimal, SSD1315SpiFull, SSD1315SpiMinimal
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
lcd = SSD1315Minimal(c)
check_true('geometry_128x64', lcd.width == 128 and lcd.height == 64)
SETUP = bytes((0x00, 0xAE, 0xD5, 0x80, 0xA8, 0x3F, 0xD3, 0x00, 0x40, 0x8D, 0x14, 0x20, 0x02, 0xA0, 0xC0,
               0xDA, 0x12, 0x81, 0x7F, 0xD9, 0x22, 0xDB, 0x20, 0xA4, 0xA6))
check_true('init_setup_stream_external_iref', c.writes[0] == SETUP)
o = I2CConnectionMock()
SSD1315Minimal(o, 128, 64, True)
check_true('external_vcc_pump_off', o.writes[0][9:11] == bytes((0x8D, 0x10)))
for label, iref, byte in (('internal_iref_19ua', 0, 0x10), ('internal_iref_30ua', 1, 0x30)):
    o = I2CConnectionMock()
    SSD1315Minimal(o, 128, 64, False, iref)
    check_true(label, o.writes[0][-4:] == bytes((0xAD, byte, 0xA4, 0xA6)))
check_true('internal_iref_invalid', raises(ValueError, lambda: SSD1315Minimal(I2CConnectionMock(), 128, 64, False, 2)))

# ---- Full: inherited SSD1306 behaviour --------------------------------------------
fc = I2CConnectionMock()
full = SSD1315Full(fc)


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
    check_true(label, raises(ValueError, lambda: SSD1315Minimal(I2CConnectionMock(), *args)))
o = I2CConnectionMock()
SSD1315Minimal(o, 128, 32)
check_true('height_32_multiplex', o.writes[0][4] == 0xA8 and o.writes[0][5] == 0x1F)
check_true('init_clears_8_pages', len(o.writes) == 1 + 8 * 6 + 1)
check_true('init_display_on_last', o.writes[-1] == bytes((0x00, 0xAF)))

# ---- Full: overridden commands ----------------------------------------------------
cmd('contrast', lambda: full.set_contrast(0x55), (0x81, 0x55))
cmd('contrast_zero_raised_to_1', lambda: full.set_contrast(0), (0x81, 0x01))
cmd('precharge_dclk_units', lambda: full.set_precharge(4, 10), (0xD9, 0x52))
cmd('precharge_odd_rounds_up', lambda: full.set_precharge(3, 5), (0xD9, 0x32))
cmd('precharge_max', lambda: full.set_precharge(30, 30), (0xD9, 0xFF))
cmd('vcomh_masked', lambda: full.set_vcomh(0xFF), (0xDB, 0x30))
cmd('charge_pump_7v5', lambda: full.set_charge_pump(True), (0x8D, 0x14))
cmd('charge_pump_8v5', lambda: full.set_charge_pump(True, 8.5), (0x8D, 0x94))
cmd('charge_pump_9v', lambda: full.set_charge_pump(True, 9.0), (0x8D, 0x95))
cmd('charge_pump_off', lambda: full.set_charge_pump(False, 9.0), (0x8D, 0x10))
check_true('charge_pump_bad_voltage', raises(ValueError, lambda: full.set_charge_pump(True, 8.0)))
cmd('scroll_h_right', lambda: full.set_scroll_horizontal(True, 0, 7, 7), (0x26, 0x00, 0, 7, 7, 0x00, 0x7F))
cmd('scroll_h_left_window', lambda: full.set_scroll_horizontal(False, 1, 3, 4, 8, 120), (0x27, 0x00, 1, 4, 3, 8, 120))
cmd('scroll_diagonal', lambda: full.set_scroll_vertical(True, 0, 7, 6, 5), (0x29, 0x01, 0, 6, 7, 5, 0x00, 0x7F))
cmd('scroll_diagonal_left_window', lambda: full.set_scroll_vertical(False, 2, 4, 0, 1, 0, 4, 100), (0x2A, 0x00, 2, 0, 4, 1, 4, 100))
cmd('scroll_area', lambda: full.set_scroll_area(8, 40), (0xA3, 8, 40))
cmd('scroll_start', full.scroll_start, (0x2F,))
check_true('show_raises_while_scrolling', raises(RuntimeError, full.show))
full.scroll_stop()

# ---- Full: new commands -----------------------------------------------------------
cmd('iref_internal_19', lambda: full.set_internal_iref(True), (0xAD, 0x10))
cmd('iref_internal_30', lambda: full.set_internal_iref(True, 30), (0xAD, 0x30))
cmd('iref_external', lambda: full.set_internal_iref(False), (0xAD, 0x00))
cmd('content_scroll_left', lambda: full.scroll_content(False, 2, 5, 8, 120), (0x2D, 0x00, 2, 0x01, 5, 8, 120))
cmd('content_scroll_right', lambda: full.scroll_content(True, 0, 7, 0, 127), (0x2C, 0x00, 0, 0x01, 7, 0, 127))
cmd('fade_fade', lambda: full.set_fade('fade', 3), (0x23, 0x23))
cmd('fade_blink', lambda: full.set_fade('blink', 15), (0x23, 0x3F))
cmd('fade_off', lambda: full.set_fade('off'), (0x23, 0x00))
check_true('fade_bad_mode', raises(ValueError, lambda: full.set_fade('flash')))
cmd('zoom_on', lambda: full.set_zoom(True), (0xD6, 0x01))
cmd('zoom_off', lambda: full.set_zoom(False), (0xD6, 0x00))
full.set_com_config(False)
check_true('zoom_needs_alternative_com', raises(RuntimeError, lambda: full.set_zoom(True)))
full.set_com_config(True)
cmd('zoom_after_alternative_com', lambda: full.set_zoom(True), (0xD6, 0x01))
s32 = I2CConnectionMock()
f32 = SSD1315Full(s32, 128, 32)
check_true('zoom_32_rows_sequential_raises', raises(RuntimeError, lambda: f32.set_zoom(True)))

# ---- SPI --------------------------------------------------------------------------
sm = DisplayConnectionMock()
spi = SSD1315SpiMinimal(sm, 128, 64, False, 1)
cmds = [e[1] for e in sm.events if e[0] == 'command']
check_true('spi_reset_first', sm.events[0] == ('reset',))
check_true('spi_setup_stream_bytes', bytes(cmds[:26]) == SETUP[1:] [:22] + bytes((0xAD, 0x30, 0xA4, 0xA6)))
check_true('spi_display_on_last_command', cmds[-1] == 0xAF)
sm2 = DisplayConnectionMock()
sf2 = SSD1315SpiFull(sm2)
sf2.set_zoom(True)
check_true('spi_full_zoom', [e[1] for e in sm2.events[-2:]] == [0xD6, 0x01])

print('===DONE: {} passed, {} failed==='.format(passed, failed))
