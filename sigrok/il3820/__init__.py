"""
IL3820 (black/white active-matrix e-paper controller) sigrok protocol decoder.

Decodes the SPI command stream of an IL3820 panel controller (up to
240 x 320). It stacks on the `display_spi`
connection decoder, which frames the SPI (4-wire or 3-wire) and reports CS#,
RES# and the raw BUSY level; wire it with
`-P display_spi:clk=..:mosi=..:cs=..:dc=..:busy=..:res=..,il3820`.
The BUSY polarity is built into this decoder (IL3820 BUSY is active high); the
decoder has no channels of its own. Option: `warn_cs_split` warns when CS# is
released between a command and its parameters.

Consumes `display_spi` packets BYTE / CS / BUSY / RESET / IDLE. The chip has no
SPI read commands (serial mode is write-only), so no response bytes are decoded.

Annotations:
  - Data:     one annotation per command with decoded parameters (gate lines,
              voltages in volts, temperature in degrees Celsius, update sequence
              name, RAM plane with byte count and window, ...)
  - Status:   `Busy for <duration>` spans (BUSY high) and RES# low spans
  - Warnings: BUSY not already high at the CS# rising edge that completes a
              command which must drive it (NOBUSY; the datasheet lists 0x1D,
              0x20, 0x28, 0x2A, 0x30, 0x36), unknown command (CMD?), wrong parameter count (PARAM?), command
              sent while BUSY is high (BUSY!), RAM write larger than the window
              (WIN?), data without a command (NOCMD), CS# released between a
              command and its parameters (CS-SPLIT). A CS# release after a
              partial frame (BITS?) is reported by `display_spi`

Outputs OUTPUT_PYTHON packets:
  ('COMMAND', (command_byte, parameter_bytes))
"""

from .pd import Decoder
