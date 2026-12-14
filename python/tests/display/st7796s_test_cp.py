import board
import busio
import digitalio
from periph.connection.display_circuitpython import DisplayConnection
from periph.connection.output_pin import CircuitPythonOutputPin
from periph.chips.display.st7796s import ST7796SFull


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
chip = ST7796SFull(connection)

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
    check('color565', chip.color565(255, 0, 0) == ST7796SFull.RED)
    check('window_outside_rejected', rejects(lambda: chip.begin_pixels(0, 0, 321, 1)))
    try:
        chip.fill(ST7796SFull.BLUE)
        chip.fill_rect(10, 10, 40, 30, ST7796SFull.RED)
        chip.draw_line(0, 0, 319, 479, ST7796SFull.WHITE)
        chip.draw_rect(20, 60, 50, 40, ST7796SFull.GREEN)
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
