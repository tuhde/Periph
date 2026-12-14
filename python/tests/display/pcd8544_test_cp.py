import board
import busio
import digitalio
from periph.connection.display_circuitpython import DisplayConnection
from periph.connection.output_pin import CircuitPythonOutputPin
from periph.chips.display.pcd8544 import PCD8544Full


def _out(pin):
    p = digitalio.DigitalInOut(pin)
    p.direction = digitalio.Direction.OUTPUT
    return p


def _in(pin):
    p = digitalio.DigitalInOut(pin)
    p.direction = digitalio.Direction.INPUT
    return p


spi = busio.SPI(board.SCK, MOSI=board.MOSI)
cs = CircuitPythonOutputPin(_out(board.D10))
dc = CircuitPythonOutputPin(_out(board.D9))
res = CircuitPythonOutputPin(_out(board.D8))
connection = DisplayConnection(spi, cs, dc, res, None)
chip = PCD8544Full(connection)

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
    check('geometry_84x48', chip.WIDTH == 84 and chip.HEIGHT == 48)
    chip.draw_rect(0, 0, 84, 48)
    check('framebuffer_readback', chip.get_pixel(0, 0) and not chip.get_pixel(5, 5))
    check('contrast_range_rejected', rejects(lambda: chip.set_contrast(91)))
    check('bias_range_rejected', rejects(lambda: chip.set_bias(8)))
    try:
        chip.show()
        chip.draw_line(0, 0, 83, 47)
        chip.show_page(0)
        chip.set_contrast(70)
        chip.set_contrast(60)
        chip.set_bias(4)
        chip.set_bias(3)
        chip.set_temp_coefficient(2)
        chip.set_temp_coefficient(0)
        chip.set_invert(True)
        chip.set_invert(False)
        chip.set_all_on(True)
        chip.set_all_on(False)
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
