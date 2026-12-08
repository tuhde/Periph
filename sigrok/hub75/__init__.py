"""
HUB75 / HUB75E RGB LED matrix sigrok protocol decoder.

Decodes the raw logic lines of the interface (no decoder stacking).

Channels:
  required  clk, lat, oe
  optional  r1 g1 b1 r2 g2 b2 (colour data), a b c d e (row address)

A full capture needs 14 channels. An 8-channel analyser can check timing and
addressing with clk, lat, oe and a..e. Sample at 4 x the shift clock or faster.

Annotation rows:
  Columns     one per shifted column: the six data bits
  Latches     LAT pulses with the number of columns shifted before them
  OE windows  'row N' with the duration of each OE-low window
  Pixels      reconstructed linear level of each pixel, as RRGGBB (0-255)
  Frames      one per full scan: geometry, refresh rate, lit time, blanking
  Timing      zero-width markers for conformance checks: blanking_start /
              blanking_end (OE high between windows), refresh_start /
              refresh_end (row address wrap)
  Warnings    LAT or address change while lit, changed column count,
              skipped row address, short blanking

Pixel levels are the lit time during which a data bit was set, divided by the
total lit time of that row address. A frame starts when the row address wraps
to a lower value, so the partial scan at the start of a capture is not
reported, and engines that sweep all rows once per bit plane are not
supported.

OUTPUT_PYTHON packets:
  ('COLUMN', (index, bits))      bit 0..5 = r1 g1 b1 r2 g2 b2
  ('LATCH',  column_count)
  ('WINDOW', (row, seconds))
  ('FRAME',  dict)               number, scan, columns, refresh_hz, on_times,
                                 min_blanking, pixels (rows of (r, g, b), 0-1)
"""

from .pd import Decoder
