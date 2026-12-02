"""
PCF2116 character LCD controller/driver sigrok protocol decoder.

Stacks on the i2c decoder and matches the addresses 0x3A (SA0 = VSS) and 0x3B (SA0 = VDD). The
PCF2116 / PCF2114 family has an HD44780-style instruction set but no register map
(specs/display/pcf2116.md): every I2C write is a sequence of control bytes (Co RS R/W 0 0 0 0 0)
each followed by instruction (RS = 0) or data (RS = 1) bytes. Co = 1 means exactly one byte
follows before the next control byte; Co = 0 means all remaining bytes of the transaction share
the control byte's RS. Annotated:

  - every control byte with its Co / RS / R/W fields
  - every instruction byte by name with its bit fields (Clear display, Return home, Entry mode,
    Display control, Cursor / display shift, Function set with N / M / G and the layout, Set CGRAM
    address, Set DDRAM address with the row and column of the layout)
  - runs of data bytes as text (DDRAM, with the start row and column) or as CGRAM pattern bytes
  - read transactions (R/W = 1) as the busy flag and address counter or as read-back data

Warnings are raised for non-zero low bits of a control byte, instruction bytes with bits that must
be zero, the reserved N / M combination, an instruction sent in the same transaction after
Clear display or Return home (the chip is busy for 1.1 ms and ignores it), a transaction that
starts too early after Clear display or Return home (needs the sample rate), a control byte
without its byte, and unexpected addresses. The execution times and the 2 ms power-up wait end
without a bus event, so no conformance annotation pair is emitted (see
specs/display/pcf2116_timing.conf). OUTPUT_PYTHON emits ('INSTRUCTION', (instruction byte, name)),
('DATA', (target, bytes)) and ('READ', (kind, bytes)).
"""

from .pd import Decoder
