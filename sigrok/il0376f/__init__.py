"""
IL0376F (UltraChip black/white/red e-paper controller) sigrok protocol decoder.

Decodes the command stream of an IL0376F panel controller (black/white/red e-paper
panels of up to 200 x 300). It stacks on the `display_spi` connection decoder,
which frames the SPI (4-wire or 3-wire), applies the BUSY polarity and reports
CS#, RES# and BUSY; wire it with `-P display_spi:clk=..:mosi=..:cs=..:dc=..,il0376f`
(BUSY_N is active low: the polarity is built into this decoder, the connection
decoder reports the raw level). This decoder has no channels or options of its own.

Consumes `display_spi` packets BYTE / CS / BUSY / RESET / IDLE. After a read
command the response byte is taken from the connection decoder's DOUT value when
that channel is wired, otherwise from the (shared) DIN line.

Annotations:
  - Data:     one annotation per command with decoded parameters (PSR fields,
              resolution, power settings in volts, the eight LUTs as
              level/frames/repeat phases, PLL frame rate, CDI fields, ...).
              Read commands (FLG, TSC, REV, LPD, VV, DSP) also show the
              decoded response bytes
  - Status:   `Busy for <duration>` spans (BUSY_N low) and RES# low spans
  - Warnings: BUSY_N not already low at the CS# rising edge that completes a
              command which must drive it (NOBUSY; skipped when BUSY
              is not probed), unknown command, wrong parameter count (LUTs 15
              bytes, PWR 4, TRES 3), command sent while BUSY_N is low (other
              than PWR, PFS, PON, PMES, BTST, LPD, FLG), pixel write larger
              than the frame

Register layouts follow the IL0376F datasheet (PSR with RES / KWR, 4-byte PWR,
3-byte TRES with even width, LUTs 0x20..0x27 of 15 bytes, PLL, TSE, CDI, VDCS).
The chip has no deep sleep, partial window or OTP.

Read data: SDA is bidirectional. The bytes of a read response are the chip's
output only when the probe sits on the shared DIN/DOUT line of a half-duplex
wiring; on a write-only board they are meaningless. In 4-wire mode every read
byte is its own CS# window.

BUSY_N is low-active. CS# may be released between a command and its parameters
(the command is processed on the stop condition); no warning is raised for that.
Pending commands are reported on the next command or on the connection decoder's
IDLE packet (10 ms of bus idle).

Outputs OUTPUT_PYTHON packets:
  ('COMMAND', (command_byte, parameter_bytes))
"""

from .pd import Decoder
