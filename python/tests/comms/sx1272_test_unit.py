import sys

from periph.connection.spi_mock import SPIConnectionMock
from periph.chips.comms.sx1272 import (
    SX1272Minimal, SX1272Full, SX1273Minimal, SX1273Full,
    SOURCE_RX_DONE, SOURCE_TX_DONE, SOURCE_PAYLOAD_CRC_ERROR, SOURCE_CAD_DONE,
    SOURCE_CAD_DETECTED, SOURCE_RX_TIMEOUT,
)

passed = 0
failed = 0


def check_true(label, condition):
    global passed, failed
    if condition:
        print('PASS', label)
        passed += 1
    else:
        print('FAIL', label)
        failed += 1


def check_eq(label, got, expected):
    global passed, failed
    if got == expected:
        print('PASS', label)
        passed += 1
    else:
        print('FAIL {}: got {!r}, expected {!r}'.format(label, got, expected))
        failed += 1


def expect_raises(label, exc, fn):
    try:
        fn()
        check_true(label, False)
    except exc:
        check_true(label, True)


class RadioMock(SPIConnectionMock):
    """SX1272 register model: write bit 7 = write, TX sets TxDone, RX delivers `rx_packet`."""

    def __init__(self):
        SPIConnectionMock.__init__(self)
        self.regs = {0x42: 0x22, 0x31: 0xC3}
        self.fifo = []
        self.log = []          # (reg, value) for every single-byte register write
        self.rx_packet = None  # bytes delivered by RXSINGLE / RXCONTINUOUS
        self.rx_crc_error = False
        self.tx_never_done = False
        self.cad_detect = False
        self.int_pin = None
        self.rxsingle_count = 0

    def write(self, data):
        data = bytes(data)
        self._writes.append(data)
        reg = data[0] & 0x7F
        if reg == 0x00:
            self.fifo = list(data[1:])
            return
        value = data[1]
        self.log.append((reg, value))
        if reg == 0x12:
            self.regs[0x12] = self.regs.get(0x12, 0) & ~value & 0xFF
            return
        self.regs[reg] = value
        if reg == 0x01:
            mode = value & 0x07
            if mode == 0x03 and not self.tx_never_done:
                self.regs[0x12] = self.regs.get(0x12, 0) | 0x08
            elif mode in (0x05, 0x06):
                self.rxsingle_count += 1
                if self.rx_packet is not None:
                    self._deliver()
                elif mode == 0x06:
                    self.regs[0x12] = self.regs.get(0x12, 0) | 0x80
            elif mode == 0x07:
                self.regs[0x12] = self.regs.get(0x12, 0) | 0x04 | (0x01 if self.cad_detect else 0)

    def _deliver(self):
        self.fifo = list(self.rx_packet)
        self.regs[0x10] = 0x00
        self.regs[0x13] = len(self.rx_packet)
        self.regs[0x12] = self.regs.get(0x12, 0) | 0x40 | (0x20 if self.rx_crc_error else 0)

    def write_read(self, data, n):
        data = bytes(data)
        self._writes.append(data)
        reg = data[0] & 0x7F
        if reg == 0x00:
            out = bytes(self.fifo[:n]) + bytes(max(0, n - len(self.fifo)))
            return out
        return bytes(self.regs.get(reg + i, 0) for i in range(n))

    def last_write(self, reg):
        for r, v in reversed(self.log):
            if r == reg:
                return v
        return None

    def clear_log(self):
        self.log = []
        self._writes = []


class FakeOutputPin:
    def __init__(self):
        self.calls = []

    def set(self, high):
        self.calls.append(bool(high))


class FakeInputPin:
    def __init__(self):
        self.level = False
        self.handlers = []

    def on_edge(self, handler, trigger=2):
        self.handlers.append((handler, trigger))

    def off_edge(self, handler):
        self.handlers = [h for h in self.handlers if h[0] != handler]

    def is_high(self):
        return self.level


