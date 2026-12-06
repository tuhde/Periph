"""
STDS75 digital temperature sensor and thermal watchdog sigrok protocol decoder.

Stacks on the i2c decoder. Recognizes any address in 0x48-0x4F (the eight
A2/A1/A0 strap positions). Registers sit behind a 1-byte pointer that persists
between transactions: the decoder remembers the last pointer written so a
later pointer-less read is attributed correctly.

Annotates pointer writes with the register name (TEMP/CONF/THYS/TOS); on the
data row, 2-byte reads/writes of TEMP decoded to °C (signed word / 256, LSB
0.5 … 0.0625 °C by resolution) and of TOS/THYS (12 bits in bits 15:4,
0.0625 °C steps); on the status row, CONF reads/writes decoded field by field
(resolution RC, fault tolerance FT, polarity POL, thermostat mode M, shutdown SD). Warns on
pointer values above 0x03, writes to the read-only TEMP register, and reads
of fewer than 2 bytes from a 16-bit register (reduced resolution).

No timing annotation pair is emitted: specs/temperature/stds75_timing.conf
defines no conformance checks.
"""

from .pd import Decoder
