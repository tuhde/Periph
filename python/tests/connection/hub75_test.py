"""MicroPython (RP2) smoke test for HUB75Connection; no panel needed."""

import time

from periph.connection.hub75_base import HUB75Pins
from periph.connection.hub75_micropython import HUB75Connection

passed = 0
failed = 0


def check_true(label, condition):
    global passed, failed
    if condition:
        print('PASS', label)
        passed += 1
    else:
        print('FAIL', label)
        failed += 1


def check_raises(label, exc, fn):
    try:
        fn()
    except exc:
        check_true(label, True)
    else:
        check_true(label, False)


# R1..B2 on GP0-5, A-D on GP6-9, CLK GP11, LAT GP12, OE GP13.
pins = HUB75Pins(r1=0, g1=1, b1=2, r2=3, g2=4, b2=5, a=6, b=7, c=8, d=9, clk=11, lat=12, oe=13)

connection = HUB75Connection(pins)
connection.start()  # one 64x32 panel
frame = bytearray(i % 256 for i in range(connection.frame_bytes))
connection.write_frame(frame)
connection.wait_frame()
check_true('write_frame and wait_frame', True)

# Swapping right after a swap takes one whole refresh.
connection.clear()
connection.wait_frame()
begin = time.ticks_us()
for _ in range(20):
    connection.clear()
    connection.wait_frame()
measured = 20e6 / time.ticks_diff(time.ticks_us(), begin)
expected = connection.refresh_hz
print('refresh: measured %.1f Hz, computed %.1f Hz' % (measured, expected))
check_true('refresh rate within 10 percent', 0.9 * expected < measured < 1.1 * expected)

check_raises('wrong size', ValueError, lambda: connection.write_frame(frame[:-1]))
connection.set_brightness(32)
connection.set_brightness(255)
connection.disable()
connection.write_frame(frame)
connection.enable()
check_raises('read unsupported', OSError, lambda: connection.read(1))
connection.close()
check_raises('closed', OSError, lambda: connection.write_frame(frame))

# close() must have released the state machines, programs, DMA channels and memory.
for _ in range(3):
    again = HUB75Connection(pins)
    again.start(invert_clk=True, dither='ordered')
    again.write_frame(frame)
    again.wait_frame()
    again.close()
check_true('restart', True)

check_raises('invalid config', ValueError, lambda: HUB75Connection(pins).start(height=48))

print('===DONE: {} passed, {} failed==='.format(passed, failed))
