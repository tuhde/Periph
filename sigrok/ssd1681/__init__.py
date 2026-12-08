"""
SSD1681 (Solomon Systech black/white/red e-paper controller) sigrok protocol decoder.

Decodes the SPI command stream of an SSD1681 panel controller (up to 200 x 200),
as used on the Waveshare 1.54inch e-Paper V2 and (B/C) V2 (module mapping unverified). It stacks on the `display_spi`
connection decoder, which frames the SPI (4-wire or 3-wire) and reports CS#,
RES# and the raw BUSY level; wire it with
`-P display_spi:clk=..:mosi=..:cs=..:dc=..:busy=..:res=..,ssd1681`.
The BUSY polarity is built into this decoder (SSD1681 BUSY is active high); the
decoder has no channels of its own. Option: `warn_cs_split` warns when CS# is
released between a command and its parameters.

Consumes `display_spi` packets BYTE / CS / BUSY / RESET / IDLE. After a read
command (0x0A, 0x1B, 0x27, 0x2D, 0x2E, 0x2F, 0x35) the response byte is taken from the
connection decoder's DOUT value when that channel is wired, otherwise from the
(shared) DIN line; it is meaningful only with half-duplex wiring.

Annotations:
  - Data:     one annotation per command with decoded parameters (gate lines,
              voltages in volts, temperature in degrees Celsius, update sequence
              name, RAM plane with byte count and window, ...)
  - Status:   `Busy for <duration>` spans (BUSY high) and RES# low spans
  - Warnings: BUSY not already high at the CS# rising edge that completes a
              command which must drive it (NOBUSY; the datasheet lists 0x08,
              0x10, 0x12, 0x14, 0x15, 0x1C, 0x20, 0x28, 0x2A, 0x30, 0x31, 0x34,
              0x36, 0x46, 0x47), BUSY dropping in deep sleep (BUSY-DROP),
              unknown command (CMD?), wrong parameter count (PARAM?), command
              sent while BUSY is high (BUSY!), RAM write larger than the window
              (WIN?), data without a command (NOCMD), CS# released between a
              command and its parameters (CS-SPLIT). A CS# release after a
              partial frame (BITS?) is reported by `display_spi`

Outputs OUTPUT_PYTHON packets:
  ('COMMAND', (command_byte, parameter_bytes))
"""

from .pd import Decoder
