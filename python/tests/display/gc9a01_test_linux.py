import os
from periph.connection.display_linux import DisplayConnection
from periph.connection.output_pin import LinuxOutputPin
from periph.chips.display.gc9a01 import GC9A01Full

GPIO_CHIP = os.environ.get('GPIO_CHIP', '/dev/gpiochip0')
dc = LinuxOutputPin(GPIO_CHIP, int(os.environ.get('DISPLAY_DC', '25')))
res = LinuxOutputPin(GPIO_CHIP, int(os.environ.get('DISPLAY_RES', '24')), True)
connection = DisplayConnection(dc, res, None,
                               bus_num=int(os.environ.get('LINUX_SPI_BUS', '0')),
                               device_num=int(os.environ.get('LINUX_SPI_DEVICE', '0')))
chip = GC9A01Full(connection)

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
    check('geometry_240x240', chip.width == 240 and chip.height == 240)
    chip.set_rotation(1)
    check('rotation_keeps_size', chip.width == 240 and chip.height == 240)
    chip.set_rotation(0)
    check('color565', chip.color565(255, 0, 0) == GC9A01Full.RED)
    check('window_outside_rejected', rejects(lambda: chip.begin_pixels(0, 0, 241, 1)))
    try:
        chip.fill(GC9A01Full.BLUE)
        chip.fill_rect(10, 10, 40, 30, GC9A01Full.RED)
        chip.draw_line(0, 0, 239, 239, GC9A01Full.WHITE)
        chip.draw_rect(20, 60, 50, 40, GC9A01Full.GREEN)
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
        chip.set_dot_inversion(4)
        chip.set_brightness(255)
        chip.set_power_control(19, 19, 34)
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
