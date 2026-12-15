"""
SX1272 / SX1273 sigrok protocol decoder.

Decodes Semtech SX1272 / SX1273 LoRa transceiver SPI transactions into
register-level reads and writes. The address byte carries the write bit
(bit 7: 1 = write) and the register address (bits 6:0); chip select frames
each transaction, and FIFO bursts (register 0x00) are grouped as payload bytes.
Writes to RegOpMode, RegIrqFlags, RegModemConfig1/2, RegPaConfig, RegPaDac,
RegFrfMsb/Mid/Lsb (shown in MHz) and reads of RegRssiValue, RegPktRssiValue
and RegPktSnrValue (in dBm / dB) are decoded into their fields.

Stacks on top of the ``spi`` protocol decoder. It expects data in the form::

    ptype == 'CS_ASSERT' / 'CS_DEASSERT':     cs edge
    ptype == 'DATA':                         (mosi, miso)

Where ``mosi`` and ``miso`` are single bytes. The decoder reassembles
register-pointer and data bytes from MOSI, and annotates the corresponding
MISO read-back.

Rows: ``data`` (register traffic), ``timing`` (the ``tx_duration_start`` /
``tx_duration_done`` marker pair of the conformance check, see
specs/comms/sx1272_timing.conf), ``warnings``. Every transaction is also
emitted as ``('SPI_TRANSFER', (mosi, miso))`` on the Python output.
"""

from .pd import Decoder
