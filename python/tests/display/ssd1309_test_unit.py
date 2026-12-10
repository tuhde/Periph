"""Unit test for the SSD1309 driver — mocked I²C and display connections, no hardware."""

from periph.chips.display.ssd1309 import SSD1309Full, SSD1309Minimal, SSD1309SpiFull, SSD1309SpiMinimal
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
lcd = SSD1309Minimal(c)
check_true('geometry_128x64', lcd.width == 128 and lcd.height == 64)
SETUP = bytes((0x00, 0xAE, 0xD5, 0x70, 0xA8, 0x3F, 0xD3, 0x00, 0x40, 0x20, 0x02, 0xA0, 0xC0,
               0xDA, 0x12, 0x81, 0x7F, 0xD9, 0x22, 0xDB, 0x34, 0xA4, 0xA6))
check_true('init_setup_stream_no_charge_pump', c.writes[0] == SETUP)
check_true('init_never_sends_8d', all(0x8D not in w for w in c.writes[:1]))
check_true('external_vcc_false_rejected', raises(ValueError, lambda: SSD1309Minimal(I2CConnectionMock(), 128, 64, False)))
check_true('external_vcc_false_rejected_full', raises(ValueError, lambda: SSD1309Full(I2CConnectionMock(), 128, 64, False)))

# ---- Full: inherited SSD1306 behaviour --------------------------------------------
fc = I2CConnectionMock()
full = SSD1309Full(fc)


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
    check_true(label, raises(ValueError, lambda: SSD1309Minimal(I2CConnectionMock(), *args)))
o = I2CConnectionMock()
SSD1309Minimal(o, 128, 32)
check_true('height_32_multiplex', o.writes[0][4] == 0xA8 and o.writes[0][5] == 0x1F)
check_true('init_clears_8_pages', len(o.writes) == 1 + 8 * 6 + 1)
check_true('init_display_on_last', o.writes[-1] == bytes((0x00, 0xAF)))

# ---- Full: overridden commands ----------------------------------------------------
cmd('contrast_inherited', lambda: full.set_contrast(0x00), (0x81, 0x00))
cmd('precharge_inherited', lambda: full.set_precharge(2, 5), (0xD9, 0x52))
cmd('vcomh_masked', lambda: full.set_vcomh(0xFF), (0xDB, 0x3C))
cmd('vcomh_reset_value', lambda: full.set_vcomh(0x34), (0xDB, 0x34))
n0 = len(fc.writes)
full.set_charge_pump(False)
check_true('charge_pump_off_is_noop', len(fc.writes) == n0)
check_true('charge_pump_on_raises', raises(NotImplementedError, lambda: full.set_charge_pump(True)))
check_true('charge_pump_on_sends_nothing', len(fc.writes) == n0)
cmd('scroll_h_right', lambda: full.set_scroll_horizontal(True, 0, 7, 7), (0x26, 0x00, 0, 7, 7, 0x00, 0x00, 0x7F))
cmd('scroll_h_left_window', lambda: full.set_scroll_horizontal(False, 1, 3, 4, 8, 120), (0x27, 0x00, 1, 4, 3, 0x00, 8, 120))
cmd('scroll_diagonal', lambda: full.set_scroll_vertical(True, 0, 7, 6, 5), (0x29, 0x01, 0, 6, 7, 5, 0x00, 0x7F))
cmd('scroll_diagonal_left_window', lambda: full.set_scroll_vertical(False, 2, 4, 0, 1, 0, 4, 100), (0x2A, 0x00, 2, 0, 4, 1, 4, 100))
cmd('scroll_area', lambda: full.set_scroll_area(8, 40), (0xA3, 8, 40))
cmd('scroll_start', full.scroll_start, (0x2F,))
check_true('show_raises_while_scrolling', raises(RuntimeError, full.show))
full.scroll_stop()

# ---- Full: new commands -----------------------------------------------------------
cmd('content_scroll_left', lambda: full.scroll_content(False, 2, 5, 8, 120), (0x2D, 0x00, 2, 0x01, 5, 0x00, 8, 120))
cmd('content_scroll_right', lambda: full.scroll_content(True, 0, 7, 0, 127), (0x2C, 0x00, 0, 0x01, 7, 0x00, 0, 127))
cmd('gpio_output_high', lambda: full.set_gpio(3), (0xDC, 0x03))
cmd('gpio_hiz', lambda: full.set_gpio(0), (0xDC, 0x00))
cmd('command_lock', lambda: full.set_command_lock(True), (0xFD, 0x16))
cmd('command_unlock', lambda: full.set_command_lock(False), (0xFD, 0x12))

# ---- SPI --------------------------------------------------------------------------
sm = DisplayConnectionMock()
spi = SSD1309SpiMinimal(sm)
cmds = [e[1] for e in sm.events if e[0] == 'command']
check_true('spi_reset_first', sm.events[0] == ('reset',))
check_true('spi_setup_stream_bytes', bytes(cmds[:22]) == SETUP[1:])
check_true('spi_display_on_last_command', cmds[-1] == 0xAF)
check_true('spi_external_vcc_false_rejected', raises(ValueError, lambda: SSD1309SpiFull(DisplayConnectionMock(), 128, 64, False)))
sm2 = DisplayConnectionMock()
sf2 = SSD1309SpiFull(sm2)
sf2.set_gpio(2)
check_true('spi_full_gpio', [e[1] for e in sm2.events[-2:]] == [0xDC, 0x02])

print('===DONE: {} passed, {} failed==='.format(passed, failed))
