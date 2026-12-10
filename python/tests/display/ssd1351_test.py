import _testconfig as cfg
from machine import SPI, Pin
from periph.connection.display_micropython import DisplayConnection
from periph.connection.input_pin import MicroPythonPin
from periph.connection.output_pin import MicroPythonOutputPin
from periph.chips.display.ssd1351 import SSD1351Full

spi = SPI(getattr(cfg, 'SPI_ID', 0), baudrate=4000000, polarity=0, phase=0)
cs = MicroPythonOutputPin(getattr(cfg, 'DISPLAY_CS', 17))
dc = MicroPythonOutputPin(getattr(cfg, 'DISPLAY_DC', 20))
res = MicroPythonOutputPin(getattr(cfg, 'DISPLAY_RES', 21))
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
