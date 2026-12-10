import math

import sigrokdecode as srd

ADDRS = {0x6A, 0x6B}

REGS = {
    0x01: 'FUNC_CFG_ACCESS', 0x04: 'SENSOR_SYNC_TIME_FRAME', 0x05: 'SENSOR_SYNC_RES_RATIO',
    0x06: 'FIFO_CTRL1', 0x07: 'FIFO_CTRL2', 0x08: 'FIFO_CTRL3', 0x09: 'FIFO_CTRL4',
    0x0A: 'FIFO_CTRL5', 0x0B: 'DRDY_PULSE_CFG_G', 0x0D: 'INT1_CTRL', 0x0E: 'INT2_CTRL',
    0x0F: 'WHO_AM_I', 0x10: 'CTRL1_XL', 0x11: 'CTRL2_G', 0x12: 'CTRL3_C', 0x13: 'CTRL4_C',
    0x14: 'CTRL5_C', 0x15: 'CTRL6_C', 0x16: 'CTRL7_G', 0x17: 'CTRL8_XL', 0x18: 'CTRL9_XL',
    0x19: 'CTRL10_C', 0x1A: 'MASTER_CONFIG', 0x1B: 'WAKE_UP_SRC', 0x1C: 'TAP_SRC',
    0x1D: 'D6D_SRC', 0x1E: 'STATUS_REG',
    0x20: 'OUT_TEMP_L', 0x21: 'OUT_TEMP_H',
    0x22: 'OUTX_L_G', 0x23: 'OUTX_H_G', 0x24: 'OUTY_L_G', 0x25: 'OUTY_H_G',
    0x26: 'OUTZ_L_G', 0x27: 'OUTZ_H_G',
    0x28: 'OUTX_L_XL', 0x29: 'OUTX_H_XL', 0x2A: 'OUTY_L_XL', 0x2B: 'OUTY_H_XL',
    0x2C: 'OUTZ_L_XL', 0x2D: 'OUTZ_H_XL',
    0x3A: 'FIFO_STATUS1', 0x3B: 'FIFO_STATUS2', 0x3C: 'FIFO_STATUS3', 0x3D: 'FIFO_STATUS4',
    0x3E: 'FIFO_DATA_OUT_L', 0x3F: 'FIFO_DATA_OUT_H',
    0x40: 'TIMESTAMP0_REG', 0x41: 'TIMESTAMP1_REG', 0x42: 'TIMESTAMP2_REG',
    0x49: 'STEP_TIMESTAMP_L', 0x4A: 'STEP_TIMESTAMP_H', 0x4B: 'STEP_COUNTER_L',
    0x4C: 'STEP_COUNTER_H', 0x53: 'FUNC_SRC1', 0x54: 'FUNC_SRC2', 0x55: 'WRIST_TILT_IA',
    0x58: 'TAP_CFG', 0x59: 'TAP_THS_6D', 0x5A: 'INT_DUR2', 0x5B: 'WAKE_UP_THS',
    0x5C: 'WAKE_UP_DUR', 0x5D: 'FREE_FALL', 0x5E: 'MD1_CFG', 0x5F: 'MD2_CFG',
    0x60: 'MASTER_CMD_CODE', 0x61: 'SENS_SYNC_SPI_ERROR_CODE',
    0x73: 'X_OFS_USR', 0x74: 'Y_OFS_USR', 0x75: 'Z_OFS_USR',
}
for _i in range(18):                   # SENSORHUB1_REG .. SENSORHUB18_REG
    REGS[0x2E + _i if _i < 12 else 0x4D + _i - 12] = 'SENSORHUB%d_REG' % (_i + 1)
for _i, _n in enumerate(('X_L', 'X_H', 'Y_L', 'Y_H', 'Z_L', 'Z_H')):
    REGS[0x66 + _i] = 'OUT_MAG_RAW_' + _n

BANK_A_REGS = {
    0x0F: 'CONFIG_PEDO_THS_MIN', 0x13: 'SM_THS', 0x14: 'PEDO_DEB_REG', 0x15: 'STEP_COUNT_DELTA',
}

CONFIG_REGS = {0x01, 0x06, 0x07, 0x08, 0x09, 0x0A, 0x0B, 0x0D, 0x0E, 0x10, 0x11, 0x12, 0x13,
               0x14, 0x15, 0x16, 0x17, 0x19, 0x58, 0x59, 0x5A, 0x5B, 0x5C, 0x5D, 0x5E, 0x5F}

