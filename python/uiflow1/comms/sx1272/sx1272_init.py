from periph.connection.spi_auto import SPIConnection as _periph_spi_conn
from periph.chips.comms.sx1272 import SX1272Full as _SX1272Full

_periph_sx1272 = _SX1272Full(_periph_spi_conn(bus=${_bus}, cs_pin=${_cs_pin}),
                             frequency_hz=${_frequency_hz})
