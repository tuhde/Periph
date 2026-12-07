#!/usr/bin/env python3
"""Write HUB75-Test.sr, a synthetic capture for the hub75 sigrok decoder.

The signals are computed from specs/transport_hub75.md (row cycle and binary
code modulation, separate-OE engine), not recorded from hardware.

Frame: 16 x 8 pixels, 1/4 scan, 4 bit planes, base = 4 clock periods, 1 MHz
shift clock, 4 MHz sample rate, blanking 2 clock periods, 3 frames.

Image levels (0-15): red = x, green = 2 * y, blue = 15 on the diagonal
x mod 8 == y, else 0.
"""

import pathlib
import struct
import zipfile

WIDTH, HEIGHT, SCAN, PLANES = 16, 8, 4, 4
BASE, BLANKING, FRAMES = 4, 2, 3
SAMPLES_PER_CLOCK = 4

NAMES = ('CLK', 'LAT', 'OE', 'R1', 'G1', 'B1', 'R2', 'G2', 'B2', 'A', 'B', 'C', 'D', 'E')
CLK, LAT, OE, DATA, ADDR = 0, 1, 2, 3, 9


def level(x, y):
    """Return the (r, g, b) level of one pixel."""
    return (x, 2 * y, 15 if x % 8 == y else 0)


def column_word(x, row, plane):
    """Return the six data bits shifted for column x of one slot."""
    word = 0
    for half, y in enumerate((row, row + SCAN)):
        for colour, value in enumerate(level(x, y)):
            if value >> plane & 1:
                word |= 1 << (3 * half + colour)
    return word


def build_samples():
    """Return the capture as a list of 14-bit samples."""
    slots = [(row, plane) for _ in range(FRAMES)
             for row in range(SCAN) for plane in range(PLANES)]
    # One extra row so the decoder sees the last frame end.
    slots += [(0, plane) for plane in range(PLANES)]

    samples = []
    idle = 1 << OE

    def shift_word(slot, tick):
        """CLK and data for the given sample of shifting one slot."""
        column, phase = divmod(tick, SAMPLES_PER_CLOCK)
        if column >= WIDTH:
            return 0
        value = column_word(column, *slot) << DATA
        if phase >= SAMPLES_PER_CLOCK // 2:
            value |= 1 << CLK
        return value

    # Shift the first slot with the outputs off.
    samples.extend(idle | shift_word(slots[0], t) for t in range(WIDTH * SAMPLES_PER_CLOCK))

    for index, (row, plane) in enumerate(slots):
        address = row << ADDR
        following = slots[index + 1] if index + 1 < len(slots) else None
        # Address first, then the latch pulse, all with OE high.
        samples.extend([idle | address] * 2)
        samples.extend([idle | address | 1 << LAT] * 2)
        samples.extend([idle | address] * 2)
        on = BASE * (1 << plane) * SAMPLES_PER_CLOCK
        shift = WIDTH * SAMPLES_PER_CLOCK
        length = max(shift, on + BLANKING * SAMPLES_PER_CLOCK)
        for tick in range(length):
            value = address
            if tick >= on:
                value |= idle
            if following is not None:
                value |= shift_word(following, tick)
            samples.append(value)
    return samples


def main():
    samples = build_samples()
    path = pathlib.Path(__file__).with_name('HUB75-Test.sr')
    metadata = ['[global]', 'sigrok version=0.5.2', '', '[device 1]',
                'capturefile=logic-1', 'total probes=%d' % len(NAMES),
                'samplerate=4 MHz', 'total analog=0']
    metadata += ['probe%d=%s' % (i + 1, name) for i, name in enumerate(NAMES)]
    metadata += ['unitsize=2', '']
    entries = (('version', b'2'),
               ('metadata', '\n'.join(metadata).encode()),
               ('logic-1-1', struct.pack('<%dH' % len(samples), *samples)))
    with zipfile.ZipFile(path, 'w') as archive:
        for name, content in entries:
            info = zipfile.ZipInfo(name, date_time=(2026, 1, 1, 0, 0, 0))
            info.compress_type = zipfile.ZIP_DEFLATED
            archive.writestr(info, content)
    print('%s: %d samples' % (path, len(samples)))


if __name__ == '__main__':
    main()
