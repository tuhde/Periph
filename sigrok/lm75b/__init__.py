"""
LM75B digital temperature sensor and thermal watchdog sigrok protocol decoder.

Stacks on the i2c decoder. Recognizes any address in 0x48-0x4F (the eight
A2/A1/A0 strap positions). Registers sit behind a 1-byte pointer that persists
between transactions: the decoder remembers the last pointer written so a
later pointer-less read is attributed correctly.

Annotates pointer writes with the register name (Temp/Conf/Thyst/Tos); on the
data row, 2-byte reads/writes of Temp decoded to °C (11 bits, 0.125 °C steps)
and of Tos/Thyst (9 bits, 0.5 °C steps); on the status row, Conf reads/writes
decoded field by field (fault queue, OS polarity, OS mode, shutdown). Warns on
pointer values above 0x03, writes to the read-only Temp register, and reads
of fewer than 2 bytes from a 16-bit register (reduced resolution).

No timing annotation pair is emitted: specs/temperature/lm75b_timing.conf
defines no conformance checks.
"""

from .pd import Decoder
