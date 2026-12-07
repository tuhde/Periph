"""Interactive HUB75 bring-up for a 64x64 panel on a Pico / Pico 2.

Starts at 1/32 scan (A-E, frame 64x64). Key `k` switches to 1/16 scan (A-D) for
panels without E: the frame is then 128x32 in electrical coordinates, and how it
lands depends on the panel; key `x` lights single pixels to find that out.

MicroPython counterpart of cpp/tests/connection/hub75_bringup_picosdk, with the
same wiring: GP0-GP5 R1 G1 B1 R2 G2 B2, GP6-GP9 A B C D (GP10 E, not connected at 1/16 scan),
GP11 CLK, GP12 LAT, GP13 OE and ground. The panel needs its own 5 V supply.

Run from the `python` directory:

    mpremote mount . repl
    >>> exec(open('tests/connection/hub75_bringup.py').read())
"""

import time

from periph.connection.hub75_base import HUB75Pins
from periph.connection.hub75_micropython import HUB75Connection

# E is only driven at 1/32 scan.
PINS = HUB75Pins(r1=0, g1=1, b1=2, r2=3, g2=4, b2=5, a=6, b=7, c=8, d=9, e=10,
                 clk=11, lat=12, oe=13)
CLOCKS = (2000000, 5000000, 10000000, 15000000, 20000000, 25000000)
BLANKING = (400, 1000, 2000, 4000)
# FM6126A start-up words as used by common open-source libraries.
FM6126A = [(0x7FFF, 11), (0x0040, 12)]
BARS = 8


def analyser_pixel(x, y):
    # Must match expected() in sigrok/tests/hub75/compare_capture.py.
    return ((4 * x + 9 * y) % 256, (7 * x + 4 * y + 85) % 256, (11 * x + 13 * y + 170) % 256)


def pattern_pixel(pattern, x, y, width, height, step):
    if pattern == '1':  # orientation: white border, red/green/blue corners, diagonal
        if x == 0 or y == 0 or x == width - 1 or y == height - 1:
            return (255, 255, 255)
        if x < 8 and y < 8:
            return (255, 0, 0)
        if x >= width - 8 and y < 8:
            return (0, 255, 0)
        if x < 8 and y >= height - 8:
            return (0, 0, 255)
        return (255, 255, 0) if x == y else (0, 0, 0)
    if pattern in '2345':
        return {'2': (255, 0, 0), '3': (0, 255, 0), '4': (0, 0, 255), '5': (255, 255, 255)}[pattern]
    if pattern == '6':
        bar = 7 - x * BARS // width
        return (255 if bar & 2 else 0, 255 if bar & 4 else 0, 255 if bar & 1 else 0)
    if pattern in '78':
        value = x * (255 if pattern == '7' else 31) // (width - 1)
        band = y * 4 // height
        return (value if band in (0, 3) else 0, value if band in (1, 3) else 0,
                value if band in (2, 3) else 0)
    if pattern == '9':
        if y % 8 == 0:
            return (255, 255, 255)
        return (0, 255, 0) if x % 16 == 0 else (0, 0, 0)
    if pattern == 'm':
        if y == step % height:
            return (255, 0, 0)
        return (255, 255, 255) if x == step % width else (0, 0, 0)
    return (0, 0, 0)


