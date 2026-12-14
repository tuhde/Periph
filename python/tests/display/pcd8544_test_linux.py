import os
from periph.connection.display_linux import DisplayConnection
from periph.connection.output_pin import LinuxOutputPin
from periph.chips.display.pcd8544 import PCD8544Full

GPIO_CHIP = os.environ.get('GPIO_CHIP', '/dev/gpiochip0')
dc = LinuxOutputPin(GPIO_CHIP, int(os.environ.get('DISPLAY_DC', '25')))
res = LinuxOutputPin(GPIO_CHIP, int(os.environ.get('DISPLAY_RES', '24')), True)
connection = DisplayConnection(dc, res, None,
                               bus_num=int(os.environ.get('LINUX_SPI_BUS', '0')),
                               device_num=int(os.environ.get('LINUX_SPI_DEVICE', '0')))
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
