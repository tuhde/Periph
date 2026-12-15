"""
SX1272 / SX1273 sigrok protocol decoder — implementation.

Decodes Semtech SX1272 / SX1273 SPI transactions into register-level reads and
writes. Special handling for FIFO (0x00) bursts, RegOpMode (0x01) mode changes,
RegPaConfig (0x09) / RegPaDac (0x5A) TX-power programming, RegModemConfig1
(0x1D) / RegModemConfig2 (0x1E) modulation parameters, RegIrqFlags (0x12) flag
decoding, RegFrfMsb/Mid/Lsb (0x06/7/8) frequency programming, and the RSSI /
SNR registers (0x1A, 0x1B, 0x19).

The SX1272 register map is not the SX1276's (RFM9x): bandwidth is in
RegModemConfig1[7:6], there is no RegModemConfig3, RegPaDac is at 0x5A.

Timing row: ``tx_duration_start`` on a RegOpMode write that enters TX,
``tx_duration_done`` on the first RegIrqFlags read with TxDone set.
"""

import sigrokdecode as srd

REGS = {
    0x00: 'RegFifo',
    0x01: 'RegOpMode',
    0x06: 'RegFrfMsb',
    0x07: 'RegFrfMid',
    0x08: 'RegFrfLsb',
    0x09: 'RegPaConfig',
    0x0A: 'RegPaRamp',
    0x0B: 'RegOcp',
    0x0C: 'RegLna',
    0x0D: 'RegFifoAddrPtr',
    0x0E: 'RegFifoTxBaseAddr',
    0x0F: 'RegFifoRxBaseAddr',
    0x10: 'RegFifoRxCurrentAddr',
    0x11: 'RegIrqFlagsMask',
    0x12: 'RegIrqFlags',
    0x13: 'RegRxNbBytes',
    0x14: 'RegRxHeaderCntValueMsb',
    0x15: 'RegRxHeaderCntValueLsb',
    0x16: 'RegRxPacketCntValueMsb',
    0x17: 'RegRxPacketCntValueLsb',
    0x18: 'RegModemStat',
    0x19: 'RegPktSnrValue',
    0x1A: 'RegPktRssiValue',
    0x1B: 'RegRssiValue',
    0x1C: 'RegHopChannel',
    0x1D: 'RegModemConfig1',
    0x1E: 'RegModemConfig2',
    0x1F: 'RegSymbTimeoutLsb',
    0x20: 'RegPreambleMsb',
    0x21: 'RegPreambleLsb',
    0x22: 'RegPayloadLength',
    0x23: 'RegMaxPayloadLength',
    0x24: 'RegHopPeriod',
    0x25: 'RegFifoRxByteAddr',
    0x31: 'RegDetectOptimize',
    0x33: 'RegInvertIQ',
    0x37: 'RegDetectionThreshold',
    0x39: 'RegSyncWord',
    0x3B: 'RegInvertIQ2',
    0x40: 'RegDioMapping1',
    0x41: 'RegDioMapping2',
    0x42: 'RegVersion',
    0x4B: 'RegTcxo',
    0x4D: 'RegPaDacOld',
    0x5A: 'RegPaDac',
    0x5E: 'RegPll',
    0x60: 'RegPllLowPn',
    0x6C: 'RegFormerTemp',
    0x70: 'RegBitrateFrac',
}

OP_MODE_NAMES = {
    0b000: 'SLEEP',
    0b001: 'STDBY',
    0b010: 'FSTX',
    0b011: 'TX',
    0b100: 'FSRX',
    0b101: 'RXCONT',
    0b110: 'RXSINGLE',
    0b111: 'CAD',
}

IRQ_NAMES = [
    (0x80, 'RxTimeout'),
    (0x40, 'RxDone'),
    (0x20, 'PayloadCrcError'),
    (0x10, 'ValidHeader'),
    (0x08, 'TxDone'),
    (0x04, 'CadDone'),
    (0x02, 'FhssChangeChannel'),
    (0x01, 'CadDetected'),
]

BW_TABLE = {0: '125 kHz', 1: '250 kHz', 2: '500 kHz', 3: 'reserved'}

FXOSC_HZ = 32000000.0
RSSI_OFFSET = -139

ANN_REG_WRITE   = 0
ANN_REG_READ    = 1
ANN_OP_MODE     = 2
ANN_PA_CONFIG   = 3
ANN_MODEM       = 4
ANN_IRQ_FLAGS   = 5
ANN_FREQUENCY   = 6
ANN_LINK        = 7
ANN_WARNING     = 8
ANN_TX_START    = 9
ANN_TX_DONE     = 10


def _reg_name(addr_byte):
    is_write = (addr_byte & 0x80) != 0
    reg = addr_byte & 0x7F
    return is_write, reg, REGS.get(reg, 'Reg[0x%02X]' % reg)