class Bringup:
    def __init__(self):
        self.analyser = False
        self.clock = 2
        self.blanking = 0
        self.brightness = 64
        self.dither = False
        self.gamma = True
        self.invert_clk = False
        self.fm6126a = False
        self.pattern = '1'
        self.scan = 32
        self.probe_x = 0
        self.probe_y = 0
        self.connection = None
        self.width = 64
        self.height = 64
        self.frame = bytearray(64 * 64 * 3)

    def draw(self, step=0):
        index = 0
        for y in range(self.height):
            for x in range(self.width):
                if self.analyser:
                    colour = analyser_pixel(x, y)
                elif self.pattern == 'x':
                    lit = y == self.probe_y and self.probe_x <= x < self.probe_x + 4
                    white = x == self.probe_x
                    colour = (255 if lit else 0,) + (255 if lit and white else 0,) * 2
                else:
                    colour = pattern_pixel(self.pattern, x, y, self.width, self.height, step)
                self.frame[index:index + 3] = bytes(colour)
                index += 3

    def show(self, step=0):
        if self.connection:
            self.draw(step)
            self.connection.write_frame(self.frame)

    def close(self):
        if self.connection:
            self.connection.close()
            self.connection = None

    def restart(self):
        self.close()
        connection = HUB75Connection(PINS, CLOCKS[0 if self.analyser else self.clock])
        try:
            connection.start(
                height=64,
                scan=self.scan,
                min_refresh_hz=50 if self.analyser else 100,
                brightness=255 if self.analyser else self.brightness,
                blanking_ns=BLANKING[self.blanking],
                invert_clk=self.invert_clk,
                gamma=1.0 if self.analyser or not self.gamma else 2.2,
                dither='ordered' if self.dither and not self.analyser else 'none',
                driver_init=FM6126A if self.fm6126a else None)
        except (ValueError, OSError, MemoryError) as error:
            print('start failed:', error)
            return
        self.connection = connection
        self.width = connection.columns
        self.height = 2 * connection.scan
        self.probe_x %= self.width
        self.probe_y %= self.height
        self.show()
        self.status()

    def status(self):
        if not self.connection:
            return
        # Swapping right after a swap takes one whole refresh; the panel blinks briefly.
        self.connection.clear()
        self.connection.wait_frame()
        begin = time.ticks_us()
        for _ in range(20):
            self.connection.clear()
            self.connection.wait_frame()
        measured = 20e6 / time.ticks_diff(time.ticks_us(), begin)
        self.connection.write_frame(self.frame)
        print('%s, 1/%d scan, frame %dx%d, pattern %s, refresh %.1f Hz (measured %.1f Hz)' % (
            'analyser' if self.analyser else 'panel', self.scan, self.width, self.height, self.pattern,
            self.connection.refresh_hz, measured))
        print('clock %d Hz, brightness %d, blanking %d ns, dither %s, gamma %s, invert_clk %s, '
              'FM6126A init %s' % (
                  CLOCKS[0 if self.analyser else self.clock], self.brightness,
                  BLANKING[self.blanking], self.dither, 2.2 if self.gamma else 1.0,
                  self.invert_clk, self.fm6126a))

    def run(self):
        print('patterns: 1 orientation, 2 red, 3 green, 4 blue, 5 white, 6 bars, 7 ramps,\n'
              '          8 dark ramps, 9 lines (ghosting), m 32 steps of motion, 0 black\n'
              'settings: + - brightness, c clock, b blanking, d dither, g gamma, i invert CLK,\n'
              '          f FM6126A init\n'
              'probe:    x show, j l column -1 +1, J L column -16 +16, u n row -1 +1\n'
              'modes:    a logic analyser, p panel, k scan 1/16 or 1/32, s status, q quit (panel goes dark)')
        self.restart()
        toggles = {'d': 'dither', 'g': 'gamma', 'i': 'invert_clk', 'f': 'fm6126a'}
        while True:
            key = input('hub75> ').strip()[:1]
            if key == 'q':
                break
            if key and key in '0123456789x':
                self.pattern = key
                if self.analyser:
                    self.analyser = False
                    self.restart()
                else:
                    self.show()
            elif key == 'm':
                self.pattern = key
                for step in range(32):
                    self.show(step * 2)
            elif key in ('+', '-'):
                self.brightness = min(255, max(0, self.brightness + (16 if key == '+' else -16)))
                if self.connection and not self.analyser:
                    self.connection.set_brightness(self.brightness)
                print('brightness', self.brightness)
            elif key in toggles:
                setattr(self, toggles[key], not getattr(self, toggles[key]))
                self.restart()
            elif key == 'c':
                self.clock = (self.clock + 1) % len(CLOCKS)
                self.restart()
            elif key == 'b':
                self.blanking = (self.blanking + 1) % len(BLANKING)
                self.restart()
            elif key in ('a', 'p'):
                self.analyser = key == 'a'
                self.restart()
            elif key and key in 'jlJLun':
                self.probe_x = (self.probe_x + {'j': -1, 'l': 1, 'J': -16, 'L': 16}.get(key, 0)) % self.width
                self.probe_y = (self.probe_y + {'u': -1, 'n': 1}.get(key, 0)) % self.height
                self.pattern = 'x'
                self.show()
                print('probe x', self.probe_x, 'y', self.probe_y)
            elif key == 'k':
                self.scan = 32 if self.scan == 16 else 16
                self.restart()
            elif key == 's':
                self.status()
        self.close()


bringup = Bringup()
if __name__ == '__main__':
    bringup.run()
