"""
MLX90614 infra-red thermometer (Melexis) sigrok protocol decoder.

Decoder id periph_mlx90614: libsigrokdecode already ships its own mlx90614
decoder, so the Periph one is prefixed to avoid a package file clash and an
ambiguous id.

Stacks on the i2c decoder. Recognizes the factory slave address 0x5A. Every
access is an SMBus word transfer with a PEC byte (CRC-8, polynomial 0x07):
read word = [SA+W][cmd][Sr][SA+R][LSB][MSB][PEC], write word =
[SA+W][cmd][LSB][MSB][PEC], sleep = [SA+W][0xFF][PEC].

Annotates the command byte (RAM word 0x00-0x1F, EEPROM word 0x20-0x3F, read
flags 0xF0, sleep 0xFF); on the data row, RAM temperature words (TA, TOBJ1,
TOBJ2) decoded to °C with the error flag, raw IR words sign-magnitude decoded,
emissivity, TOMIN/TOMAX, the slave address and the device ID words (the full
64-bit ID once all four were read); on the status row, CONFIG1 decoded field
by field (IIR, FIR, gain, dual zone, sensor test, mode) and the flags word
(EEBUSY, EE_DEAD, INIT). Verifies the PEC of every transfer and warns on a
mismatch; the flags read also accepts the datasheet's alternate PEC framing.
Warns on EEPROM writes to the factory calibration cells 0x0F/0x19 and the ID
cells 0x1C-0x1F.

No timing annotation pair is emitted: specs/temperature/mlx90614_timing.conf
defines no conformance checks.
"""

from .pd import Decoder
