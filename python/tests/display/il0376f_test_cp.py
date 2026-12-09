import board
import busio
import digitalio
from periph.connection.display_circuitpython import DisplayConnection
from periph.connection.input_pin import CircuitPythonPin
from periph.connection.output_pin import CircuitPythonOutputPin
from periph.chips.display.il0376f import IL0376FFull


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
busy = CircuitPythonPin(_in(board.D7))
connection = DisplayConnection(spi, cs, dc, res, busy)
# The chip has no OTP waveform; an all-zero placeholder drives nothing (replace with the vendor LUTs).
WAVEFORM = bytes(120)
chip = IL0376FFull(connection, WAVEFORM)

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


def run(chip):
    """Smoke checks; needs a panel: show() waits for the real refresh."""
    chip.clear()
    chip.set_pixel(1, 1, IL0376FFull.BLACK)
    check('pixel_black_readback', chip.get_pixel(1, 1) == IL0376FFull.BLACK)
    chip.set_pixel(3, 1, IL0376FFull.GRAY1)
    check('pixel_gray_readback', chip.get_pixel(3, 1) == IL0376FFull.GRAY1)
    chip.draw_rect(0, 0, chip.width, chip.height, IL0376FFull.BLACK)
    chip.draw_line(0, 0, chip.width - 1, chip.height - 1, IL0376FFull.BLACK)
    check('drawing_accepted', chip.get_pixel(0, 0) == IL0376FFull.BLACK)
    try:
        chip.show()
        check('show_completes', True)
    except Exception as e:  # noqa: BLE001
        print('show failed:', e)
        check('show_completes', False)
    chip.sleep()
    check('sleep_accepted', True)
    print('===DONE: %d passed, %d failed===' % (passed, failed))


run(chip)
