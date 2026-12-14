"""
GC9A01 (240 x 240 round colour TFT controller) sigrok protocol decoder.

Decodes the MIPI DCS and GC9A01 command stream and the pixel writes of a GC9A01
on 4-wire SPI. It stacks on the `display_spi` connection decoder, which frames the
SPI, D/C# and RES#; wire it with `-P display_spi:clk=..:mosi=..:cs=..:dc=..:res=..,gc9a01`.
The chip has no BUSY output.

Commands are sent with D/C# low, parameters and pixel data with D/C# high; CS# may
be released after any byte, so a command ends at the next command byte, at RES# or
at an idle bus.

Annotations:
  - Data:     one annotation per command with decoded parameters (window, MADCTL
              bits, pixel format, scroll values, voltages) and one per memory write;
              undocumented registers as "vendor register 0xNN" with their bytes
              (window, byte count, pixel count)
  - Status:   sleep, display, inversion, partial / scroll / idle state changes and
              RES# low spans
  - Timing:   sleep_out_start/_done and sleep_in_start/_done (*_start at the
              command, *_done at the next one)
  - Warnings: unknown command, wrong parameter count, pixel data that is not a
              multiple of the pixel size or larger than the window, RAMWR while asleep

Outputs OUTPUT_PYTHON packets:
  ('COMMAND', (command_byte, parameter_bytes)) and ('PIXELS', data_bytes)
"""

from .pd import Decoder