def _decode_op_mode(raw):
    return 'RegOpMode 0x%02X: %s, %s' % (
        raw, 'LoRa' if raw & 0x80 else 'FSK/OOK',
        OP_MODE_NAMES.get(raw & 0x07, 'mode=%d' % (raw & 0x07)))


def _decode_pa_config(raw):
    pin = 'PA_BOOST' if raw & 0x80 else 'RFO'
    out = raw & 0x0F
    # PA_BOOST: Pout = OutputPower + 2 (up to +17 dBm); RFO: Pout = OutputPower - 1.
    pout = out + 2 if raw & 0x80 else out - 1
    return 'RegPaConfig 0x%02X: pin=%s OutputPower=%d -> %d dBm' % (raw, pin, out, pout)


def _decode_pa_dac(raw):
    mode = {0x84: 'default (up to +17 dBm)', 0x87: '+20 dBm high-power'}.get(raw & 0x07 | 0x80, 'PaDac=%d' % (raw & 7))
    return 'RegPaDac 0x%02X: %s' % (raw, mode)


def _decode_modem_config1(raw):
    ldro = 'LDRO on' if raw & 0x01 else 'LDRO off'
    return 'RegModemConfig1 0x%02X: BW=%s, CR=4/%d, %s header, CRC %s, %s' % (
        raw, BW_TABLE[(raw >> 6) & 0x03], 4 + ((raw >> 3) & 0x07),
        'implicit' if raw & 0x04 else 'explicit', 'on' if raw & 0x02 else 'off', ldro)


def _decode_modem_config2(raw):
    return 'RegModemConfig2 0x%02X: SF=%d, TxContinuous %s, AGC auto %s, SymbTimeout[9:8]=%d' % (
        raw, (raw >> 4) & 0x0F, 'on' if raw & 0x08 else 'off',
        'on' if raw & 0x04 else 'off', raw & 0x03)


def _irq_names(raw):
    names = [name for mask, name in IRQ_NAMES if raw & mask]
    return ', '.join(names) if names else 'none'


def _decode_irq_flags(raw):
    return 'RegIrqFlags 0x%02X: %s' % (raw, _irq_names(raw))


def _signed8(raw):
    return raw - 256 if raw & 0x80 else raw


def _warn_tag(msg):
    """Short (<= 5 char) tag for a warning message, used as the narrow-zoom tier."""
    m = msg.lower()
    if 'chip id' in m or 'device id' in m or 'version' in m:
        return 'ID?'
    if 'address' in m:
        return 'ADDR?'
    if any(k in m for k in ('length', 'byte', 'short', 'missing', 'expected', 'no data', 'empty', 'without')):
        return 'LEN?'
    if any(k in m for k in ('unknown', 'unexpected', 'invalid', 'undefined', 'reserved', 'out of range')):
        return 'BAD?'
    return 'WARN'


def _with_short(strings):
    """Data/status annotations carry >= 3 tiers (long, medium, short); if a
    call site supplied fewer, derive the missing tier from the existing text
    (leading name token, <= 8 chars when it becomes the shortest tier) so a
    narrow PulseView zoom still has something to show."""
    strings = list(strings)
    if len(strings) >= 3 or not strings:
        return strings

    def lead(text):
        text = text.strip()
        n = 0
        while n < len(text) and (text[n].isalnum() or text[n] in '_→'):
            n += 1
        return text[:n]

    first = strings[0]
    words = first.split()
    for cand in (lead(strings[-1])[:8], lead(first), ' '.join(words[:2]).rstrip(':,'),
                 ' '.join(words[:3]).rstrip(':,'), lead(first)[:8]):
        if len(strings) >= 3:
            break
        if cand and cand not in strings and len(cand) < len(first):
            i = 0
            while i < len(strings) and len(strings[i]) > len(cand):
                i += 1
            strings.insert(i, cand)
    return strings


