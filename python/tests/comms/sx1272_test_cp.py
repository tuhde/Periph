import time
import busio
import board
import digitalio
from periph.connection.spi_circuitpython import SPIConnection
from periph.chips.comms.sx1272 import SX1272Full

passed = 0
failed = 0

def check_eq(label, got, expected):
    global passed, failed
    if got == expected:
        print('PASS', label)
        passed += 1
    else:
        print('FAIL {}: got 0x{:02X}, expected 0x{:02X}'.format(label, got, expected))
        failed += 1

def check_true(label, condition):
    global passed, failed
    if condition:
        print('PASS', label)
        passed += 1
    else:
        print('FAIL', label)
        failed += 1


spi = busio.SPI(board.SCK, MOSI=board.MOSI, MISO=board.MISO)
cs = digitalio.DigitalInOut(board.D5)
cs.switch_to_output(value=True)
connection = SPIConnection(spi, cs)
radio = SX1272Full(connection, 868_000_000)

check_eq('version', radio.version(), 0x22)

radio.configure(sf=7, bandwidth_khz=125, coding_rate=5)
check_eq('configure_sf7', radio._sf, 7)
check_eq('configure_cfg2_sf7', radio._read_reg(0x1E) >> 4, 7)

radio.set_frequency(868_500_000)
check_eq('frequency_msb', radio._read_reg(0x06), 0xD9)
check_eq('frequency_mid', radio._read_reg(0x07), 0x20)

radio.standby()
check_eq('standby_op_mode', radio._read_reg(0x01) & 0x07, 0x01)

radio.send(b"test123")
check_eq('irq_tx_done_cleared', radio._read_reg(0x12) & 0x08, 0x00)
check_eq('payload_length', radio._read_reg(0x22), 7)

check_true('cad_returns_bool', radio.channel_active() in (True, False))
check_true('receive_timeout_none', radio.receive(timeout_ms=100) is None)

radio.sleep()
check_eq('sleep_op_mode', radio._read_reg(0x01) & 0x07, 0x00)

radio.standby()

print('===DONE: {} passed, {} failed==='.format(passed, failed))
