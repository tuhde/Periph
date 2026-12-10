import machine
import _testconfig as cfg
from periph.connection.i2c_micropython import I2CConnection
from periph.chips.display.sh1107 import SH1107Full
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
    """Hardware checks; the picture is verified by eye (see the demo example)."""
    check('geometry_128x128', chip.width == 128 and chip.height == 128)

    s = chip.read_status()
    check('status_not_busy', not s & 0x80)
    check('status_display_on', not s & 0x40)
    check('status_chip_id', s & 0x3F == 0x07)

    chip.sleep()
    check('sleep_sets_off_bit', bool(chip.read_status() & 0x40))
    chip.wake()
    check('wake_clears_off_bit', not chip.read_status() & 0x40)

    # RAM read-back: draw, show, read pages 0 and 3 back and compare with the framebuffer.
    chip.fill(False)
    chip.draw_line(0, 0, 31, 7)
    chip.draw_line(0, 31, 31, 24)
    chip.draw_rect(40, 4, 20, 20)
    chip.show()
    match0 = match3 = True
    for half in range(2):
        ram = chip.read_page(0, half * 32, 32)
        for x in range(32):
            expected = sum(1 << b for b in range(8) if chip.get_pixel(half * 32 + x, b))
            match0 = match0 and ram[x] == expected
        ram = chip.read_page(3, half * 32, 32)
        for x in range(32):
            expected = sum(1 << b for b in range(8) if chip.get_pixel(half * 32 + x, 24 + b))
            match3 = match3 and ram[x] == expected
    check('ram_readback_page0', match0)
    check('ram_readback_page3', match3)

    chip.set_contrast(0x40)
    chip.set_contrast(0x80)
    chip.set_invert(True)
    chip.set_invert(False)
    chip.set_all_on(True)
    chip.set_all_on(False)
    chip.set_flip(True, True)
    chip.set_flip(False, False)
    chip.set_start_line(16)
    chip.set_start_line(0)
    chip.set_display_offset(0)
    chip.set_multiplex(128)
    chip.set_clock(1, 5)
    chip.set_precharge(2, 2)
    chip.set_vcom_deselect(0x35)
    chip.set_dcdc(True, 0)
    chip.set_addressing_mode('vertical')
    chip.show()
    chip.set_addressing_mode('page')
    chip.show_page(0)
    chip.show()
    check('commands_accepted', not chip.read_status() & 0x80)


try:
    i2c = machine.I2C(cfg.I2C_ID, sda=Pin(cfg.SDA), scl=Pin(cfg.SCL), freq=cfg.FREQ)
    chip = SH1107Full(I2CConnection(i2c, cfg.ADDR))
    run(chip, check)
except Exception as e:
    print('FAIL exception: {}'.format(e))
    failed += 1
print('===DONE: {} passed, {} failed==='.format(passed, failed))
