#!/usr/bin/env python3
"""Generate a synthetic IL3820 logic capture for the `il3820` sigrok decoder.

Writes a raw binary file, one byte per sample (bit0 = clk, bit1 = sda, bit2 = cs,
bit3 = dc, bit4 = busy (high = busy), bit5 = res_n), 4-wire SPI Mode 0. Commands keep
CS# low over their parameters, as the driver does (`hold_cs`).

The capture holds a normal init + show + deep sleep sequence followed by the faults the
decoder must flag: CS-SPLIT, BUSY!, NOBUSY, PARAM?, WIN?, CMD? and NOCMD.

Usage:
    make_capture.py OUT.bin

Decode with the connection decoder and the chip decoder stacked on it:
    SIGROKDECODE_DIR=sigrok sigrok-cli -I binary:numchannels=6:samplerate=1000000 \\
        -i OUT.bin -P display_spi:clk=0:mosi=1:cs=2:dc=3:busy=4:res=5,il3820 -A il3820
"""
import os
import sys

sys.path.insert(0, os.path.join(os.path.dirname(os.path.abspath(__file__)), '..', 'uc8276c'))
from make_capture import BUSY, RES, Cap  # noqa: E402  (shared bit-level SPI generator)


def main(out):
    c = Cap(busy_active=1)

    def cmd(code, params=(), busy=None):
        c.cmd(code, params, split=False, busy=busy)

    c.idle(50)
    c.set(RES, 0, 10000)                                   # hardware reset, 10 ms
    c.set(BUSY, 1, 500)
    c.set(RES, 1, 200)
    c.release_busy(10000)
    cmd(0x01, [0x3F, 0x01, 0x00])                          # 320 gate lines
    cmd(0x03, [0xEA])                                      # VGH 22 V, VGL -20 V
    cmd(0x04, [0x0A])                                      # VSH 15 V
    cmd(0x3A, [0x02])
    cmd(0x3B, [0x08])
    cmd(0x3C, [0x33])
    cmd(0x11, [0x03])
    cmd(0x44, [0x00, 0x01])                                # 16 x 2 pixel window
    cmd(0x45, [0x00, 0x00, 0x01, 0x00])
    cmd(0x4E, [0x00])
    cmd(0x4F, [0x00, 0x00])
    cmd(0x24, [0x7F, 0xFF, 0xFF, 0xBF])                    # RAM
    cmd(0x1A, [0x19, 0x00])                                # 25 degrees Celsius
    cmd(0x22, [0xFF])
    cmd(0x20, busy=20000)                                  # update (OTP waveform)
    cmd(0x4E, [0x00])                                      # history buffer sync
    cmd(0x4F, [0x00, 0x00])
    cmd(0x24, [0x7F, 0xFF, 0xFF, 0xBF])
    cmd(0x0B, [0x05])
    cmd(0x0C, [0xCF, 0xCE, 0x8D])
    cmd(0x21, [0x91])                                      # OLD-RAM bypass, value 1, GS0 -> GS1
    cmd(0x2C, [0x55])
    cmd(0x32, [0x00] * 30)                                 # user waveform
    cmd(0x1D, busy=2000)                                   # load temperature from the sensor
    cmd(0x10, [0x01])                                      # deep sleep

    # ---- faults ------------------------------------------------------------------------
    c.cmd(0x3C, [0x05], split=True)                        # CS-SPLIT
    cmd(0x20, busy='hold')
    cmd(0xFF)                                              # BUSY!
    c.release_busy(500)
    cmd(0x20)                                              # NOBUSY
    cmd(0x11, [0x03, 0x00])                                # PARAM?
    cmd(0x32, [0x00] * 70)                                # PARAM? (30 expected)
    cmd(0x24, [0xFF] * 6)                                  # WIN? (window holds 4 bytes)
    cmd(0x99)                                              # CMD?
    c.set(RES, 0, 10000)
    c.set(RES, 1, 10000)
    c.window([(1, 0x55)])                                  # NOCMD (nothing pending after reset)
    c.idle(15000)
    with open(out, 'wb') as f:
        f.write(bytes(c.s))


if __name__ == '__main__':
    if len(sys.argv) != 2:
        sys.exit(__doc__)
    main(sys.argv[1])
