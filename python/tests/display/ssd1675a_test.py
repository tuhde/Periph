import _testconfig as cfg
from machine import SPI, Pin
from periph.connection.display_micropython import DisplayConnection
from periph.connection.input_pin import MicroPythonPin
from periph.connection.output_pin import MicroPythonOutputPin
from periph.chips.display.ssd1675a import SSD1675AFull

spi = SPI(getattr(cfg, 'SPI_ID', 0), baudrate=4000000, polarity=0, phase=0)
cs = MicroPythonOutputPin(getattr(cfg, 'DISPLAY_CS', 17))
dc = MicroPythonOutputPin(getattr(cfg, 'DISPLAY_DC', 20))
res = MicroPythonOutputPin(getattr(cfg, 'DISPLAY_RES', 21))
busy = MicroPythonPin(Pin(getattr(cfg, 'DISPLAY_BUSY', 22), Pin.IN))
connection = DisplayConnection(spi, cs, dc, res, busy, reset_pulse_us=10000)
chip = SSD1675AFull(connection, height=getattr(cfg, 'DISPLAY_HEIGHT', 296))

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
    """Smoke checks; needs a panel: show() waits for the real refresh (several seconds)."""
    chip.clear()
    chip.set_pixel(1, 1, SSD1675AFull.BLACK)
    check('pixel_black_readback', chip.get_pixel(1, 1) == SSD1675AFull.BLACK)
    chip.set_pixel(3, 1, SSD1675AFull.RED)
    check('pixel_red_readback', chip.get_pixel(3, 1) == SSD1675AFull.RED)
    chip.draw_rect(0, 0, chip.width, chip.height, SSD1675AFull.BLACK)
    chip.draw_line(0, 0, chip.width - 1, chip.height - 1, SSD1675AFull.BLACK)
    check('drawing_accepted', chip.get_pixel(0, 0) == SSD1675AFull.BLACK)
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