# --- Minimal init: register map of the SX1272, not the SX1276 ---
c = RadioMock()
radio = SX1272Minimal(c, 868000000)
check_eq('init_frf_msb', c.last_write(0x06), 0xD9)
check_eq('init_frf_mid', c.last_write(0x07), 0x00)
check_eq('init_frf_lsb', c.last_write(0x08), 0x00)
check_eq('init_modem_config1', c.last_write(0x1D), 0x0A)
check_eq('init_modem_config2', c.last_write(0x1E), 0x74)
check_eq('init_lna', c.last_write(0x0C), 0x23)
check_eq('init_fifo_bases', (c.last_write(0x0E), c.last_write(0x0F)), (0x00, 0x00))
check_eq('init_sync_word', c.last_write(0x39), 0x12)
check_eq('init_detect_optimize_clears_aif', c.last_write(0x31), 0x43 & 0x78 | 0x03)
check_eq('init_invert_iq', (c.last_write(0x33), c.last_write(0x3B)), (0x27, 0x1D))
check_eq('init_pa_boost_17', c.last_write(0x09), 0x8F)
check_eq('init_pa_dac_default', c.last_write(0x5A), 0x84)
check_eq('init_irq_cleared', c.last_write(0x12), 0xFF)
check_eq('init_op_mode_lora_standby', c.last_write(0x01), 0x81)
check_true('init_no_modem_config3', all(r != 0x26 for r, _ in c.log))
op_writes = [v for r, v in c.log if r == 0x01]
check_eq('init_sleep_then_lora_sleep', op_writes[:2], [0x00, 0x80])

c = RadioMock()
SX1272Minimal(c, 915000000, pa_boost=False)
check_eq('init_frf_915', (c.last_write(0x06), c.last_write(0x07), c.last_write(0x08)), (0xE4, 0xC0, 0x00))
check_eq('init_rfo_14', c.last_write(0x09), 0x0F)

c = RadioMock()
c.regs[0x42] = 0x12
expect_raises('init_rejects_sx1276', OSError, lambda: SX1272Minimal(c, 868000000))
expect_raises('init_rejects_low_freq', ValueError, lambda: SX1272Minimal(RadioMock(), 433000000))
expect_raises('init_rejects_high_freq', ValueError, lambda: SX1272Minimal(RadioMock(), 1100000000))

# --- send ---
c = RadioMock()
radio = SX1272Minimal(c, 868000000)
c.clear_log()
radio.send(b'hello')
check_eq('send_fifo_content', bytes(c.fifo), b'hello')
check_eq('send_payload_length', c.last_write(0x22), 5)
check_eq('send_dio0_txdone', c.last_write(0x40), 0x40)
check_true('send_enters_tx', (0x01, 0x83) in c.log)
check_eq('send_back_to_standby', c.last_write(0x01), 0x81)
check_eq('send_txdone_cleared', c.regs[0x12] & 0x08, 0)
check_eq('send_fifo_ptr_zero', c.last_write(0x0D), 0x00)
expect_raises('send_empty_rejected', ValueError, lambda: radio.send(b''))
expect_raises('send_256_rejected', ValueError, lambda: radio.send(bytes(256)))
c.tx_never_done = True
expect_raises('send_timeout_raises', OSError, lambda: radio.send(b'x'))
check_eq('send_timeout_returns_standby', c.last_write(0x01), 0x81)

# --- receive ---
c = RadioMock()
radio = SX1272Minimal(c, 868000000)
c.rx_packet = b'\x01\x02\x03'
c.clear_log()
check_eq('receive_payload', radio.receive(500), b'\x01\x02\x03')
check_eq('receive_dio0_rxdone', c.last_write(0x40), 0x00)
check_true('receive_uses_rxsingle', (0x01, 0x86) in c.log)
check_eq('receive_fifo_ptr_from_current', c.last_write(0x0D), 0x00)
check_true('receive_symbol_timeout_set', c.last_write(0x1F) is not None)

