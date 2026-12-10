"""
SSD1351 (128 x 128 RGB OLED controller) sigrok protocol decoder.

Decodes the command and pixel stream of an SSD1351, as used on the Waveshare 1.5inch
RGB OLED. It stacks on the `display_spi` connection decoder, which frames the SPI,
D/C# and RES#; wire it with `-P display_spi:clk=..:mosi=..:cs=..:dc=..:res=..,ssd1351`.
The chip has no BUSY output and no read-back.

The SSD1351 sends command *parameters* with D/C# high, directly after the command byte
(sent with D/C# low); after 0x5C (Write RAM) an open-ended run of D/C# high bytes is pixel
data. The decoder knows the parameter count of every command it annotates.

Annotations:
  - Data:     one annotation per command with decoded parameters (addresses, contrast,
              remap and colour sequence, clocks, gray table, scroll setup) and one per
              run of pixel data (bytes, pixels, window, dominant colours)
  - Status:   RES# low spans
  - Warnings: unknown command, command with too few parameter bytes, address window
              outside 128 x 128 or start > end, a locked command (0xA2, 0xB1, 0xB3, 0xBB,
              0xBE) before 0xFD 0xB1, a data byte outside a Write RAM, a gray table that
              breaks the increasing rule, scrolling restarted without a RAM rewrite, pixel
              data that is not a whole number of pixels or larger than the window

Outputs OUTPUT_PYTHON packets:
  ('COMMAND', (command_byte, parameter_bytes)) and ('PIXELS', data_bytes)
"""

from .pd import Decoder
