#!/usr/bin/env python3
"""Compare a HUB75 bring-up capture with the image the controller sends.

The controller runs the bring-up program in analyser mode (key `a`): 64x64
panel, 2 MHz shift clock, gamma 1.0, so every level equals the input value. Pass
--scan 16 for the program's 1/16 scan layout (128x32 frame, E not captured).

Wiring of a 16-channel fx2lafw analyser: D0-D5 R1 G1 B1 R2 G2 B2, D8-D11 A B C
D, D12 E (1/32 scan only), D13 CLK, D14 LAT, D15 OE, and ground.

    compare_capture.py --capture hub75.sr
    compare_capture.py hub75.sr

HUB75-Pico2-64x64.sr next to this script is such a capture.
"""

import argparse
import os
import re
import subprocess
import sys

PIXELS = 64 * 64
LINES = ('r1', 'g1', 'b1', 'r2', 'g2', 'b2')
# Analyser channel of each signal; D6 and D7 are unused.
SIGNALS = LINES + ('a', 'b', 'c', 'd', 'e', 'clk', 'lat', 'oe')
CHANNEL = dict(zip(SIGNALS, (0, 1, 2, 3, 4, 5, 8, 9, 10, 11, 12, 13, 14, 15)))
SIGROK_DIR = os.path.dirname(os.path.dirname(os.path.dirname(os.path.abspath(__file__))))


def expected(x, y):
    """RGB of the bring-up analyser image."""
    return ((4 * x + 9 * y) % 256, (7 * x + 4 * y + 85) % 256, (11 * x + 13 * y + 170) % 256)


def run(command):
    environment = dict(os.environ, SIGROKDECODE_DIR=SIGROK_DIR)
    result = subprocess.run(command, env=environment, capture_output=True, text=True)
    if result.returncode or 'Error' in result.stderr:
        sys.exit('%s failed:\n%s' % (command[0], result.stderr))
    return result.stdout


def main():
    parser = argparse.ArgumentParser(description=__doc__.split('\n')[0])
    parser.add_argument('file', nargs='?', help='.sr capture to check')
    parser.add_argument('--capture', metavar='FILE', help='record this file first, then check it')
    parser.add_argument('--clk-edge', choices=('rising', 'falling'), default='rising')
    parser.add_argument('--samplerate', default='12m')
    parser.add_argument('--scan', type=int, choices=(16, 32), default=32)
    args = parser.parse_args()
    path = args.capture or args.file
    columns = PIXELS // (2 * args.scan)
    signals = [name for name in SIGNALS if args.scan == 32 or name != 'e']
    channels = ','.join('D%d=%s' % (CHANNEL[name], name.upper()) for name in signals)
    if not path:
        parser.error('give a capture file or --capture FILE')
    if args.capture:
        run(['sigrok-cli', '-d', 'fx2lafw', '--config', 'samplerate=' + args.samplerate,
             '-C', channels, '--time', '100', '-o', path])

    decoder = 'hub75:%s:show_columns=no:clk_edge=%s' % (
        ':'.join('%s=%s' % (name, name.upper()) for name in signals), args.clk_edge)
    output = run(['sigrok-cli', '-i', path, '-P', decoder, '-A', 'hub75=pixels:frame:warning'])

    checked, wrong = [0] * 6, [0] * 6
    rows, examples, frames, warnings = set(), [], [], {}
    for text in output.splitlines():
        text = text.split(': ', 1)[1]
        match = re.match(r'y (\d+): ([0-9A-F ]+) / y (\d+): ([0-9A-F ]+)$', text)
        if match:
            for half in range(2):
                y = int(match.group(1 + 2 * half))
                rows.add(y)
                pixels = match.group(2 + 2 * half).split()
                if len(pixels) != columns:
                    wrong[3 * half] += 1
                    examples.append('row %d has %d columns' % (y, len(pixels)))
                    continue
                for x, pixel in enumerate(pixels):
                    for colour in range(3):
                        line = 3 * half + colour
                        got = int(pixel[2 * colour:2 * colour + 2], 16)
                        want = expected(x, y)[colour]
                        checked[line] += 1
                        if abs(got - want) > 1:
                            wrong[line] += 1
                            if len(examples) < 8:
                                examples.append('%s x %d y %d: expected %d, got %d' %
                                                (LINES[line], x, y, want, got))
        elif text.startswith('frame '):
            frames.append(text)
        else:
            warnings[text] = warnings.get(text, 0) + 1

    # A capture usually starts within a row, so its first latch is short.
    for text, count in list(warnings.items()):
        match = re.match(r'Column count changed from (\d+) to (\d+)$', text)
        if match and count == 1 and int(match.group(1)) < columns == int(match.group(2)):
            del warnings[text]

    if frames:
        print('%d frames; last: %s' % (len(frames), frames[-1]))
    for text, count in sorted(warnings.items()):
        print('warning (%d x): %s' % (count, text))
    for text in examples:
        print('  ' + text)
    for name, count, errors in zip(LINES, checked, wrong):
        print('%s: %d pixel levels checked, %d wrong' % (name, count, errors))
    missing = sorted(set(range(2 * args.scan)) - rows)
    if missing:
        print('rows never seen: %s' % ', '.join(map(str, missing)))
    ok = not missing and not any(wrong) and not warnings
    print('PASS' if ok else 'FAIL')
    sys.exit(0 if ok else 1)


if __name__ == '__main__':
    main()
