"""SX1272 demo — two-node round-trip link test.

Hardware: two SX1272 boards, or one board and a second node that echoes every
packet back. Both nodes use 868 MHz, SF7, 125 kHz, CR 4/5.

The demo runs 10 exchanges: it checks that the channel is free, sends an
incrementing 4-byte big-endian counter, then waits up to 1 s for the echo. It
prints the round-trip time, RSSI and SNR of each exchange and the number of
lost packets at the end.

Regulation: +17 dBm exceeds the limit of some bands (14 dBm ERP in most of the
EU 863-870 MHz band). Reduce the power and respect the duty cycle there.
"""
from machine import SPI, Pin
from periph.connection.spi_micropython import SPIConnection
from periph.chips.comms.sx1272 import SX1272Full
import time
import struct

spi = SPI(1, baudrate=5_000_000, polarity=0, phase=0)
cs = Pin(5, Pin.OUT)
connection = SPIConnection(spi, cs)
radio = SX1272Full(connection, 868_000_000)                  # Create SX1272 driver, (connection, frequency_hz, pa_boost=True, reset_pin=None) → SX1272Full

# --- Configure for a short-range link test ---
# SF7 / 125 kHz / 4/5 keeps the airtime low so the round trip fits in a 1 s window.
radio.configure(sf=7, bandwidth_khz=125, coding_rate=5)      # Configure LoRa modem, (sf=7, bandwidth_khz=125, coding_rate=5, crc=True, implicit_length=0) → None

LOSS = 0
TOTAL = 10

for n in range(TOTAL):
    # --- Listen before talk ---
    if radio.channel_active():                               # Channel activity detection, () → bool
        print("[%2d] channel busy, skipping" % n)
        LOSS += 1
        continue

    # --- Send a 4-byte big-endian counter ---
    tx_bytes = struct.pack(">I", n)
    t0 = time.ticks_ms()
    radio.send(tx_bytes)                                     # Send packet, (data=bytes 1–255 B) → None

    # --- Wait for the echo from the second node ---
    pkt = radio.receive(timeout_ms=1000)                     # Receive single packet, (timeout_ms=1000) → bytes | None
    t1 = time.ticks_ms()

    if pkt is not None and pkt == tx_bytes:
        rssi = radio.last_packet_rssi()                      # Last packet RSSI, () → float dBm
        snr = radio.last_packet_snr()                        # Last packet SNR, () → float dB
        print("[%2d] echo=%d B  rtt=%d ms  rssi=%.1f dBm  snr=%.1f dB"
              % (n, len(pkt), time.ticks_diff(t1, t0), rssi, snr))
    else:
        LOSS += 1
        print("[%2d] no echo  pkt=%s" % (n, pkt))

    time.sleep(0.2)

# --- Report the link quality summary ---
print("done — %d/%d successful, %d lost" % (TOTAL - LOSS, TOTAL, LOSS))
