"""ST7032 character LCD protocol decoder (I2C, address 0x3E).

Stacks on the I2C decoder. Every write transaction to the display (option `address`,
default 0x3E) is a sequence of control bytes (Co bit 7, RS bit 6) and value bytes: with
Co = 1 one value follows and then another control byte, with Co = 0 every remaining byte
is a value of that RS.

Annotated: instructions by name and fields, tracking the instruction table (IS bit of
Function Set) so that the extension table (bias / oscillator, ICON address, power and
contrast, follower, contrast) decodes correctly; data bytes and the text they form with
the DDRAM address, CGRAM rows as pixel patterns, ICON RAM bytes, the
clear_execution_start / clear_execution_done timing pair, and warnings (value byte sooner
than the execution time of the previous instruction, Function Set with bit 1 set, DDRAM
write outside the visible window, a read access).
"""
from .pd import Decoder