c = RadioMock()
radio = SX1272Minimal(c, 868000000)
c.rx_packet = b'bad'
c.rx_crc_error = True
check_eq('receive_crc_error_none', radio.receive(500), None)

c = RadioMock()
radio = SX1272Minimal(c, 868000000)
check_eq('receive_timeout_none', radio.receive(100), None)
# 100 ms at SF7/125 kHz is 98 symbols
check_eq('receive_symb_timeout_lsb', c.last_write(0x1F), 98)
check_eq('receive_symb_timeout_msb', c.last_write(0x1E), 0x74)
c.clear_log()
radio.receive(1)
check_eq('receive_symb_timeout_min_4', c.last_write(0x1F), 4)
c.clear_log()
radio.receive(5000)
check_eq('receive_symb_timeout_max_msb', c.last_write(0x1E), 0x77)
check_eq('receive_symb_timeout_max_lsb', c.last_write(0x1F), 0xFF)

# --- SX1273 variant ---
c = RadioMock()
r3 = SX1273Full(c, 868000000)
expect_raises('sx1273_rejects_sf10', ValueError, lambda: r3.configure(10, 125, 5))
r3.configure(9, 125, 5)
check_eq('sx1273_sf9_accepted', c.last_write(0x1E) >> 4, 9)

# --- Full: configure ---
c = RadioMock()
radio = SX1272Full(c, 868000000)
radio.configure(sf=12, bandwidth_khz=125, coding_rate=8, crc=False)
check_eq('configure_cfg1', c.last_write(0x1D), (0 << 6) | (4 << 3) | 0x00 | 0x01)  # LDRO on
check_eq('configure_cfg2_sf12', c.last_write(0x1E) >> 4, 12)
radio.configure(sf=7, bandwidth_khz=500, coding_rate=6, crc=True)
check_eq('configure_bw500_cr46_crc', c.last_write(0x1D), (2 << 6) | (2 << 3) | 0x02)
radio.configure(sf=12, bandwidth_khz=250, coding_rate=5)
check_eq('configure_sf12_250_ldro', c.last_write(0x1D) & 0x01, 1)
radio.configure(sf=12, bandwidth_khz=500, coding_rate=5)
check_eq('configure_sf12_500_no_ldro', c.last_write(0x1D) & 0x01, 0)
radio.configure(sf=11, bandwidth_khz=125, coding_rate=5)
check_eq('configure_sf11_125_ldro', c.last_write(0x1D) & 0x01, 1)
radio.configure(sf=10, bandwidth_khz=125, coding_rate=5)
check_eq('configure_sf10_125_no_ldro', c.last_write(0x1D) & 0x01, 0)
expect_raises('configure_bad_bw', ValueError, lambda: radio.configure(7, 62.5, 5))
expect_raises('configure_bad_sf', ValueError, lambda: radio.configure(13, 125, 5))
expect_raises('configure_bad_cr', ValueError, lambda: radio.configure(7, 125, 9))
expect_raises('configure_sf6_needs_implicit', ValueError, lambda: radio.configure(6, 125, 5))
radio.configure(sf=6, bandwidth_khz=125, coding_rate=5, implicit_length=10)
check_eq('configure_sf6_implicit_bit', c.last_write(0x1D) & 0x04, 0x04)
check_eq('configure_sf6_detect_opt', c.last_write(0x31) & 0x07, 0x05)
check_eq('configure_sf6_detect_thresh', c.last_write(0x37), 0x0C)
check_eq('configure_sf6_payload_len', c.last_write(0x22), 10)
expect_raises('implicit_send_wrong_length', ValueError, lambda: radio.send(b'abc'))
radio.send(bytes(10))
check_eq('implicit_send_ok', len(c.fifo), 10)
c.rx_packet = bytes(10)
c.clear_log()
radio.receive(200)
check_eq('implicit_receive_writes_payload_len', c.last_write(0x22), 10)
radio.configure(sf=7, bandwidth_khz=125, coding_rate=5)
check_eq('configure_restores_detect_opt', c.last_write(0x31) & 0x07, 0x03)
check_eq('configure_restores_detect_thresh', c.last_write(0x37), 0x0A)
check_eq('configure_explicit_clears_implicit', c.last_write(0x1D) & 0x04, 0)