ODR_XL = {0: 'power-down', 1: '12.5Hz', 2: '26Hz', 3: '52Hz', 4: '104Hz', 5: '208Hz', 6: '416Hz',
          7: '833Hz', 8: '1.66kHz', 9: '3.33kHz', 10: '6.66kHz', 11: '1.6Hz'}
ODR_G = {k: v for k, v in ODR_XL.items() if k != 11}
FS_XL = {0: '±2g', 1: '±16g', 2: '±4g', 3: '±8g'}
FS_G = {0: '±250dps', 1: '±500dps', 2: '±1000dps', 3: '±2000dps'}
GYRO_MDPS = {0: 8.75, 1: 17.5, 2: 35.0, 3: 70.0}     # sensitivity in mdps/LSB (125 dps: 4.375)
ACCEL_MG = {0: 0.061, 1: 0.488, 2: 0.122, 3: 0.244}  # sensitivity in mg/LSB by FS_XL code
FIFO_MODE = {0: 'bypass', 1: 'FIFO', 3: 'continuous-to-FIFO', 4: 'bypass-to-continuous', 6: 'continuous'}
DECIM = {0: 'off', 1: 'x1', 2: '/2', 3: '/3', 4: '/4', 5: '/8', 6: '/16', 7: '/32'}
LPF_BW = {0: 'ftype0', 1: 'ftype1', 2: 'ftype2', 3: 'ftype3'}
HPM_G = {0: '16mHz', 1: '65mHz', 2: '260mHz', 3: '1.04Hz'}
INACT = {0: 'off', 1: 'XL 12.5Hz', 2: 'XL 12.5Hz + G sleep', 3: 'XL 12.5Hz + G power-down'}
D6D_THS = {0: '80°', 1: '70°', 2: '60°', 3: '50°'}
FF_THS = {0: '156mg', 1: '219mg', 2: '250mg', 3: '312mg', 4: '344mg', 5: '406mg', 6: '469mg', 7: '500mg'}

G = 9.80665

ANN_REG_WRITE = 0
ANN_REG_READ  = 1
ANN_SAMPLE    = 2
ANN_PTR_WRITE = 3
ANN_WARNING   = 4
# Conformance-check annotations (specs/testing_framework.md, "Conformance
# Implementation"); text is the literal check name specs/imu/lsm6dsl_timing.conf
# matches against.
ANN_RESET_RECOVERY_START = 5
ANN_RESET_RECOVERY_DONE  = 6


def _bits(raw, names):
    """Names of the set bits, MSB first; names maps bit -> name."""
    return [names[b] for b in sorted(names, reverse=True) if raw & (1 << b)]


def _flags(raw, names):
    return '|'.join(_bits(raw, names)) or 'none'


def _s16(lo, hi):
    v = (hi << 8) | lo
    return v - 0x10000 if v & 0x8000 else v


