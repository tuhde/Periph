"""
Si4702/Si4703 FM radio tuner (Silicon Labs) sigrok protocol decoder.

Stacks on the i2c decoder. The chip has no register-pointer byte: writes always
start at register 0x02 and reads always start at register 0x0A (wrapping from
0x0F to 0x00), so the position in the byte stream selects the register.
Decodes the write registers POWERCFG, CHANNEL, SYSCONFIG1-3 (and TEST1) and
the read registers STATUSRSSI, READCHAN, RDSA-RDSD, DEVICEID and CHIPID, with the
tuned frequency derived from CHAN/READCHAN and the last BAND/SPACE written.

Fixed I2C address: 0x10.
"""

from .pd import Decoder
