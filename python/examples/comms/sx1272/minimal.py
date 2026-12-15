from machine import SPI, Pin
from periph.connection.spi_micropython import SPIConnection
from periph.chips.comms.sx1272 import SX1272Minimal
import time

spi = SPI(1, baudrate=5_000_000, polarity=0, phase=0)
cs = Pin(5, Pin.OUT)
connection = SPIConnection(spi, cs)
radio = SX1272Minimal(connection, 868_000_000)               # Create SX1272 driver, (connection, frequency_hz=860e6–1020e6, pa_boost=True) → SX1272Minimal
                                                            # SF7, 125 kHz, CR 4/5, CRC on, +17 dBm on PA_BOOST

while True:
    radio.send(b"hello")                                     # Send packet, (data=bytes 1–255 B) → None
                                                            # STDBY → fill FIFO → TX → wait TxDone → STDBY
    pkt = radio.receive(timeout_ms=2000)                     # Receive single packet, (timeout_ms=2000) → bytes | None
                                                            # None on timeout or payload CRC error
    print("sent; received:", pkt)
    time.sleep(2)
