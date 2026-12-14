import _testconfig as cfg
from machine import SPI, Pin
from periph.connection.display_micropython import DisplayConnection
from periph.connection.input_pin import MicroPythonPin
from periph.connection.output_pin import MicroPythonOutputPin
from periph.chips.display.uc1701 import NT7534Full, UC1701Full

spi = SPI(getattr(cfg, 'SPI_ID', 0), baudrate=4000000, polarity=0, phase=0)
cs = MicroPythonOutputPin(getattr(cfg, 'DISPLAY_CS', 17))
dc = MicroPythonOutputPin(getattr(cfg, 'DISPLAY_DC', 20))
res = MicroPythonOutputPin(getattr(cfg, 'DISPLAY_RES', 21))
connection = DisplayConnection(spi, cs, dc, res, None)
CHIP = getattr(cfg, 'UC1701_CHIP', 'uc1701')   # or 'nt7534'
chip = (NT7534Full if CHIP == 'nt7534' else UC1701Full)(connection)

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
    width = chip.width
    check('geometry', width == (128 if CHIP == 'nt7534' else 102) and chip.height == 64)
    chip.draw_rect(0, 0, width, 64)
    check('framebuffer_readback', chip.get_pixel(0, 0) and not chip.get_pixel(5, 5))
    check('contrast_range_rejected', rejects(lambda: chip.set_contrast(64)))
    check('ratio_rejected', rejects(lambda: chip.set_resistor_ratio(8)))
    try:
        chip.show()
        chip.draw_line(0, 0, width - 1, 63)
        chip.show_page(0)
        chip.write_icons(bytes(width))
        chip.set_contrast(30)
        chip.set_resistor_ratio(5)
        chip.set_bias(7)
        chip.set_bias(9)
        if CHIP == 'nt7534':
            chip.set_n_line(13)
            chip.set_n_line(0)
            chip.set_resistor_ratio(4)
            chip.set_contrast(32)
        else:
            chip.set_temp_compensation(-0.05)
            chip.set_temp_compensation(-0.11)
            chip.set_contrast(16)
            chip.set_resistor_ratio(7)
        chip.set_invert(True)
        chip.set_invert(False)
        chip.set_all_on(True)
        chip.set_all_on(False)
        chip.set_flip(True, True)
        chip.set_flip(False, False)
        chip.set_start_line(16)
        chip.set_start_line(0)
        chip.set_display(False)
        chip.set_display(True)
        chip.sleep()
        chip.wake()
        chip.refresh()
        check('commands_accepted', True)
    except Exception as e:  # noqa: BLE001
        print('command failed:', e)
        check('commands_accepted', False)
    print('===DONE: %d passed, %d failed===' % (passed, failed))

run(chip)
