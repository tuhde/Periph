"""
PCF2119 / PCF2113 character LCD controller/driver sigrok protocol decoder.

Stacks on the i2c decoder and matches the addresses 0x3A (SA0 = VSS) and 0x3B (SA0 = VDD). The
chip has an HD44780-style instruction set with an extended table (H = 1) for icons, the LCD
voltage and mirroring but no register map (specs/display/pcf2119.md): every I2C write is a
sequence of control bytes (Co RS R/W 0 0 0 0 0) each followed by instruction (RS = 0) or data
(RS = 1) bytes. Co = 1 means exactly one byte follows before the next control byte; Co = 0 means
all remaining bytes of the transaction share the control byte's RS. The decoder tracks H from
Function set. Annotated:

  - every control byte with its Co / RS / R/W fields
  - every instruction byte of both tables by name with its bit fields (standard: Clear display,
    Return home, Entry mode, Display control, Cursor / display shift, Set CGRAM / DDRAM address;
    extended: screen configuration, display configuration P / Q, icon control, temperature
    coefficient, HV generator stages, VLCD VA / VB in volts; Function set with M / SL / H and the
    layout in both)
  - runs of data bytes as text (DDRAM, with the start row and column; the option charset, default
    A, removes the 0x80 offset of the ROMs E, F, R and S) or as 5-bit CGRAM patterns
  - read transactions (R/W = 1) as the busy flag and address counter or as read-back data

Warnings are raised for non-zero low bits of a control byte, instruction bytes with bits that must
be zero, reserved instructions, VLCD codes above 58 (more than 6.5 V), the forbidden HV stages
code 3, an instruction sent in the same transaction after Clear display or Return home (the chip
is busy and ignores it), a transaction that starts too early after Clear display or Return home
(needs the sample rate), a control byte without its byte, and unexpected addresses. The execution
times and the 2 ms power-up wait end without a bus event, so no conformance annotation pair is
emitted (see specs/display/pcf2119_timing.conf). OUTPUT_PYTHON emits
('INSTRUCTION', (instruction byte, name)), ('DATA', (target, bytes)) and ('READ', (kind, bytes)).
"""

from .pd import Decoder