class Decoder(srd.Decoder):
    api_version = 3
    id = 'lsm6dsl'
    name = 'LSM6DSL'
    longname = 'STMicroelectronics LSM6DSL 6-axis IMU'
    desc = 'Decode LSM6DSL I2C/SPI register transactions.'
    license = 'gplv2+'
    inputs = ['i2c', 'spi']
    outputs = ['lsm6dsl']
    tags = ['IC', 'Sensor', 'IMU']

    annotations = (
        ('reg-write', 'Register write'),
        ('reg-read',  'Register read'),
        ('sample',    'Sensor sample'),
        ('ptr-write', 'Register pointer write'),
        ('warning',   'Warning'),
        ('reset-recovery-start', 'reset_recovery_start: SW_RESET set'),
        ('reset-recovery-done',  'reset_recovery_done: next transaction after reset'),
    )
    annotation_rows = (
        ('data',     'Data',     (ANN_REG_WRITE, ANN_REG_READ, ANN_SAMPLE, ANN_PTR_WRITE)),
        ('timing',   'Timing',   (ANN_RESET_RECOVERY_START, ANN_RESET_RECOVERY_DONE)),
        ('warnings', 'Warnings', (ANN_WARNING,)),
    )

    def __init__(self):
        self.reset()

    def reset(self):
        self.state = 'IDLE'
        self.addr = None
        self.is_read = False
        self.reg_ptr = None
        self.databuf = []
        self.ss_block = None
        self.spi_cmd = None
        self.spi_mosi = []
        self.spi_miso = []
        self.spi_active = False
        # tracked chip state
        self.if_inc = True
        self.accel_fs = 0
        self.gyro_mdps = 8.75
        self.bank_a = False
        self.reset_pending = False

    def start(self):
        self.out_ann = self.register(srd.OUTPUT_ANN)
        self.out_python = self.register(srd.OUTPUT_PYTHON)

    # -- output helpers ---------------------------------------------------

    def _put(self, ss, es, cls, strings):
        self.put(ss, es, self.out_ann, [cls, strings])

    def _warn(self, ss, es, msg, tag='WARN'):
        self._put(ss, es, ANN_WARNING, [msg, tag])

    # -- register decoding ------------------------------------------------

    def _decode_reg(self, reg, raw):
        if reg == 0x0F:
            return '0x%02X %s' % (raw, 'OK' if raw == 0x6A else 'unexpected (expected 0x6A)')
        if reg == 0x01:
            return _flags(raw, {7: 'FUNC_CFG_EN', 6: 'FUNC_CFG_EN_B'})
        if reg == 0x06:
            return 'FTH[7:0]=%d' % raw
        if reg == 0x07:
            return _flags(raw, {7: 'TIMER_PEDO_FIFO_EN', 6: 'TIMER_PEDO_FIFO_DRDY', 3: 'FIFO_TEMP_EN'}) + \
                ' FTH[10:8]=%d' % (raw & 7)
        if reg == 0x08:
            return 'gyro %s, accel %s' % (DECIM[(raw >> 3) & 7], DECIM[raw & 7])
        if reg == 0x09:
            return _flags(raw, {7: 'STOP_ON_FTH', 6: 'ONLY_HIGH_DATA'}) + \
                ' set3 %s set4 %s' % (DECIM[(raw >> 3) & 7], DECIM[raw & 7])
        if reg == 0x0A:
            return '%s, FIFO ODR %s' % (FIFO_MODE.get(raw & 7, '?'), ODR_XL.get((raw >> 3) & 0x0F, '?'))
        if reg == 0x0B:
            return _flags(raw, {7: 'DRDY_PULSED', 6: 'INT2_WRIST_TILT'})
        if reg == 0x0D:
            return _flags(raw, {7: 'STEP_DETECTOR', 6: 'SIGN_MOT', 5: 'FULL_FLAG', 4: 'FIFO_OVR',
                                3: 'FIFO_FTH', 2: 'BOOT', 1: 'DRDY_G', 0: 'DRDY_XL'})
        if reg == 0x0E:
            return _flags(raw, {7: 'STEP_DELTA', 6: 'STEP_OV', 5: 'FULL_FLAG', 4: 'FIFO_OVR',
                                3: 'FIFO_FTH', 2: 'DRDY_TEMP', 1: 'DRDY_G', 0: 'DRDY_XL'})
        if reg == 0x10:
            return '%s %s%s%s' % (FS_XL[(raw >> 2) & 3], ODR_XL.get(raw >> 4, '?'),
                                  ' LPF1_BW_SEL' if raw & 2 else '', ' BW0_XL' if raw & 1 else '')
        if reg == 0x11:
            fs = '±125dps' if raw & 2 else FS_G[(raw >> 2) & 3]
            return '%s %s' % (fs, ODR_G.get(raw >> 4, '?'))
        if reg == 0x12:
            return _flags(raw, {7: 'BOOT', 6: 'BDU', 5: 'H_LACTIVE', 4: 'PP_OD', 3: 'SIM',
                                2: 'IF_INC', 1: 'BLE', 0: 'SW_RESET'})
        if reg == 0x13:
            return _flags(raw, {6: 'SLEEP_G', 5: 'INT2_on_INT1', 4: 'FIFO_TEMP_EN', 3: 'DRDY_MASK',
                                2: 'I2C_disable', 1: 'LPF1_SEL_G'})
        if reg == 0x14:
            return 'accel self-test %s, gyro self-test %s%s' % (
                {0: 'off', 1: 'positive', 2: 'negative'}.get(raw & 3, '?'),
                {0: 'off', 1: 'positive', 3: 'negative'}.get((raw >> 2) & 3, '?'),
                ' ROUNDING' if raw & 0xE0 else '')
        if reg == 0x15:
            return _flags(raw, {7: 'TRIG_EN', 6: 'LVL1_EN', 5: 'LVL2_EN', 4: 'XL_HM_MODE(off)',
                                3: 'USR_OFF_W(coarse)'}) + ' FTYPE=%d' % (raw & 3)
        if reg == 0x16:
            return _flags(raw, {7: 'G_HM_MODE(off)', 6: 'HP_EN_G', 2: 'ROUNDING_STATUS'}) + \
                ' HPM_G=%s' % HPM_G[(raw >> 4) & 3]
        if reg == 0x17:
            return _flags(raw, {7: 'LPF2_XL_EN', 3: 'INPUT_COMPOSITE', 2: 'HP_SLOPE_XL_EN',
                                1: 'LOW_PASS_ON_6D'}) + ' HPCF_XL=%d' % ((raw >> 5) & 3)
        if reg == 0x19:
            return _flags(raw, {5: 'TIMER_EN', 4: 'PEDO_EN', 3: 'TILT_EN', 2: 'FUNC_EN',
                                1: 'PEDO_RST_STEP', 0: 'SIGN_MOTION_EN'})
        if reg in (0x1B,):
            return _flags(raw, {5: 'FF_IA', 4: 'SLEEP_STATE_IA', 3: 'WU_IA', 2: 'X_WU', 1: 'Y_WU', 0: 'Z_WU'})
        if reg == 0x1C:
            return _flags(raw, {6: 'TAP_IA', 5: 'SINGLE_TAP', 4: 'DOUBLE_TAP', 3: 'TAP_SIGN',
                                2: 'X_TAP', 1: 'Y_TAP', 0: 'Z_TAP'})
        if reg == 0x1D:
            return _flags(raw, {6: 'D6D_IA', 5: 'ZH', 4: 'ZL', 3: 'YH', 2: 'YL', 1: 'XH', 0: 'XL'})
        if reg == 0x1E:
            return _flags(raw, {2: 'TDA', 1: 'GDA', 0: 'XLDA'})
        if reg == 0x3B:
            return _flags(raw, {7: 'FTH', 6: 'FIFO_OVER_RUN', 5: 'FIFO_FULL_SMART', 4: 'FIFO_EMPTY'}) + \
                ' DIFF_FIFO[10:8]=%d' % (raw & 7)
        if reg == 0x53:
            return _flags(raw, {7: 'STEP_COUNT_DELTA_IA', 6: 'SIGN_MOTION_IA', 5: 'TILT_IA',
                                4: 'STEP_DETECTED', 3: 'STEP_OVERFLOW'})
        if reg == 0x58:
            return _flags(raw, {7: 'INTERRUPTS_ENABLE', 4: 'SLOPE_FDS', 3: 'TAP_X_EN', 2: 'TAP_Y_EN',
                                1: 'TAP_Z_EN', 0: 'LIR'}) + ' INACT_EN=%s' % INACT[(raw >> 5) & 3]
        if reg == 0x59:
            return '%s D6D_THS=%s TAP_THS=%d' % ('4D' if raw & 0x80 else '6D', D6D_THS[(raw >> 5) & 3], raw & 0x1F)
        if reg == 0x5A:
            return 'DUR=%d QUIET=%d SHOCK=%d' % (raw >> 4, (raw >> 2) & 3, raw & 3)
        if reg == 0x5B:
            return '%s WK_THS=%d' % ('SINGLE_DOUBLE_TAP' if raw & 0x80 else 'single-tap only', raw & 0x3F)
        if reg == 0x5C:
            return _flags(raw, {7: 'FF_DUR5', 4: 'TIMER_HR'}) + ' WAKE_DUR=%d SLEEP_DUR=%d' % ((raw >> 5) & 3, raw & 0x0F)
        if reg == 0x5D:
            return 'FF_DUR=%d FF_THS=%s' % (raw >> 3, FF_THS[raw & 7])
        if reg in (0x5E, 0x5F):
            return _flags(raw, {7: 'INT_SLEEP', 6: 'INT_SINGLE_TAP', 5: 'INT_WU', 4: 'INT_FF',
                                3: 'INT_DOUBLE_TAP', 2: 'INT_6D', 1: 'INT_TILT', 0: 'INT_TIMER'})
        if reg in (0x73, 0x74, 0x75):
            return '%d' % (raw - 256 if raw & 0x80 else raw)
        return '0x%02X' % raw

    def _track_write(self, reg, raw):
        if reg == 0x01:
            self.bank_a = (raw == 0x80)
        elif reg == 0x10:
            self.accel_fs = (raw >> 2) & 3
        elif reg == 0x11:
            self.gyro_mdps = 4.375 if raw & 2 else GYRO_MDPS[(raw >> 2) & 3]
        elif reg == 0x12:
            self.if_inc = bool(raw & 0x04)

    def _sample_text(self, reg, data):
        """Computed values for a read that covers sensor-data registers."""
        end = reg + len(data)
        parts = []
        if reg <= 0x20 and end >= 0x22:
            parts.append('T=%.2f°C' % (25.0 + _s16(data[0x20 - reg], data[0x21 - reg]) / 256.0))
        if reg <= 0x22 and end >= 0x28:
            o = 0x22 - reg
            k = self.gyro_mdps / 1000.0 * math.pi / 180.0
            g = [_s16(data[o + 2 * i], data[o + 2 * i + 1]) * k for i in range(3)]
            parts.append('g=(%.4f, %.4f, %.4f) rad/s' % tuple(g))
        if reg <= 0x28 and end >= 0x2E:
            o = 0x28 - reg
            k = ACCEL_MG[self.accel_fs] / 1000.0 * G
            a = [_s16(data[o + 2 * i], data[o + 2 * i + 1]) * k for i in range(3)]
            parts.append('a=(%.3f, %.3f, %.3f) m/s²' % tuple(a))
        return parts

    # -- transaction level -------------------------------------------------

    def _mirror_python(self, ss, es, reg, is_read, data):
        super().put(ss, es, self.out_python,
                    ('REG_READ' if is_read else 'REG_WRITE', (reg, bytes(b & 0xFF for b in data))))

    def _transaction(self, ss, es, is_read, reg, data):
        name = BANK_A_REGS.get(reg, 'bank A 0x%02X' % reg) if self.bank_a and reg != 0x01 \
            else REGS.get(reg, 'Reg[0x%02X]' % reg)

        # reset_recovery_done: the first transaction after the SW_RESET write.
        if self.reset_pending:
            self.reset_pending = False
            self._put(ss, es, ANN_RESET_RECOVERY_DONE,
                      ['reset_recovery_done: next transaction after reset', 'reset_recovery_done', 'RR✓'])

        if is_read:
            if not data:
                return
            self._mirror_python(ss, es, reg, True, data)
            if len(data) > 1 and not self.if_inc and reg != 0x3E:
                self._warn(ss, es, 'Burst read of %d bytes at 0x%02X with IF_INC = 0 returns one register repeatedly' %
                           (len(data), reg), 'INC?')
            if not self.bank_a:
                if 0x20 <= reg <= 0x2D and len(data) >= 2 and (reg + len(data) > 0x22):
                    parts = self._sample_text(reg, data)
                    if parts:
                        self._put(ss, es, ANN_SAMPLE,
                                  ['Read %s..: %s' % (name, ', '.join(parts)), ', '.join(parts), 'S'])
                        return
                if reg == 0x40 and len(data) >= 3:
                    v = data[0] | (data[1] << 8) | (data[2] << 16)
                    self._put(ss, es, ANN_REG_READ, ['Read TIMESTAMP: %d' % v, 'TS %d' % v, 'TS'])
                    return
                if reg == 0x4B and len(data) >= 2:
                    v = data[0] | (data[1] << 8)
                    self._put(ss, es, ANN_REG_READ, ['Read STEP_COUNTER: %d steps' % v, 'STEPS %d' % v, 'ST'])
                    return
                if reg == 0x0F:
                    self._put(ss, es, ANN_REG_READ,
                              ['Read WHO_AM_I: %s' % self._decode_reg(0x0F, data[0]),
                               'R WHO_AM_I 0x%02X' % data[0], 'ID'])
                    if data[0] != 0x6A:
                        self._warn(ss, es, 'WHO_AM_I 0x%02X does not match 0x6A' % data[0], 'ID?')
                    return
            if len(data) == 1:
                text = '0x%02X' % data[0] if self.bank_a else self._decode_reg(reg, data[0])
                self._put(ss, es, ANN_REG_READ,
                          ['Read %s: %s' % (name, text), 'R %s 0x%02X' % (name, data[0]), 'R'])
            else:
                self._put(ss, es, ANN_REG_READ,
                          ['Read %s: %d bytes %s' % (name, len(data), ' '.join('%02X' % b for b in data)),
                           'R %s [%d]' % (name, len(data)), 'R'])
            return

        # write
        if not data:
            self._put(ss, es, ANN_PTR_WRITE, ['Pointer → %s (0x%02X)' % (name, reg), 'PTR 0x%02X' % reg, 'PTR'])
            return
        self._mirror_python(ss, es, reg, False, data)
        if reg in CONFIG_REGS and len(data) > 1 and not self.bank_a:
            self._warn(ss, es, 'Write of %d bytes to configuration register %s: burst writes are not supported' %
                       (len(data), name), 'LEN?')
        raw = data[0]
        if reg == 0x01 and raw not in (0x00, 0x80):
            self._warn(ss, es, 'FUNC_CFG_ACCESS written with 0x%02X: only 0x80 and 0x00 are allowed' % raw, 'BANK?')
        text = '0x%02X' % raw if self.bank_a and reg != 0x01 else self._decode_reg(reg, raw)
        self._put(ss, es, ANN_REG_WRITE,
                  ['Write %s: %s' % (name, text), 'W %s 0x%02X' % (name, raw), 'W'])
        if reg == 0x12 and (raw & 0x01) and not self.bank_a:
            self.reset_pending = True
            self._put(ss, es, ANN_RESET_RECOVERY_START,
                      ['reset_recovery_start: SW_RESET set', 'reset_recovery_start', 'RR▶'])
        self._track_write(reg, raw)

    # -- I2C / SPI front ends ----------------------------------------------

    def _finish_i2c(self):
        if self.state not in ('GET_DATA_WRITE', 'GET_DATA_READ', 'GET_REG_PTR'):
            return
        if self.reg_ptr is None:
            return
        self._transaction(self.ss_block, self.es, self.is_read, self.reg_ptr, list(self.databuf))

    def _decode_i2c(self, ss, es, ptype, pdata):
        if ptype in ('START', 'START REPEAT'):
            if ptype == 'START REPEAT' and self.state == 'GET_REG_PTR':
                pass
            else:
                self._finish_i2c()
                self.databuf = []
                self.is_read = False
                self.reg_ptr = None if ptype == 'START' else self.reg_ptr
            self.ss_block = ss
            self.state = 'GET_ADDR'
        elif ptype in ('ADDRESS READ', 'ADDRESS WRITE'):
            if pdata not in ADDRS:
                self.state = 'IDLE'
                return
            self.addr = pdata
            self.is_read = (ptype == 'ADDRESS READ')
            if self.is_read:
                self.databuf = []
                self.state = 'GET_DATA_READ'
            else:
                self.state = 'GET_REG_PTR'
        elif ptype == 'DATA WRITE':
            if self.state == 'GET_REG_PTR':
                self.reg_ptr = pdata
                self.databuf = []
                self.state = 'GET_DATA_WRITE'
            elif self.state == 'GET_DATA_WRITE':
                self.databuf.append(pdata)
        elif ptype == 'DATA READ':
            if self.state == 'GET_DATA_READ':
                self.databuf.append(pdata)
        elif ptype == 'STOP':
            self._finish_i2c()
            self.state = 'IDLE'
            self.databuf = []

    def _finish_spi(self, es):
        if not self.spi_active or self.spi_cmd is None:
            return
        cmd = self.spi_cmd
        is_read = bool(cmd & 0x80)
        reg = cmd & 0x7F
        data = self.spi_miso if is_read else self.spi_mosi
        self._transaction(self.ss_block, es, is_read, reg, list(data))
        self.spi_active = False
        self.spi_cmd = None

    def _decode_spi(self, ss, es, data):
        ptype = data[0]
        if ptype == 'CS-CHANGE':
            _old, new = data[1], data[2]
            if new == 0:                       # chip select asserted (active low)
                self.spi_active = True
                self.spi_cmd = None
                self.spi_mosi = []
                self.spi_miso = []
                self.ss_block = ss
            else:
                self._finish_spi(es)
        elif ptype == 'DATA' and self.spi_active:
            mosi, miso = data[1], data[2]
            if self.spi_cmd is None:
                self.spi_cmd = mosi
                self.es = es
            else:
                self.spi_mosi.append(mosi)
                self.spi_miso.append(miso)
                self.es = es

    def decode(self, ss, es, data):
        self.ss, self.es = ss, es
        if data[0] in ('CS-CHANGE', 'DATA') and len(data) == 3:
            self._decode_spi(ss, es, data)
        else:
            ptype, pdata = data
            self._decode_i2c(ss, es, ptype, pdata)
