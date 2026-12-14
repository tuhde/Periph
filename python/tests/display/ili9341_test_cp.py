import board
import busio
import digitalio
from periph.connection.display_circuitpython import DisplayConnection
from periph.connection.output_pin import CircuitPythonOutputPin
from periph.chips.display.ili9341 import ILI9341Full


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
bl = CircuitPythonOutputPin(_out(board.D7))
connection = DisplayConnection(spi, cs, dc, res, None, bl=bl)
chip = ILI9341Full(connection)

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
    check('geometry_240x320', chip.width == 240 and chip.height == 320)
    chip.set_rotation(1)
    check('rotation_swaps_size', chip.width == 320 and chip.height == 240)
    chip.set_rotation(0)
    check('color565', chip.color565(255, 0, 0) == ILI9341Full.RED)
    check('window_outside_rejected', rejects(lambda: chip.begin_pixels(0, 0, 241, 1)))
    try:
        chip.fill(ILI9341Full.BLUE)
        chip.fill_rect(10, 10, 40, 30, ILI9341Full.RED)
        chip.draw_line(0, 0, 239, 319, ILI9341Full.WHITE)
        chip.draw_rect(20, 60, 50, 40, ILI9341Full.GREEN)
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
        chip.set_gamma_curve(1)
        chip.set_brightness(255)
        chip.set_frame_rate(24)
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
