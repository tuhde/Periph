import _testconfig as cfg
from machine import SPI, Pin
from periph.connection.display_micropython import DisplayConnection
from periph.connection.input_pin import MicroPythonPin
from periph.connection.output_pin import MicroPythonOutputPin
from periph.chips.display.ili9488 import ILI9488Full

spi = SPI(getattr(cfg, 'SPI_ID', 0), baudrate=20000000, polarity=0, phase=0)
cs = MicroPythonOutputPin(getattr(cfg, 'DISPLAY_CS', 17))
dc = MicroPythonOutputPin(getattr(cfg, 'DISPLAY_DC', 20))
res = MicroPythonOutputPin(getattr(cfg, 'DISPLAY_RES', 21))
bl = MicroPythonOutputPin(getattr(cfg, 'DISPLAY_BL', 22))
connection = DisplayConnection(spi, cs, dc, res, None, bl=bl)
chip = ILI9488Full(connection)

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


def rejects(fn):
    try:
        fn()
    except ValueError:
        return True
    return False


def run(chip):
    """Smoke checks; the panel picture is verified by eye (see the demo example)."""
    check('geometry_320x480', chip.width == 320 and chip.height == 480)
    chip.set_rotation(1)
    check('rotation_swaps_size', chip.width == 480 and chip.height == 320)
    chip.set_rotation(0)
    check('color565', chip.color565(255, 0, 0) == ILI9488Full.RED)
    check('window_outside_rejected', rejects(lambda: chip.begin_pixels(0, 0, 321, 1)))
    try:
        chip.fill(ILI9488Full.BLUE)
        chip.fill_rect(10, 10, 40, 30, ILI9488Full.RED)
        chip.draw_line(0, 0, 319, 479, ILI9488Full.WHITE)
        chip.draw_rect(20, 60, 50, 40, ILI9488Full.GREEN)
        chip.blit(5, 5, 4, 4, bytes(32))
        chip.begin_pixels(100, 100, 8, 8)
        chip.write_pixels(bytes(128))
        chip.end_pixels()
        chip.set_scroll_area(0, 0)
        chip.scroll(10)
        chip.scroll_off()
        chip.set_partial_area(0, 99)
        chip.partial_off()
        chip.set_idle(True)
        chip.set_idle(False)
        chip.set_dot_inversion(1)
        chip.set_brightness(255)
        chip.set_frame_rate()
        chip.sleep()
        chip.wake()
        chip.display_off()
        chip.display_on()
        check('commands_accepted', True)
    except Exception as e:  # noqa: BLE001
        print('command failed:', e)
        check('commands_accepted', False)
    print('===DONE: %d passed, %d failed===' % (passed, failed))


run(chip)
