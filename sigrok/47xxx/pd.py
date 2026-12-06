import sigrokdecode as srd

# SRAM array: op code 1010 + A2 A1 -> 0x50, 0x52, 0x54, 0x56.
# Control registers: op code 0011 + A2 A1 -> 0x18, 0x1A, 0x1C, 0x1E.
SRAM_ADDRS = (0x50, 0x52, 0x54, 0x56)
CTRL_ADDRS = (0x18, 0x1A, 0x1C, 0x1E)

REG_STATUS = 0x00
REG_COMMAND = 0x55
CMD_STORE = 0x33
CMD_RECALL = 0xDD

(ANN_MEM_WRITE, ANN_MEM_READ, ANN_PTR_WRITE, ANN_STATUS_WRITE, ANN_STATUS_READ,
 ANN_COMMAND, ANN_WARNING) = range(7)


def _hex(data):
    return ' '.join('0x%02X' % b for b in data)


def _status_text(v):
    return 'AM=%d BP=%d ASE=%d EVENT=%d' % ((v >> 7) & 1, (v >> 2) & 7, (v >> 1) & 1, v & 1)


class Decoder(srd.Decoder):
    api_version = 3
    id = '47xxx'
    name = '47XXX'
    longname = '47L04/47C04/47L16/47C16 I2C EERAM'
    desc = 'Decode 47XXX I2C EERAM SRAM accesses, STATUS register accesses and Software Store / Recall commands.'
    license = 'gplv2+'
    inputs = ['i2c']
    outputs = ['47xxx']
    tags = ['IC', 'Memory']

    annotations = (
        ('mem-write', 'SRAM write'),
        ('mem-read', 'SRAM read'),
        ('ptr-write', 'Address pointer write'),
        ('status-write', 'STATUS write'),
        ('status-read', 'STATUS read'),
        ('command', 'COMMAND'),
        ('warning', 'Warning'),
    )
    annotation_rows = (
        ('data', 'Data', (ANN_MEM_WRITE, ANN_MEM_READ, ANN_PTR_WRITE)),
        ('control', 'Control', (ANN_STATUS_WRITE, ANN_STATUS_READ, ANN_COMMAND)),
        ('warnings', 'Warnings', (ANN_WARNING,)),
    )

    def __init__(self):
        self.reset()

    def reset(self):
        self.state = 'IDLE'      # IDLE, WRITE, READ
        self.ctrl = False        # transaction addressed to a control register address
        self.a21 = 0
        self.wbytes = []
        self.rbytes = []
        self.ptr = None          # address pointer set by this transaction
        self.cur = None          # next SRAM address after the previous access
        self.ss_phase = None

    def start(self):
        self.out_ann = self.register(srd.OUTPUT_ANN)
        self.out_python = self.register(srd.OUTPUT_PYTHON)

    def _warn(self, ss, es, msg, tag):
        self.put(ss, es, self.out_ann, [ANN_WARNING, [msg, tag]])

    # -- control registers ------------------------------------------------

    def _flush_ctrl_write(self, es):
        w = self.wbytes
        ss = self.ss_phase
        if not w:
            return
        reg, data = w[0], w[1:]
        if reg not in (REG_STATUS, REG_COMMAND):
            self._warn(ss, es, 'Invalid control register address 0x%02X (only 0x00 and 0x55)' % reg, 'REG?')
            return
        if not data:
            self.ptr = reg
            self.put(ss, es, self.out_ann, [ANN_PTR_WRITE, [
                'Control address pointer → 0x%02X' % reg, 'PTR 0x%02X' % reg, 'PTR']])
            return
        if reg == REG_STATUS:
            v = data[-1]
            self.put(ss, es, self.out_ann, [ANN_STATUS_WRITE, [
                'STATUS write 0x%02X (%s)' % (v, _status_text(v)), 'STATUS W 0x%02X' % v, 'STATUS W']])
            self.put(ss, es, self.out_python, ('REG_WRITE', (REG_STATUS, bytes(data))))
            if len(data) > 1:
                self._warn(ss, es, 'STATUS write with %d data bytes (last one wins)' % len(data), 'LEN?')
            return
        # COMMAND
        if len(data) != 1 or data[0] not in (CMD_STORE, CMD_RECALL):
            self._warn(ss, es, 'Invalid COMMAND %s (expect exactly 0x33 Store or 0xDD Recall)' % _hex(data), 'CMD?')
            self.put(ss, es, self.out_python, ('REG_WRITE', (REG_COMMAND, bytes(data))))
            return
        name = 'Software Store' if data[0] == CMD_STORE else 'Software Recall'
        self.put(ss, es, self.out_ann, [ANN_COMMAND, [
            'COMMAND 0x%02X: %s' % (data[0], name), name, 'CMD']])
        self.put(ss, es, self.out_python, ('COMMAND', name.split()[1].upper()))
        self.put(ss, es, self.out_python, ('REG_WRITE', (REG_COMMAND, bytes(data))))

    def _flush_ctrl_read(self, es):
        r = self.rbytes
        ss = self.ss_phase
        if not r:
            return
        reg = REG_STATUS if self.ptr is None else self.ptr
        if reg != REG_STATUS:
            self._warn(ss, es, 'Read of register 0x%02X (COMMAND is write-only)' % reg, 'REG?')
            return
        v = r[0]
        self.put(ss, es, self.out_ann, [ANN_STATUS_READ, [
            'STATUS read 0x%02X (%s)' % (v, _status_text(v)), 'STATUS R 0x%02X' % v, 'STATUS R']])
        self.put(ss, es, self.out_python, ('REG_READ', (REG_STATUS, bytes(r))))

    # -- SRAM ---------------------------------------------------------------

    def _size_hint(self, addr, n):
        # 47X04 ends at 0x1FF, 47X16 at 0x7FF; only flag what is impossible for both.
        return addr + n > 0x800

    def _flush_write(self, es):
        w = self.wbytes
        ss = self.ss_phase
        if not w:
            return
        if len(w) < 2:
            self._warn(ss, es, 'Incomplete address (%d of 2 bytes)' % len(w), 'ADDR?')
            return
        addr = (w[0] << 8) | w[1]
        if addr > 0x7FF:
            self._warn(ss, es, 'Address 0x%04X is outside 0x000-0x7FF' % addr, 'ADDR?')
        data = w[2:]
        if not data:
            self.ptr = addr
            self.put(ss, es, self.out_ann, [ANN_PTR_WRITE, [
                'Address pointer → 0x%03X' % addr, 'PTR 0x%03X' % addr, 'PTR']])
            self.put(ss, es, self.out_python, ('REG_WRITE', (addr, b'')))
            return
        n = len(data)
        kind = 'Byte write' if n == 1 else 'Sequential write'
        self.put(ss, es, self.out_ann, [ANN_MEM_WRITE, [
            '%s @ 0x%03X +%d: %s' % (kind, addr, n, _hex(data)),
            'W 0x%03X %d B' % (addr, n), 'W']])
        self.put(ss, es, self.out_python, ('REG_WRITE', (addr, bytes(data))))
        if self._size_hint(addr, n):
            self._warn(ss, es, 'Write wraps past the last address to 0x000', 'WRAP')
        self.cur = addr + n

    def _flush_read(self, es):
        r = self.rbytes
        ss = self.ss_phase
        if not r:
            return
        n = len(r)
        if self.ptr is not None:
            addr = self.ptr
            kind = 'Random read' if n == 1 else 'Sequential read'
        elif self.cur is not None:
            addr = self.cur
            kind = 'Current address read'
        else:
            self.put(ss, es, self.out_ann, [ANN_MEM_READ, [
                'Current address read (address unknown) +%d: %s' % (n, _hex(r)), 'R %d B' % n, 'R']])
            self.put(ss, es, self.out_python, ('REG_READ', (None, bytes(r))))
            return
        self.put(ss, es, self.out_ann, [ANN_MEM_READ, [
            '%s @ 0x%03X +%d: %s' % (kind, addr, n, _hex(r)),
            'R 0x%03X %d B' % (addr, n), 'R']])
        self.put(ss, es, self.out_python, ('REG_READ', (addr, bytes(r))))
        if self._size_hint(addr, n):
            self._warn(ss, es, 'Read wraps past the last address to 0x000', 'WRAP')
        self.cur = addr + n

    def _finish(self, es, restart=False):
        if self.state == 'WRITE':
            w = self.wbytes
            if restart and self.ctrl and len(w) == 1:
                if w[0] in (REG_STATUS, REG_COMMAND):
                    self.ptr = w[0]
                else:
                    self._warn(self.ss_phase, es, 'Invalid control register address 0x%02X' % w[0], 'REG?')
            elif restart and not self.ctrl and len(w) == 2:
                # Address phase of a random read: keep the pointer for the read.
                addr = (w[0] << 8) | w[1]
                if addr > 0x7FF:
                    self._warn(self.ss_phase, es, 'Address 0x%04X is outside 0x000-0x7FF' % addr, 'ADDR?')
                self.ptr = addr
            elif self.ctrl:
                self._flush_ctrl_write(es)
            else:
                self._flush_write(es)
        elif self.state == 'READ':
            if self.ctrl:
                self._flush_ctrl_read(es)
            else:
                self._flush_read(es)
        if not restart:
            self.ptr = None
        self.state = 'IDLE'

    def decode(self, ss, es, data):
        ptype, pdata = data
        if ptype == 'START':
            self._finish(ss)
            self.ctrl = False
            self.ptr = None
            self.wbytes = []
            self.rbytes = []
        elif ptype == 'START REPEAT':
            self._finish(ss, restart=True)
            self.rbytes = []
        elif ptype in ('ADDRESS WRITE', 'ADDRESS READ'):
            if pdata in CTRL_ADDRS:
                self.ctrl = True
                self.a21 = (pdata & 0x06) >> 1
            elif pdata in SRAM_ADDRS:
                self.ctrl = False
                self.a21 = (pdata & 0x06) >> 1
            else:
                self.state = 'IDLE'
                return
            self.ss_phase = ss
            if ptype == 'ADDRESS WRITE':
                self.state = 'WRITE'
                self.wbytes = []
            else:
                self.state = 'READ'
                self.rbytes = []
        elif ptype == 'DATA WRITE' and self.state == 'WRITE':
            self.wbytes.append(pdata)
        elif ptype == 'DATA READ' and self.state == 'READ':
            self.rbytes.append(pdata)
        elif ptype == 'STOP':
            self._finish(es)
