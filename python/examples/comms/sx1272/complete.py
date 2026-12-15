from machine import SPI, Pin
from periph.connection.spi_micropython import SPIConnection
from periph.connection.output_pin import MicroPythonOutputPin
from periph.connection.input_pin import MicroPythonPin
from periph.chips.comms.sx1272 import SX1272Full, SOURCE_RX_DONE, SOURCE_TX_DONE
import time

spi = SPI(1, baudrate=5_000_000, polarity=0, phase=0)
cs = Pin(5, Pin.OUT)
dio0 = MicroPythonPin(Pin(4, Pin.IN))
connection = SPIConnection(spi, cs, int_pin=dio0)            # DIO0 (active high) is delivered as connection.int_pin
reset = MicroPythonOutputPin(14)                             # RESET is active high on the SX1272
radio = SX1272Full(connection, 868_000_000, pa_boost=True, reset_pin=reset)  # Create SX1272 driver, (connection, frequency_hz, pa_boost=True, reset_pin=None) → SX1272Full
                                                            # reset pulses RESET high >= 100 us, then waits 5 ms

print("version:", hex(radio.version()))                      # Read silicon revision, () → int
                                                            # 0x22 for SX1272 and SX1273

radio.configure(sf=9, bandwidth_khz=125, coding_rate=5, crc=True, implicit_length=0)
                                                            # Configure LoRa modem, (sf=6–12, bandwidth_khz=125|250|500, coding_rate=5–8, crc=True, implicit_length=0) → None
                                                            # implicit_length > 0 selects implicit header; SF6 requires it
radio.set_frequency(868_100_000)                             # Change carrier frequency, (frequency_hz=860e6–1020e6) → None
radio.set_tx_power(14, pa_boost=None)                        # Set TX power, (power_dbm, pa_boost=None) → None
                                                            # PA_BOOST +2…+17 (or +20), RFO -1…+14; None keeps the pin
radio.set_preamble_length(8)                                 # Set preamble length, (symbols=6–65535) → None
radio.set_sync_word(0x12)                                    # Set sync word, (sync_word) → None
                                                            # 0x12 private network, 0x34 LoRaWAN
radio.set_invert_iq(rx=False, tx=False)                      # Invert IQ, (rx=False, tx=False) → None

print("time on air (10 B): %.1f ms" % (radio.time_on_air(10) * 1000))   # Time on air, (length) → float s

if not radio.channel_active():                               # Channel activity detection, () → bool
                                                            # True if a LoRa preamble is on the channel
    radio.send(b"hello sx1272")                              # Send packet, (data=bytes 1–255 B) → None

pkt = radio.receive(timeout_ms=2000, use_interrupt=True)     # Receive single packet, (timeout_ms=2000, use_interrupt=False) → bytes | None
                                                            # use_interrupt waits on the DIO0 level
if pkt is not None:
    print("packet:", pkt,
          "rssi=", radio.last_packet_rssi(),                 # Last packet RSSI, () → float dBm
          "snr=", radio.last_packet_snr())                   # Last packet SNR, () → float dB


def on_irq(status):
    if status & SOURCE_RX_DONE:
        print("rx done:", radio.read_packet())               # Fetch continuous-mode packet, () → bytes | None
    if status & SOURCE_TX_DONE:
        print("tx done")


radio.on_interrupt(on_irq)                                   # Subscribe to DIO0, (callback(status)) → None
                                                            # rising edge; status is the RegIrqFlags value
radio.receive_continuous()                                   # Enter continuous RX, () → None
for _ in range(100):
    print("channel rssi:", radio.rssi())                     # Current channel RSSI, () → float dBm
    time.sleep(0.1)
radio.off_interrupt()                                        # Unsubscribe, () → None
print("pending flags:", radio.poll_interrupt())              # Read and clear RegIrqFlags, () → int
radio.stop_receive()                                         # Return to STDBY, () → None

radio.sleep()                                                # Enter SLEEP mode, () → None
                                                            # lowest power; FIFO contents are lost
radio.standby()                                              # Enter STANDBY mode, () → None
radio.reset()                                                # Pulse RESET and re-run init, () → None
                                                            # restores all defaults; needs reset_pin