# --- time on air ---
c = RadioMock()
radio = SX1272Full(c, 868000000)
# SF7/125/4-5/CRC on/explicit/preamble 8, 10 bytes: 28 payload symbols + 12.25 -> 40.25 * 1.024 ms
check_true('time_on_air_sf7_10b', abs(radio.time_on_air(10) - 0.041216) < 1e-6)
radio.configure(12, 125, 5)
check_true('time_on_air_sf12_ldro', abs(radio.time_on_air(10) - 0.991232) < 1e-6)
radio.set_preamble_length(12)
check_eq('preamble_msb', c.last_write(0x20), 0)
check_eq('preamble_lsb', c.last_write(0x21), 12)
radio.set_preamble_length(0x1234)
check_eq('preamble_16bit', (c.last_write(0x20), c.last_write(0x21)), (0x12, 0x34))
expect_raises('preamble_too_short', ValueError, lambda: radio.set_preamble_length(5))

# --- frequency / power / sync / IQ ---
radio.set_frequency(915000000)
check_eq('set_frequency_frf', (c.last_write(0x06), c.last_write(0x07), c.last_write(0x08)), (0xE4, 0xC0, 0x00))
expect_raises('set_frequency_range', ValueError, lambda: radio.set_frequency(100000000))
radio.set_tx_power(20)
check_eq('power_20_dac', c.last_write(0x5A), 0x87)
check_eq('power_20_ocp', c.last_write(0x0B), 0x3B)
check_eq('power_20_config', c.last_write(0x09), 0x8F)
radio.set_tx_power(19)
check_eq('power_19_clamped_17_config', c.last_write(0x09), 0x8F)
check_eq('power_19_dac_off', c.last_write(0x5A), 0x84)
check_eq('power_19_ocp_default', c.last_write(0x0B), 0x2B)
radio.set_tx_power(5)
check_eq('power_5_boost', c.last_write(0x09), 0x83)
radio.set_tx_power(0)
check_eq('power_0_clamped_to_2', c.last_write(0x09), 0x80)
radio.set_tx_power(10, pa_boost=False)
check_eq('power_rfo_10', c.last_write(0x09), 0x0B)
radio.set_tx_power(-1)
check_eq('power_rfo_kept_min', c.last_write(0x09), 0x00)
radio.set_tx_power(30)
check_eq('power_rfo_kept_max', c.last_write(0x09), 0x0F)
radio.set_sync_word(0x34)
check_eq('sync_word', c.last_write(0x39), 0x34)
radio.set_invert_iq(rx=True, tx=False)
check_eq('invert_iq_rx', (c.last_write(0x33), c.last_write(0x3B)), (0x67, 0x19))
radio.set_invert_iq(rx=False, tx=True)
check_eq('invert_iq_tx', (c.last_write(0x33), c.last_write(0x3B)), (0x26, 0x19))
radio.set_invert_iq()
check_eq('invert_iq_none', (c.last_write(0x33), c.last_write(0x3B)), (0x27, 0x1D))

# --- modes, version ---
radio.sleep()
check_eq('sleep_mode', c.last_write(0x01), 0x80)
radio.standby()
check_eq('standby_mode', c.last_write(0x01), 0x81)
check_eq('version', radio.version(), 0x22)

