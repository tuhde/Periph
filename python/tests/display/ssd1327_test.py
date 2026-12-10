import machine
import _testconfig as cfg
from periph.connection.i2c_micropython import I2CConnection
from periph.chips.display.ssd1327 import SSD1327Full
from machine import Pin

passed = 0
failed = 0


def check(label, ok):
    global passed, failed
    if ok:
        print('PASS', label)
        passed += 1
    else:
        print('FAIL', label)
        failed += 1


def run(chip, check):
    """Hardware checks; the SSD1327 is write-only, so the picture is verified by eye (see the demo example)."""
    check('geometry_128x128', chip.width == 128 and chip.height == 128)

    chip.clear()
    for g in range(16):
        chip.draw_rect(g * 8, 0, 8, 128, g, True)
    chip.draw_rect(0, 0, 128, 128)
    chip.draw_line(0, 0, 127, 127, 8)
    chip.show()
    check('framebuffer_pixels', chip.get_pixel(8, 5) == 1 and chip.get_pixel(127, 5) == 15)
    chip.draw_rect(100, 100, 20, 20, 15, True)
    chip.show_region(100, 100, 20, 20)

    chip.set_contrast(0x40)
    chip.set_contrast(0x7F)
    chip.set_invert(True)
    chip.set_invert(False)
    chip.set_all_on(1)
    chip.set_all_on(2)
    chip.set_all_on(0)
    chip.set_flip(True, True)
    chip.set_flip(False, False)
    chip.set_start_line(16)
    chip.set_start_line(0)
    chip.set_display_offset(0)
    chip.set_multiplex(128)
    chip.set_clock(1, 0)
    chip.set_phase_length(4, 7)
    chip.set_second_precharge(False, 4)
    chip.set_precharge_voltage(5)
    chip.set_vcomh(5)
    chip.set_gray_table([1, 2, 3, 4, 6, 8, 10, 12, 14, 16, 18, 20, 22, 24, 28])
    chip.set_gray_table(None)
    chip.set_command_lock(False)
    chip.set_scroll_horizontal(True, 0, 127, 0)
    chip.scroll_start()
    chip.scroll_stop()
    chip.sleep()
    chip.wake()
    chip.show()
    check('commands_accepted', True)

try:
    i2c = machine.I2C(cfg.I2C_ID, sda=Pin(cfg.SDA), scl=Pin(cfg.SCL), freq=cfg.FREQ)
    chip = SSD1327Full(I2CConnection(i2c, cfg.ADDR))
    run(chip, check)
except Exception as e:
    print('FAIL exception: {}'.format(e))
    failed += 1
print('===DONE: {} passed, {} failed==='.format(passed, failed))
