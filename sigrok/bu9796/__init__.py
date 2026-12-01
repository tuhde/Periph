"""
BU9796 (BU97960MUV) I2C low duty LCD segment driver sigrok protocol decoder.

Stacks on the i2c decoder. Matches the fixed address 0x3E (shared with the
PCF8566 and PCF8574-family ranges, so only the BU9796 should sit on the bus
at 0x3E while decoding). In a write transaction every byte is a command
until one with C = 0 (bit 7 clear); all bytes after that are display data.
The decoder names each command (ADSET, EVRSET, DISCTL, ICSET with the
reset, display and drive-waveform bits, APCTL, MODESET with duty/bias and
the 200 Hz frame-frequency mode) and shows each display data byte with its
DDRAM address and the lit COM lines (two 4-bit columns after a 1/4-duty
MODESET). ADSET 0x8F / 0x90 (C = 1) selects REG1 / REG2 for read mode; the
following read transaction is decoded field by field (REG1: FRSEL, duty,
software-reset condition, EVR; REG2: frame frequency, waveform, display,
APON, APOFF).

OUTPUT_PYTHON: ('COMMAND', byte) for every command byte, ('REG_WRITE',
(address, value)) for every display data byte and ('REG_READ', (register,
value)) for every register read (register 0x0F = REG1, 0x10 = REG2).

Warnings: a software reset combined with ICSET P2/P0, a write ADSET above
0x0E (the chip resets the address to 0), a read-mode ADSET other than
0x0F/0x10, DISCTL with bits 1:0 other than 10, display data past address
0x0E (a command sent after display data in the same transaction lands
here, because the chip treats it as data), a read without a register
selection, REG2 fixed bits not 10, and - when the capture's samplerate is
known - a display off within one frame of the preceding display on.

The poweron_ready conformance check (specs/display/bu9796_timing.conf) is
measured from capture start to the first decoded transaction, so no
conformance annotation pair is emitted.
"""

from .pd import Decoder
