import board
import busio
import digitalio
from periph.connection.display_circuitpython import DisplayConnection
from periph.connection.output_pin import CircuitPythonOutputPin
from periph.chips.display.ssd1351 import SSD1351Full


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
chip = SSD1351Full(connection)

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
    """Smoke checks; the panel picture is verified by eye (see the demo example)."""
    check('geometry_128x128', chip.width == 128 and chip.height == 128)
    chip.clear(SSD1351Full.BLUE)
    check('clear_readback', chip.get_pixel(0, 0) == SSD1351Full.BLUE and chip.get_pixel(127, 127) == SSD1351Full.BLUE)
    chip.set_pixel(5, 6, SSD1351Full.RED)
    check('pixel_readback', chip.get_pixel(5, 6) == SSD1351Full.RED)
    chip.draw_rect(10, 10, 20, 10, SSD1351Full.GREEN, True)
    check('draw_rect_fill', chip.get_pixel(15, 15) == SSD1351Full.GREEN)
    chip.draw_line(0, 0, 127, 127, SSD1351Full.WHITE)
    check('draw_line_endpoints', chip.get_pixel(0, 0) == SSD1351Full.WHITE and chip.get_pixel(127, 127) == SSD1351Full.WHITE)
    try:
        chip.show()
        chip.show_region(8, 8, 32, 16)
        chip.set_contrast(0x80, 0x80, 0x80)
        chip.set_master_contrast(8)
        chip.set_display_mode(SSD1351Full.MODE_INVERSE)
        chip.set_display_mode(SSD1351Full.MODE_NORMAL)
        chip.set_flip(False, False)
        chip.set_color_order(True)
        chip.set_start_line(0)
        chip.scroll_horizontal(True, 1, 0, 128, 1)
        chip.scroll_start()
        chip.scroll_stop()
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