# --- RSSI / SNR ---
c.regs[0x1B] = 60
check_eq('rssi', radio.rssi(), -79.0)
c.regs[0x1A] = 100
c.regs[0x19] = 20          # +5 dB
check_eq('snr_positive', radio.last_packet_snr(), 5.0)
check_eq('packet_rssi_positive_snr', radio.last_packet_rssi(), -39.0)
c.regs[0x19] = 0xF0        # -4 dB
check_eq('snr_negative', radio.last_packet_snr(), -4.0)
check_eq('packet_rssi_negative_snr', radio.last_packet_rssi(), -43.0)

# --- CAD ---
c.cad_detect = False
check_eq('cad_idle', radio.channel_active(), False)
check_true('cad_dio0', (0x40, 0x80) in c.log)
check_eq('cad_back_to_standby', c.last_write(0x01), 0x81)
c.cad_detect = True
check_eq('cad_busy', radio.channel_active(), True)

# --- continuous receive and poll_interrupt ---
c = RadioMock()
radio = SX1272Full(c, 868000000)
radio.receive_continuous()
check_eq('continuous_mode', c.last_write(0x01), 0x85)
check_eq('continuous_no_packet', radio.read_packet(), None)
c.rx_packet = b'abc'
c._deliver()
check_eq('continuous_packet', radio.read_packet(), b'abc')
check_eq('continuous_flags_cleared', c.regs[0x12] & 0x40, 0)
c._deliver()
status = radio.poll_interrupt()
check_true('poll_returns_rxdone', status & SOURCE_RX_DONE != 0)
check_eq('poll_clears_flags', c.regs[0x12], 0)
check_eq('read_packet_after_poll', radio.read_packet(), b'abc')
check_eq('pending_consumed', radio.read_packet(), None)
c.rx_crc_error = True
c._deliver()
status = radio.poll_interrupt()
check_true('poll_returns_crc_error', status & SOURCE_PAYLOAD_CRC_ERROR != 0)
check_eq('crc_error_not_pending', radio.read_packet(), None)
c._deliver()
check_eq('read_packet_crc_error', radio.read_packet(), None)
radio.stop_receive()
check_eq('stop_receive', c.last_write(0x01), 0x81)

# --- receive with use_interrupt ---
c = RadioMock()
pin = FakeInputPin()
c.int_pin = pin
radio = SX1272Full(c, 868000000)
expect_raises('use_interrupt_without_pin', OSError, lambda: SX1272Full(RadioMock(), 868000000).receive(10, use_interrupt=True))
c.rx_packet = b'xyz'
pin.level = True
check_eq('use_interrupt_receive', radio.receive(500, use_interrupt=True), b'xyz')
c.rx_packet = None
pin.level = False
check_eq('use_interrupt_timeout', radio.receive(50, use_interrupt=True), None)

# --- on_interrupt / off_interrupt ---
got = []
radio.on_interrupt(lambda s: got.append(s))
check_eq('on_interrupt_registers_handler', len(pin.handlers), 1)
check_eq('on_interrupt_rising', pin.handlers[0][1], 1)
c.regs[0x12] = 0x08
pin.handlers[0][0]()
check_eq('on_interrupt_callback_status', got, [0x08])
radio.off_interrupt()
check_eq('off_interrupt_removes_handler', len(pin.handlers), 0)

# --- reset pin ---
c = RadioMock()
rp = FakeOutputPin()
radio = SX1272Full(c, 868000000, reset_pin=rp)
check_eq('reset_pin_pulse_active_high', rp.calls, [True, False])
c.clear_log()
radio.reset()
check_eq('reset_pin_second_pulse', rp.calls, [True, False, True, False])
check_eq('reset_reruns_init', c.last_write(0x01), 0x81)
expect_raises('reset_requires_pin', OSError, lambda: SX1272Full(RadioMock(), 868000000).reset())

print('===DONE: {} passed, {} failed==='.format(passed, failed))
sys.exit(0 if failed == 0 else 1)