class Decoder(srd.Decoder):
    api_version = 3
    id = 'sx1272'
    name = 'SX1272'
    longname = 'Semtech SX1272 / SX1273 LoRa transceiver'
    desc = 'Decode SX1272 / SX1273 SPI register transactions.'
    license = 'gplv2+'
    inputs = ['spi']
    outputs = ['sx1272']
    tags = ['IC', 'Comms', 'LoRa']

    annotations = (
        ('reg-write',    'Register write'),
        ('reg-read',     'Register read'),
        ('op-mode',      'Operating mode change'),
        ('pa-config',    'TX power configuration'),
        ('modem-config', 'Modem configuration'),
        ('irq-flags',    'IRQ flags'),
        ('frequency',    'Carrier frequency change'),
        ('link',         'RSSI / SNR readout'),
        ('warning',      'Warning'),
        ('tx-start',     'TX started (tx_duration_start)'),
        ('tx-done',      'TX done (tx_duration_done)'),
    )
    annotation_rows = (
        ('data',     'Data',     (ANN_REG_WRITE, ANN_REG_READ, ANN_OP_MODE,
                                   ANN_PA_CONFIG, ANN_MODEM, ANN_IRQ_FLAGS,
                                   ANN_FREQUENCY, ANN_LINK)),
        ('timing',   'Timing',   (ANN_TX_START, ANN_TX_DONE)),
        ('warnings', 'Warnings', (ANN_WARNING,)),
    )

    def put(self, ss, es, out, data):
        if out == self.out_ann:
            tiered = self.__dict__.get('_tiered')
            if tiered is None:
                tiered = self._tiered = {
                    c for rid, _title, classes in self.annotation_rows
                    if rid not in ('timing', 'warnings') for c in classes}
            if data[0] in tiered:
                data = [data[0], _with_short(data[1])]
        super().put(ss, es, out, data)

    def __init__(self):
        self.reset()

    def reset(self):
        self.mosi_buf    = []
        self.miso_buf    = []
        self.ss_block    = None
        self.cs_active   = False
        self.ss          = None
        self.es          = None
        # Set on a RegOpMode write entering TX, cleared on the first RegIrqFlags
        # read with TxDone set (tx_duration check, specs/comms/sx1272_timing.conf).
        self._tx_pending = False
        # Last bytes seen of the three Frf registers, to show MHz once complete.
        self._frf = {0x06: None, 0x07: None, 0x08: None}

    def start(self):
        self.out_ann = self.register(srd.OUTPUT_ANN)
        self.out_python = self.register(srd.OUTPUT_PYTHON)

    def _warn(self, ss, es, msg):
        self.put(ss, es, self.out_ann, [ANN_WARNING, [msg, _warn_tag(msg)]])

    def _frequency_note(self, reg, val):
        self._frf[reg] = val
        if all(v is not None for v in self._frf.values()):
            frf = (self._frf[0x06] << 16) | (self._frf[0x07] << 8) | self._frf[0x08]
            return frf * FXOSC_HZ / (1 << 19) / 1e6
        return None

    def _finish_transaction(self):
        if not self.cs_active or not self.mosi_buf:
            return
        ss, es = self.ss_block, self.ss
        self.put(ss, es, self.out_python, ('SPI_TRANSFER', (bytes(self.mosi_buf), bytes(self.miso_buf))))
        first = self.mosi_buf[0]
        is_write, reg, name = _reg_name(first)

        if not is_write:
            resp = self.miso_buf[1:] if len(self.miso_buf) > 1 else []
            if not resp:
                self._warn(ss, es, 'Read of %s without data byte' % name)
                return
            if reg == 0x12 and self._tx_pending and (resp[0] & 0x08):
                self._tx_pending = False
                self.put(ss, es, self.out_ann,
                         [ANN_TX_DONE, ['tx_duration_done: RegIrqFlags read with TxDone set',
                                         'tx_duration_done', 'TX✓']])
            if reg == 0x42:
                ver = resp[0]
                ok = ' (SX1272/SX1273 OK)' if ver == 0x22 else ' (expected 0x22!)'
                self.put(ss, es, self.out_ann,
                         [ANN_REG_READ, ['Read %s: 0x%02X%s' % (name, ver, ok), '%s=0x%02X' % (name, ver)]])
                if ver != 0x22:
                    self._warn(ss, es, 'Unexpected chip version 0x%02X (expected 0x22)' % ver)
                return
            if reg == 0x00:
                short = ' '.join('0x%02X' % b for b in resp[:16])
                self.put(ss, es, self.out_ann,
                         [ANN_REG_READ, ['FIFO read (%d B): %s' % (len(resp), short), 'FIFO[%d]' % len(resp)]])
                self.put(ss, es, self.out_python, ('FIFO_READ', bytes(resp)))
                return
            if reg == 0x12:
                self.put(ss, es, self.out_ann,
                         [ANN_IRQ_FLAGS, ['Read ' + _decode_irq_flags(resp[0]), 'IRQ=0x%02X' % resp[0]]])
                self.put(ss, es, self.out_python, ('REG_READ', (reg, bytes(resp))))
                return
            if reg == 0x1B:
                self.put(ss, es, self.out_ann,
                         [ANN_LINK, ['RSSI: %d dBm' % (RSSI_OFFSET + resp[0]), '%d dBm' % (RSSI_OFFSET + resp[0])]])
                return
            if reg == 0x19:
                self.put(ss, es, self.out_ann,
                         [ANN_LINK, ['Packet SNR: %.2f dB' % (_signed8(resp[0]) / 4.0),
                                     '%.2f dB' % (_signed8(resp[0]) / 4.0)]])
                return
            if reg == 0x1A:
                self.put(ss, es, self.out_ann,
                         [ANN_LINK, ['Packet RSSI raw: %d (%d dBm before SNR correction)' % (resp[0], RSSI_OFFSET + resp[0]),
                                     'PktRssi=%d' % resp[0]]])
                return
            if len(resp) == 1:
                self.put(ss, es, self.out_ann,
                         [ANN_REG_READ, ['Read %s: 0x%02X' % (name, resp[0]), '%s=0x%02X' % (name, resp[0])]])
                self.put(ss, es, self.out_python, ('REG_READ', (reg, bytes(resp))))
                return
            short = ' '.join('0x%02X' % b for b in resp[:8])
            self.put(ss, es, self.out_ann,
                     [ANN_REG_READ, ['Read %s: %s' % (name, short), '%s[%d]' % (name, len(resp))]])
            self.put(ss, es, self.out_python, ('REG_READ', (reg, bytes(resp))))
            return

        # Write: address byte + 1 or more data bytes
        if len(self.mosi_buf) < 2:
            self._warn(ss, es, 'Write to %s without data byte' % name)
            return

        val = self.mosi_buf[1]
        self.put(ss, es, self.out_python, ('REG_WRITE', (reg, bytes(self.mosi_buf[1:]))))

        if reg == 0x00:
            payload = self.mosi_buf[1:]
            short = ' '.join('0x%02X' % b for b in payload[:16])
            self.put(ss, es, self.out_ann,
                     [ANN_REG_WRITE, ['FIFO write (%d B): %s' % (len(payload), short), 'FIFO[%d]' % len(payload)]])
            return
        if reg == 0x01:
            if (val & 0x07) == 0x03:
                self._tx_pending = True
                self.put(ss, es, self.out_ann,
                         [ANN_TX_START, ['tx_duration_start: RegOpMode write entering TX',
                                          'tx_duration_start', 'TX▶']])
            self.put(ss, es, self.out_ann,
                     [ANN_OP_MODE, [_decode_op_mode(val), OP_MODE_NAMES.get(val & 0x07, 'mode'), 'OpMode']])
            return
        if reg == 0x09:
            self.put(ss, es, self.out_ann, [ANN_PA_CONFIG, [_decode_pa_config(val), 'PA=0x%02X' % val]])
            return
        if reg == 0x5A:
            self.put(ss, es, self.out_ann, [ANN_PA_CONFIG, [_decode_pa_dac(val), 'PaDac=0x%02X' % val]])
            return
        if reg == 0x1D:
            self.put(ss, es, self.out_ann, [ANN_MODEM, [_decode_modem_config1(val), 'ModemCfg1=0x%02X' % val]])
            return
        if reg == 0x1E:
            self.put(ss, es, self.out_ann, [ANN_MODEM, [_decode_modem_config2(val), 'ModemCfg2=0x%02X' % val]])
            return
        if reg == 0x12:
            self.put(ss, es, self.out_ann,
                     [ANN_IRQ_FLAGS, ['Clear ' + _decode_irq_flags(val), 'IRQ=0x%02X' % val]])
            return
        if reg in (0x06, 0x07, 0x08):
            mhz = self._frequency_note(reg, val)
            text = '%s=0x%02X' % (name, val)
            if mhz is not None:
                self.put(ss, es, self.out_ann,
                         [ANN_FREQUENCY, ['%s -> carrier %.4f MHz' % (text, mhz), '%.3f MHz' % mhz]])
            else:
                self.put(ss, es, self.out_ann, [ANN_FREQUENCY, [text, name]])
            return

        if len(self.mosi_buf) == 2:
            self.put(ss, es, self.out_ann,
                     [ANN_REG_WRITE, ['Write %s: 0x%02X' % (name, val), '%s=0x%02X' % (name, val)]])
            return

        data = ' '.join('0x%02X' % b for b in self.mosi_buf[1:9])
        self.put(ss, es, self.out_ann,
                 [ANN_REG_WRITE, ['Write %s: %s' % (name, data), '%s[%d]' % (name, len(self.mosi_buf) - 1)]])

    def decode(self, ss, es, data):
        ptype, pdata = data
        self.es = es
        if ptype == 'CS_ASSERT':
            self._finish_transaction()
            self.mosi_buf  = []
            self.miso_buf  = []
            self.ss_block  = ss
            self.cs_active = True
            self.ss = ss
        elif ptype == 'CS_DEASSERT':
            self._finish_transaction()
            self.cs_active = False
            self.ss        = es
        elif ptype == 'DATA':
            mosi, miso = pdata
            self.mosi_buf.append(mosi)
            self.miso_buf.append(miso)
            self.ss = es
