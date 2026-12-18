package imu

import (
	"fmt"
	"github.com/tuhde/Periph/go/periph"
	"math"
	"sync"
	"time"

	"github.com/tuhde/Periph/go/periph/connection"
)

// LSM6DSL register map.
const (
	regLsmFuncCfgAccess = 0x01
	regLsmFifoCtrl1     = 0x06
	regLsmFifoCtrl2     = 0x07
	regLsmFifoCtrl3     = 0x08
	regLsmFifoCtrl4     = 0x09
	regLsmFifoCtrl5     = 0x0A
	regLsmDrdyPulse     = 0x0B
	regLsmInt1Ctrl      = 0x0D
	regLsmInt2Ctrl      = 0x0E
	regLsmWhoAmI        = 0x0F
	regLsmCtrl1Xl       = 0x10
	regLsmCtrl2G        = 0x11
	regLsmCtrl3C        = 0x12
	regLsmCtrl4C        = 0x13
	regLsmCtrl5C        = 0x14
	regLsmCtrl6C        = 0x15
	regLsmCtrl7G        = 0x16
	regLsmCtrl8Xl       = 0x17
	regLsmCtrl10C       = 0x19
	regLsmWakeUpSrc     = 0x1B
	regLsmStatus        = 0x1E
	regLsmOutTempL      = 0x20
	regLsmOutxLG        = 0x22
	regLsmOutxLXl       = 0x28
	regLsmFifoStatus1   = 0x3A
	regLsmFifoStatus2   = 0x3B
	regLsmFifoStatus3   = 0x3C
	regLsmFifoData      = 0x3E
	regLsmTimestamp0    = 0x40
	regLsmTimestamp2    = 0x42
	regLsmStepCounter   = 0x4B
	regLsmFuncSrc1      = 0x53
	regLsmTapCfg        = 0x58
	regLsmTapThs6D      = 0x59
	regLsmIntDur2       = 0x5A
	regLsmWakeUpThs     = 0x5B
	regLsmWakeUpDur     = 0x5C
	regLsmFreeFall      = 0x5D
	regLsmMd1Cfg        = 0x5E
	regLsmMd2Cfg        = 0x5F
	regLsmXOfsUsr       = 0x73

	lsmBankAPedoThs = 0x0F
	lsmBankASmThs   = 0x13
	lsmBankAPedoDeb = 0x14

	whoAmILsm6dslValue = 0x6A
)

// LSM6DSL interrupt source bits, returned by PollInterrupt and accepted by
// EnableInterrupt / DisableInterrupt.
const (
	LSM6DSLSourceDataReadyXL       uint16 = 0x0001
	LSM6DSLSourceDataReadyG        uint16 = 0x0002
	LSM6DSLSourceDataReadyTemp     uint16 = 0x0004
	LSM6DSLSourceFifoThreshold     uint16 = 0x0008
	LSM6DSLSourceFifoOverrun       uint16 = 0x0010
	LSM6DSLSourceFifoFull          uint16 = 0x0020
	LSM6DSLSourceWakeUp            uint16 = 0x0040
	LSM6DSLSourceFreeFall          uint16 = 0x0080
	LSM6DSLSourceSleep             uint16 = 0x0100
	LSM6DSLSourceSingleTap         uint16 = 0x0200
	LSM6DSLSourceDoubleTap         uint16 = 0x0400
	LSM6DSLSourceOrientation       uint16 = 0x0800
	LSM6DSLSourceTilt              uint16 = 0x1000
	LSM6DSLSourceStepDetected      uint16 = 0x2000
	LSM6DSLSourceSignificantMotion uint16 = 0x4000
	LSM6DSLSourceStepOverflow      uint16 = 0x8000
)

const (
	lsmG      = 9.80665
	lsmDegRad = math.Pi / 180.0

	lsmFuncPedo = 1
	lsmFuncTilt = 2
	lsmFuncSigm = 4
	lsmFuncFilt = 8
)

var (
	lsmFsXlCode = [4]byte{0, 2, 3, 1}
	lsmFfTable  = [8]int{156, 219, 250, 312, 344, 406, 469, 500}
)

func lsmLE16(b []byte, i int) int16 { return int16(uint16(b[i]) | uint16(b[i+1])<<8) }

func lsmRound(v float64) int {
	if v >= 0 {
		return int(v + 0.5)
	}
	return int(v - 0.5)
}

func lsmClamp(v, lo, hi int) int {
	if v < lo {
		return lo
	}
	if v > hi {
		return hi
	}
	return v
}

func lsmAbs(v int) int {
	if v < 0 {
		return -v
	}
	return v
}

// lsmRoute returns the INTx_CTRL bit, the MDx_CFG bit and the allowed pins
// (bit 0 = INT1, bit 1 = INT2) of an interrupt source.
func lsmRoute(source uint16) (ctrlBit, mdBit, pins byte, ok bool) {
	switch source {
	case 0x0001:
		return 0x01, 0, 3, true
	case 0x0002:
		return 0x02, 0, 3, true
	case 0x0004:
		return 0x04, 0, 2, true
	case 0x0008:
		return 0x08, 0, 3, true
	case 0x0010:
		return 0x10, 0, 3, true
	case 0x0020:
		return 0x20, 0, 3, true
	case 0x0040:
		return 0, 0x20, 3, true
	case 0x0080:
		return 0, 0x10, 3, true
	case 0x0100:
		return 0, 0x80, 3, true
	case 0x0200:
		return 0, 0x40, 3, true
	case 0x0400:
		return 0, 0x08, 3, true
	case 0x0800:
		return 0, 0x04, 3, true
	case 0x1000:
		return 0, 0x02, 3, true
	case 0x2000:
		return 0x80, 0, 1, true
	case 0x4000:
		return 0x40, 0, 1, true
	case 0x8000:
		return 0x40, 0, 2, true
	}
	return 0, 0, 0, false
}

// LSM6DSLMinimal is the LSM6DSL 6-axis IMU driver (STMicroelectronics) —
// minimal interface: 3-axis acceleration and 3-axis angular rate.
//
// The constructor runs the initialisation sequence: soft reset, WHO_AM_I
// check, block data update and address auto-increment on, both sensors on.
//
// Default configuration baked in:
//   - Accelerometer ±2 g, gyroscope ±250 dps
//   - Both output data rates 104 Hz, high-performance mode
//   - FIFO bypass, all interrupt routes off, embedded functions off
type LSM6DSLMinimal struct {
	conn    connection.RegisterConnection
	ctrl1   byte
	ctrl2   byte
	ctrl3   byte
	ctrl4   byte
	ctrl6   byte
	ctrl7   byte
	ctrl8   byte
	ctrl10  byte
	accelFs uint8
	gyroFs  uint8
}

// NewLSM6DSLMinimal resets the device, verifies WHO_AM_I and configures the
// defaults. conn must be a configured I²C connection (0x6A with SA0 = GND,
// 0x6B with SA0 = VDD_IO) or an SPI connection built with read bit 0x80 and
// no multi-byte bit.
func NewLSM6DSLMinimal(conn connection.RegisterConnection) (*LSM6DSLMinimal, error) {
	d := &LSM6DSLMinimal{conn: conn, ctrl3: 0x04, gyroFs: 1}
	time.Sleep(35 * time.Millisecond)
	if err := d.softReset(); err != nil {
		return nil, err
	}
	who, err := d.r1(regLsmWhoAmI)
	if err != nil {
		return nil, err
	}
	if who != whoAmILsm6dslValue {
		return nil, fmt.Errorf("LSM6DSL WHO_AM_I: expected 0x%02X, got 0x%02X", whoAmILsm6dslValue, who)
	}
	d.ctrl3 = 0x44 // BDU = 1, IF_INC = 1
	d.ctrl1 = 0x40 // 104 Hz, ±2 g
	d.ctrl2 = 0x40 // 104 Hz, ±250 dps
	for _, w := range [][2]byte{
		{regLsmCtrl3C, d.ctrl3},
		{regLsmCtrl1Xl, d.ctrl1},
		{regLsmCtrl2G, d.ctrl2},
	} {
		if err := d.w(w[0], w[1]); err != nil {
			return nil, err
		}
	}
	time.Sleep(80 * time.Millisecond)
	return d, nil
}

func (d *LSM6DSLMinimal) softReset() error {
	if err := d.w(regLsmCtrl3C, 0x01); err != nil { // SW_RESET
		return err
	}
	deadline := time.Now().Add(100 * time.Millisecond)
	for {
		v, err := d.r1(regLsmCtrl3C)
		if err != nil {
			return err
		}
		if v&0x01 == 0 {
			break
		}
		if time.Now().After(deadline) {
			return periph.TimeoutErrorf("LSM6DSL soft reset did not complete")
		}
		time.Sleep(time.Millisecond)
	}
	time.Sleep(35 * time.Millisecond)
	return nil
}

func (d *LSM6DSLMinimal) w(reg byte, v byte) error { return d.conn.WriteReg(uint32(reg), []byte{v}) }

func (d *LSM6DSLMinimal) r1(reg byte) (byte, error) {
	b, err := d.conn.ReadReg(uint32(reg), 1)
	if err != nil {
		return 0, err
	}
	return b[0], nil
}

// accelSens returns the accelerometer sensitivity in mg/LSB.
func (d *LSM6DSLMinimal) accelSens() float64 { return 0.061 * float64(int(1)<<d.accelFs) }

// gyroSens returns the gyroscope sensitivity in mdps/LSB.
func (d *LSM6DSLMinimal) gyroSens() float64 { return 4.375 * float64(int(1)<<d.gyroFs) }

func (d *LSM6DSLMinimal) vec(reg byte, sens, scale float64) (float32, float32, float32, error) {
	b, err := d.conn.ReadReg(uint32(reg), 6)
	if err != nil {
		return 0, 0, 0, err
	}
	k := sens / 1000.0 * scale
	return float32(float64(lsmLE16(b, 0)) * k), float32(float64(lsmLE16(b, 2)) * k),
		float32(float64(lsmLE16(b, 4)) * k), nil
}

// Accel reads the 3-axis linear acceleration (x, y, z) in m/s².
func (d *LSM6DSLMinimal) Accel() (float32, float32, float32, error) {
	return d.vec(regLsmOutxLXl, d.accelSens(), lsmG)
}

// Gyro reads the 3-axis angular rate (x, y, z) in rad/s.
func (d *LSM6DSLMinimal) Gyro() (float32, float32, float32, error) {
	return d.vec(regLsmOutxLG, d.gyroSens(), lsmDegRad)
}

// LSM6DSLFull is the full LSM6DSL driver; it embeds LSM6DSLMinimal and adds
// raw and burst reads, temperature, timestamp, full-scale / ODR / filter
// configuration, accelerometer offsets, the FIFO, the embedded functions
// (wake-up, free fall, tap, orientation, inactivity, pedometer, tilt,
// significant motion), self-test and interrupts.
type LSM6DSLFull struct {
	*LSM6DSLMinimal

	tapCfg, tapThs, wakeThs, wakeDur byte
	int1, int2, md1, md2             byte
	fifoModeOdr                      byte
	funcUsers                        byte

	mu          sync.Mutex
	callback    func(uint16)
	unsubscribe func()
	pollPin     *connection.PollingInputPin
}

// NewLSM6DSLFull creates the Full driver; conn is as for NewLSM6DSLMinimal.
func NewLSM6DSLFull(conn connection.RegisterConnection) (*LSM6DSLFull, error) {
	m, err := NewLSM6DSLMinimal(conn)
	if err != nil {
		return nil, err
	}
	return &LSM6DSLFull{LSM6DSLMinimal: m}, nil
}

// -- low-level helpers ---------------------------------------------------

func (d *LSM6DSLFull) setCtrl1(v byte) error  { d.ctrl1 = v; return d.w(regLsmCtrl1Xl, v) }
func (d *LSM6DSLFull) setCtrl2(v byte) error  { d.ctrl2 = v; return d.w(regLsmCtrl2G, v) }
func (d *LSM6DSLFull) setCtrl3(v byte) error  { d.ctrl3 = v | 0x44; return d.w(regLsmCtrl3C, d.ctrl3) }
func (d *LSM6DSLFull) setCtrl4(v byte) error  { d.ctrl4 = v; return d.w(regLsmCtrl4C, v) }
func (d *LSM6DSLFull) setCtrl6(v byte) error  { d.ctrl6 = v; return d.w(regLsmCtrl6C, v) }
func (d *LSM6DSLFull) setCtrl7(v byte) error  { d.ctrl7 = v; return d.w(regLsmCtrl7G, v) }
func (d *LSM6DSLFull) setCtrl8(v byte) error  { d.ctrl8 = v; return d.w(regLsmCtrl8Xl, v) }
func (d *LSM6DSLFull) setCtrl10(v byte) error { d.ctrl10 = v; return d.w(regLsmCtrl10C, v) }
func (d *LSM6DSLFull) setTapCfg(v byte) error { d.tapCfg = v; return d.w(regLsmTapCfg, v) }

func (d *LSM6DSLFull) basicInts() error {
	if d.tapCfg&0x80 == 0 {
		return d.setTapCfg(d.tapCfg | 0x80)
	}
	return nil
}

// funcEn tracks the users of CTRL10_C.FUNC_EN and updates the bit.
func (d *LSM6DSLFull) funcEn(user byte, on bool) error {
	if on {
		d.funcUsers |= user
	} else {
		d.funcUsers &^= user
	}
	if d.funcUsers != 0 {
		return d.setCtrl10(d.ctrl10 | 0x04)
	}
	return d.setCtrl10(d.ctrl10 &^ 0x04)
}

// bankAWrite writes bank-A registers with both sensors powered down.
func (d *LSM6DSLFull) bankAWrite(writes [][2]byte) error {
	c1, c2 := d.ctrl1, d.ctrl2
	if err := d.w(regLsmCtrl1Xl, c1&0x0F); err != nil {
		return err
	}
	if err := d.w(regLsmCtrl2G, c2&0x0F); err != nil {
		return err
	}
	if err := d.w(regLsmFuncCfgAccess, 0x80); err != nil {
		return err
	}
	for _, w := range writes {
		if err := d.w(w[0], w[1]); err != nil {
			return err
		}
	}
	for _, w := range [][2]byte{{regLsmFuncCfgAccess, 0x00}, {regLsmCtrl1Xl, c1}, {regLsmCtrl2G, c2}} {
		if err := d.w(w[0], w[1]); err != nil {
			return err
		}
	}
	time.Sleep(80 * time.Millisecond)
	return nil
}

func (d *LSM6DSLFull) fullScaleG() float64 { return float64(int(2) << d.accelFs) }

// -- raw data and conversions --------------------------------------------

// AccelRaw reads the raw acceleration counts (signed 16-bit, one burst).
func (d *LSM6DSLFull) AccelRaw() (x, y, z int16, err error) {
	b, err := d.conn.ReadReg(regLsmOutxLXl, 6)
	if err != nil {
		return
	}
	return lsmLE16(b, 0), lsmLE16(b, 2), lsmLE16(b, 4), nil
}

// GyroRaw reads the raw angular-rate counts (signed 16-bit, one burst).
func (d *LSM6DSLFull) GyroRaw() (x, y, z int16, err error) {
	b, err := d.conn.ReadReg(regLsmOutxLG, 6)
	if err != nil {
		return
	}
	return lsmLE16(b, 0), lsmLE16(b, 2), lsmLE16(b, 4), nil
}

// ReadAll reads temperature, angular rate and acceleration in one 14-byte
// burst: acceleration in m/s², angular rate in rad/s, temperature in °C.
func (d *LSM6DSLFull) ReadAll() (accel [3]float32, gyro [3]float32, tempC float32, err error) {
	b, err := d.conn.ReadReg(regLsmOutTempL, 14)
	if err != nil {
		return
	}
	tempC = float32(25.0 + float64(lsmLE16(b, 0))/256.0)
	kg := d.gyroSens() / 1000.0 * lsmDegRad
	ka := d.accelSens() / 1000.0 * lsmG
	for i := 0; i < 3; i++ {
		gyro[i] = float32(float64(lsmLE16(b, 2+2*i)) * kg)
		accel[i] = float32(float64(lsmLE16(b, 8+2*i)) * ka)
	}
	return
}

// Temperature reads the die temperature in °C.
func (d *LSM6DSLFull) Temperature() (float32, error) {
	b, err := d.conn.ReadReg(regLsmOutTempL, 2)
	if err != nil {
		return 0, err
	}
	return float32(25.0 + float64(lsmLE16(b, 0))/256.0), nil
}

// DataReady reads the new-data flags (accelerometer, gyroscope, temperature).
func (d *LSM6DSLFull) DataReady() (accel, gyro, temp bool, err error) {
	v, err := d.r1(regLsmStatus)
	if err != nil {
		return
	}
	return v&0x01 != 0, v&0x02 != 0, v&0x04 != 0, nil
}

// -- configuration -------------------------------------------------------

// ConfigureAccel configures the accelerometer (CTRL1_XL, CTRL6_C.XL_HM_MODE).
// fullScale: 0 = ±2 g, 1 = ±4 g, 2 = ±8 g, 3 = ±16 g. odr: output data rate
// code 0-11 (0 power-down, 1 = 12.5 Hz … 10 = 6.66 kHz, 11 = 1.6 Hz low
// power). lowPower disables high-performance mode.
func (d *LSM6DSLFull) ConfigureAccel(fullScale, odr uint8, lowPower bool) error {
	if fullScale > 3 || odr > 11 {
		return fmt.Errorf("LSM6DSL: invalid accelerometer configuration")
	}
	d.accelFs = fullScale
	c6 := d.ctrl6 &^ 0x10
	if lowPower || odr == 11 {
		c6 |= 0x10
	}
	if err := d.setCtrl6(c6); err != nil {
		return err
	}
	return d.setCtrl1(odr<<4 | lsmFsXlCode[fullScale]<<2 | d.ctrl1&0x03)
}

// ConfigureGyro configures the gyroscope (CTRL2_G, CTRL7_G.G_HM_MODE).
// fullScale: 0 = ±125, 1 = ±250, 2 = ±500, 3 = ±1000, 4 = ±2000 dps. odr:
// output data rate code 0-10 (0 power-down, 1 = 12.5 Hz … 10 = 6.66 kHz).
// lowPower disables high-performance mode.
func (d *LSM6DSLFull) ConfigureGyro(fullScale, odr uint8, lowPower bool) error {
	if fullScale > 4 || odr > 10 {
		return fmt.Errorf("LSM6DSL: invalid gyroscope configuration")
	}
	d.gyroFs = fullScale
	c7 := d.ctrl7 &^ 0x80
	if lowPower {
		c7 |= 0x80
	}
	if err := d.setCtrl7(c7); err != nil {
		return err
	}
	fs := byte(0x02)
	if fullScale != 0 {
		fs = (fullScale - 1) << 2
	}
	return d.setCtrl2(odr<<4 | fs)
}

func lsmBit(cond bool, bit byte) byte {
	if cond {
		return bit
	}
	return 0
}

// ConfigureAccelFilters configures the accelerometer filter chain (CTRL1_XL,
// CTRL8_XL): LPF1 bandwidth ODR/4, 400 Hz analog bandwidth, LPF2, the
// HPCF_XL cutoff 0-3, the high-pass / slope path and the low-noise composite
// filter input.
func (d *LSM6DSLFull) ConfigureAccelFilters(lpf1OdrDiv4, analogBw400Hz, lpf2 bool, cutoff uint8,
	highPass, lowNoise bool) error {
	if cutoff > 3 {
		return fmt.Errorf("LSM6DSL: cutoff must be 0-3")
	}
	if err := d.setCtrl1(d.ctrl1&^0x03 | lsmBit(lpf1OdrDiv4, 0x02) | lsmBit(analogBw400Hz, 0x01)); err != nil {
		return err
	}
	if err := d.setCtrl8(d.ctrl8&0x11 | lsmBit(lpf2, 0x80) | cutoff<<5 | lsmBit(lowNoise, 0x08) |
		lsmBit(highPass, 0x04)); err != nil {
		return err
	}
	return d.funcEn(lsmFuncFilt, lpf2 || highPass)
}

// ConfigureGyroFilters configures the gyroscope filters (CTRL4_C, CTRL6_C,
// CTRL7_G): LPF1 with FTYPE bandwidth 0-3 and the high-pass filter with HPM_G
// cutoff 0-3 (16 mHz / 65 mHz / 260 mHz / 1.04 Hz).
func (d *LSM6DSLFull) ConfigureGyroFilters(lpf1 bool, bandwidth uint8, highPass bool, hpCutoff uint8) error {
	if bandwidth > 3 || hpCutoff > 3 {
		return fmt.Errorf("LSM6DSL: bandwidth and hpCutoff must be 0-3")
	}
	if err := d.setCtrl4(d.ctrl4&^0x02 | lsmBit(lpf1, 0x02)); err != nil {
		return err
	}
	if err := d.setCtrl6(d.ctrl6&^0x03 | bandwidth); err != nil {
		return err
	}
	return d.setCtrl7(d.ctrl7&^0x70 | lsmBit(highPass, 0x40) | hpCutoff<<4)
}

// SetGyroSleep enables or disables gyroscope sleep mode (CTRL4_C.SLEEP).
func (d *LSM6DSLFull) SetGyroSleep(enabled bool) error {
	return d.setCtrl4(d.ctrl4&^0x40 | lsmBit(enabled, 0x40))
}

// -- timestamp -----------------------------------------------------------

// Timestamp reads the 24-bit timestamp counter (needs EnableTimestamp).
func (d *LSM6DSLFull) Timestamp() (uint32, error) {
	b, err := d.conn.ReadReg(regLsmTimestamp0, 3)
	if err != nil {
		return 0, err
	}
	return uint32(b[0]) | uint32(b[1])<<8 | uint32(b[2])<<16, nil
}

// EnableTimestamp enables the timestamp counter (CTRL10_C.TIMER_EN,
// WAKE_UP_DUR.TIMER_HR); highResolution selects 25 µs instead of 6.4 ms per LSB.
func (d *LSM6DSLFull) EnableTimestamp(enabled, highResolution bool) error {
	d.wakeDur = d.wakeDur&^0x10 | lsmBit(highResolution, 0x10)
	if err := d.w(regLsmWakeUpDur, d.wakeDur); err != nil {
		return err
	}
	return d.setCtrl10(d.ctrl10&^0x20 | lsmBit(enabled, 0x20))
}

// ResetTimestamp resets the timestamp counter (writes 0xAA to TIMESTAMP2_REG).
func (d *LSM6DSLFull) ResetTimestamp() error { return d.w(regLsmTimestamp2, 0xAA) }

// -- offsets -------------------------------------------------------------

// SetAccelOffset sets the accelerometer user offsets in m/s² (volatile). The
// fine weight (2⁻¹⁰ g, ±0.124 g) is used when every value fits, otherwise
// the coarse weight (2⁻⁶ g, ±1.98 g). The Z value is negated because the chip
// subtracts it.
func (d *LSM6DSLFull) SetAccelOffset(x, y, z float32) error {
	vals := [3]float64{float64(x), float64(y), float64(z)}
	var fine [3]int
	maxAbs := 0
	for i := range vals {
		fine[i] = lsmRound(vals[i] / lsmG * 1024)
		if a := lsmAbs(fine[i]); a > maxAbs {
			maxAbs = a
		}
	}
	coarse := maxAbs > 127
	codes := fine
	if coarse {
		for i := range vals {
			codes[i] = lsmRound(vals[i] / lsmG * 64)
		}
	}
	for i := range codes {
		codes[i] = lsmClamp(codes[i], -127, 127)
	}
	codes[2] = -codes[2]
	if err := d.setCtrl6(d.ctrl6&^0x08 | lsmBit(coarse, 0x08)); err != nil {
		return err
	}
	for i := 0; i < 3; i++ {
		if err := d.w(byte(regLsmXOfsUsr+i), byte(codes[i]&0xFF)); err != nil {
			return err
		}
	}
	return nil
}

// -- FIFO ----------------------------------------------------------------

// ConfigureFifo configures the FIFO (FIFO_CTRL1 … FIFO_CTRL5); the FIFO is
// put in bypass first, which empties it. mode: 0 bypass, 1 FIFO, 3
// continuous-to-FIFO, 4 bypass-to-continuous, 6 continuous. odr: FIFO ODR
// code 0-10. gyroDecimation / accelDecimation: 0 = not stored, 1 = none, 2-7
// = ÷2 ÷3 ÷4 ÷8 ÷16 ÷32. watermark: threshold in 16-bit words (0-2047, 0 =
// off). stopOnThreshold limits the depth to the threshold; temperature stores
// temperature as the 4th data set.
func (d *LSM6DSLFull) ConfigureFifo(mode, odr, gyroDecimation, accelDecimation uint8, watermark uint16,
	stopOnThreshold, temperature bool) error {
	if !(mode == 0 || mode == 1 || mode == 3 || mode == 4 || mode == 6) || odr > 10 ||
		gyroDecimation > 7 || accelDecimation > 7 || watermark > 2047 {
		return fmt.Errorf("LSM6DSL: invalid FIFO configuration")
	}
	for _, w := range [][2]byte{
		{regLsmFifoCtrl5, 0x00},
		{regLsmFifoCtrl1, byte(watermark & 0xFF)},
		{regLsmFifoCtrl2, byte(watermark>>8)&0x07 | lsmBit(temperature, 0x08)},
		{regLsmFifoCtrl3, gyroDecimation<<3 | accelDecimation},
		{regLsmFifoCtrl4, lsmBit(stopOnThreshold, 0x80) | lsmBit(temperature, 0x08)},
	} {
		if err := d.w(w[0], w[1]); err != nil {
			return err
		}
	}
	d.fifoModeOdr = 0
	if mode != 0 {
		d.fifoModeOdr = odr<<3 | mode
	}
	return d.w(regLsmFifoCtrl5, d.fifoModeOdr)
}

// FifoStatus reads FIFO_STATUS2 (bit 7 watermark, 6 overrun, 5 smart-full, 4 empty).
func (d *LSM6DSLFull) FifoStatus() (byte, error) { return d.r1(regLsmFifoStatus2) }

// FifoCount reads the number of unread FIFO words (DIFF_FIFO[10:0]).
func (d *LSM6DSLFull) FifoCount() (int, error) {
	b, err := d.conn.ReadReg(regLsmFifoStatus1, 2)
	if err != nil {
		return 0, err
	}
	return int(b[1]&0x07)<<8 | int(b[0]), nil
}

// FifoPattern reads the 10-bit FIFO_PATTERN: the index of the word the next
// read returns.
func (d *LSM6DSLFull) FifoPattern() (int, error) {
	b, err := d.conn.ReadReg(regLsmFifoStatus3, 2)
	if err != nil {
		return 0, err
	}
	return int(b[1]&0x03)<<8 | int(b[0]), nil
}

// ReadFifo reads up to words 16-bit words (all unread words when words < 0),
// one word per transaction. The result holds little-endian words (2 bytes
// each); see the spec for the data-set order.
func (d *LSM6DSLFull) ReadFifo(words int) ([]byte, error) {
	n, err := d.FifoCount()
	if err != nil {
		return nil, err
	}
	if words >= 0 && words < n {
		n = words
	}
	out := make([]byte, 0, 2*n)
	for i := 0; i < n; i++ {
		b, err := d.conn.ReadReg(regLsmFifoData, 2)
		if err != nil {
			return out, err
		}
		out = append(out, b...)
	}
	return out, nil
}

// ResetFifo empties the FIFO (bypass, then the configured mode again).
func (d *LSM6DSLFull) ResetFifo() error {
	if err := d.w(regLsmFifoCtrl5, 0x00); err != nil {
		return err
	}
	return d.w(regLsmFifoCtrl5, d.fifoModeOdr)
}

// -- embedded functions --------------------------------------------------

// ConfigureWakeUp configures wake-up detection (WAKE_UP_THS, WAKE_UP_DUR,
// TAP_CFG): the threshold in g (resolution full scale / 64), the duration in
// ODR periods (0-3) and the slope (true) or high-pass (false) filter.
func (d *LSM6DSLFull) ConfigureWakeUp(thresholdG float32, duration uint8, slopeFilter bool) error {
	code := lsmClamp(lsmRound(float64(thresholdG)/(d.fullScaleG()/64.0)), 0, 63)
	d.wakeThs = d.wakeThs&0x80 | byte(code)
	if err := d.w(regLsmWakeUpThs, d.wakeThs); err != nil {
		return err
	}
	d.wakeDur = d.wakeDur&^0x60 | (duration&3)<<5
	if err := d.w(regLsmWakeUpDur, d.wakeDur); err != nil {
		return err
	}
	return d.setTapCfg(d.tapCfg&^0x10 | lsmBit(!slopeFilter, 0x10) | 0x80)
}

// ConfigureFreeFall configures free-fall detection (FREE_FALL,
// WAKE_UP_DUR.FF_DUR5): the nearest of 156 / 219 / 250 / 312 / 344 / 406 /
// 469 / 500 mg and the duration in ODR periods (0-63).
func (d *LSM6DSLFull) ConfigureFreeFall(thresholdMg int, duration uint8) error {
	best := 0
	for i := 1; i < 8; i++ {
		if lsmAbs(lsmFfTable[i]-thresholdMg) < lsmAbs(lsmFfTable[best]-thresholdMg) {
			best = i
		}
	}
	if duration > 63 {
		duration = 63
	}
	if err := d.w(regLsmFreeFall, (duration&0x1F)<<3|byte(best)); err != nil {
		return err
	}
	d.wakeDur = d.wakeDur&^0x80 | lsmBit(duration&0x20 != 0, 0x80)
	if err := d.w(regLsmWakeUpDur, d.wakeDur); err != nil {
		return err
	}
	return d.basicInts()
}

// ConfigureTap configures tap detection (TAP_THS_6D, TAP_CFG, INT_DUR2,
// WAKE_UP_THS). Use an accelerometer ODR of 416 Hz or more for useful tap
// timing. thresholdG: threshold in g (resolution full scale / 32). axes: mask
// (bit 0 X, 1 Y, 2 Z). shock: shock duration code 0-3. quiet: quiet time
// code 0-3. duration: double-tap gap code 0-15. doubleTap enables double-tap
// besides single-tap.
func (d *LSM6DSLFull) ConfigureTap(thresholdG float32, axes, shock, quiet, duration uint8, doubleTap bool) error {
	code := lsmClamp(lsmRound(float64(thresholdG)/(d.fullScaleG()/32.0)), 0, 31)
	d.tapThs = d.tapThs&0xE0 | byte(code)
	if err := d.w(regLsmTapThs6D, d.tapThs); err != nil {
		return err
	}
	cfg := d.tapCfg &^ 0x0E
	cfg |= lsmBit(axes&1 != 0, 0x08) | lsmBit(axes&2 != 0, 0x04) | lsmBit(axes&4 != 0, 0x02)
	if err := d.setTapCfg(cfg | 0x80); err != nil {
		return err
	}
	if err := d.w(regLsmIntDur2, (duration&0x0F)<<4|(quiet&3)<<2|shock&3); err != nil {
		return err
	}
	d.wakeThs = d.wakeThs&0x3F | lsmBit(doubleTap, 0x80)
	return d.w(regLsmWakeUpThs, d.wakeThs)
}

// TapStatus reads the tap source register (clears latched flags): the tap
// count 0/1/2, the axis mask (bit 0 X, 1 Y, 2 Z) and the sign.
func (d *LSM6DSLFull) TapStatus() (count, axes uint8, negative bool, err error) {
	v, err := d.r1(regLsmWakeUpSrc + 1)
	if err != nil {
		return
	}
	switch {
	case v&0x10 != 0:
		count = 2
	case v&0x20 != 0:
		count = 1
	}
	axes = lsmBit(v&0x04 != 0, 1) | lsmBit(v&0x02 != 0, 2) | lsmBit(v&0x01 != 0, 4)
	return count, axes, v&0x08 != 0, nil
}

// ConfigureOrientation configures 4D/6D orientation detection (TAP_THS_6D):
// 80, 70, 60 or 50 degrees (nearest is used); fourD disables Z-axis detection.
func (d *LSM6DSLFull) ConfigureOrientation(thresholdDeg int, fourD bool) error {
	table := [4]int{80, 70, 60, 50}
	code := 0
	for i := 1; i < 4; i++ {
		if lsmAbs(table[i]-thresholdDeg) < lsmAbs(table[code]-thresholdDeg) {
			code = i
		}
	}
	d.tapThs = d.tapThs&0x1F | byte(code)<<5 | lsmBit(fourD, 0x80)
	if err := d.w(regLsmTapThs6D, d.tapThs); err != nil {
		return err
	}
	return d.basicInts()
}

// Orientation reads the raw D6D_SRC register (clears latched flags).
func (d *LSM6DSLFull) Orientation() (byte, error) { return d.r1(regLsmWakeUpSrc + 2) }

// ConfigureInactivity configures activity / inactivity (TAP_CFG.INACT_EN,
// WAKE_UP_DUR.SLEEP_DUR): mode 0 off, 1 accelerometer to 12.5 Hz, 2 plus
// gyroscope sleep, 3 plus gyroscope power-down; sleepDuration in units of
// 512 / ODR (0-15).
func (d *LSM6DSLFull) ConfigureInactivity(mode, sleepDuration uint8) error {
	if mode > 3 {
		return fmt.Errorf("LSM6DSL: mode must be 0-3")
	}
	d.wakeDur = d.wakeDur&^0x0F | sleepDuration&0x0F
	if err := d.w(regLsmWakeUpDur, d.wakeDur); err != nil {
		return err
	}
	return d.setTapCfg(d.tapCfg&^0x60 | mode<<5 | 0x80)
}

// EnableBasicInterrupts sets TAP_CFG.INTERRUPTS_ENABLE (wake-up, free fall,
// tap, 6D, inactivity).
func (d *LSM6DSLFull) EnableBasicInterrupts(enabled bool) error {
	return d.setTapCfg(d.tapCfg&^0x80 | lsmBit(enabled, 0x80))
}

// ConfigurePedometer configures the pedometer (bank A; the sensors are
// powered down meanwhile): the minimum peak threshold ths_min (0-31), 4 g
// instead of 2 g processing, DEB_TIME 0-31 (× 80 ms) and DEB_STEP 0-7.
func (d *LSM6DSLFull) ConfigurePedometer(threshold uint8, use4g bool, debounceTime, debounceSteps uint8) error {
	return d.bankAWrite([][2]byte{
		{lsmBankAPedoThs, lsmBit(use4g, 0x80) | threshold&0x1F},
		{lsmBankAPedoDeb, (debounceTime&0x1F)<<3 | debounceSteps&0x07},
	})
}

// EnablePedometer enables the pedometer and step detector
// (CTRL10_C.PEDO_EN, FUNC_EN).
func (d *LSM6DSLFull) EnablePedometer(enabled bool) error {
	if err := d.setCtrl10(d.ctrl10&^0x10 | lsmBit(enabled, 0x10)); err != nil {
		return err
	}
	return d.funcEn(lsmFuncPedo, enabled)
}

// StepCount reads the 16-bit step counter.
func (d *LSM6DSLFull) StepCount() (uint16, error) {
	b, err := d.conn.ReadReg(regLsmStepCounter, 2)
	if err != nil {
		return 0, err
	}
	return uint16(b[0]) | uint16(b[1])<<8, nil
}

// ResetStepCount resets the step counter (pulses CTRL10_C.PEDO_RST_STEP).
func (d *LSM6DSLFull) ResetStepCount() error {
	if err := d.w(regLsmCtrl10C, d.ctrl10|0x02); err != nil {
		return err
	}
	return d.w(regLsmCtrl10C, d.ctrl10)
}

// EnableTilt enables tilt detection (CTRL10_C.TILT_EN, FUNC_EN).
func (d *LSM6DSLFull) EnableTilt(enabled bool) error {
	if err := d.setCtrl10(d.ctrl10&^0x08 | lsmBit(enabled, 0x08)); err != nil {
		return err
	}
	return d.funcEn(lsmFuncTilt, enabled)
}

// ConfigureSignificantMotion configures the significant-motion threshold
// (bank A SM_THS; the datasheet states no units).
func (d *LSM6DSLFull) ConfigureSignificantMotion(threshold uint8) error {
	return d.bankAWrite([][2]byte{{lsmBankASmThs, threshold}})
}

// EnableSignificantMotion enables significant-motion detection
// (CTRL10_C.SIGN_MOTION_EN, FUNC_EN).
func (d *LSM6DSLFull) EnableSignificantMotion(enabled bool) error {
	if err := d.setCtrl10(d.ctrl10&^0x01 | lsmBit(enabled, 0x01)); err != nil {
		return err
	}
	return d.funcEn(lsmFuncSigm, enabled)
}

// -- self-test -----------------------------------------------------------

func (d *LSM6DSLFull) waitSample(mask byte) error {
	deadline := time.Now().Add(500 * time.Millisecond)
	for {
		v, err := d.r1(regLsmStatus)
		if err != nil {
			return err
		}
		if v&mask != 0 {
			return nil
		}
		if time.Now().After(deadline) {
			return periph.TimeoutErrorf("LSM6DSL timeout waiting for data")
		}
		time.Sleep(time.Millisecond)
	}
}

func (d *LSM6DSLFull) avg(reg, mask byte) ([3]float64, error) {
	var acc [3]float64
	for n := 0; n < 5; n++ {
		if err := d.waitSample(mask); err != nil {
			return acc, err
		}
		b, err := d.conn.ReadReg(uint32(reg), 6)
		if err != nil {
			return acc, err
		}
		for i := 0; i < 3; i++ {
			acc[i] += float64(lsmLE16(b, 2*i))
		}
	}
	for i := range acc {
		acc[i] /= 5
	}
	return acc, nil
}

// selfTestRun returns the per-axis output change in LSB.
func (d *LSM6DSLFull) selfTestRun(ctrlReg, ctrlVal, stVal, dataReg, mask byte) ([3]float64, error) {
	var delta [3]float64
	if err := d.w(ctrlReg, ctrlVal); err != nil {
		return delta, err
	}
	time.Sleep(100 * time.Millisecond)
	if err := d.waitSample(mask); err != nil {
		return delta, err
	}
	if _, err := d.conn.ReadReg(uint32(dataReg), 6); err != nil { // discard
		return delta, err
	}
	off, err := d.avg(dataReg, mask)
	if err != nil {
		return delta, err
	}
	if err := d.w(regLsmCtrl5C, stVal); err != nil {
		return delta, err
	}
	time.Sleep(100 * time.Millisecond)
	if err := d.waitSample(mask); err != nil {
		return delta, err
	}
	if _, err := d.conn.ReadReg(uint32(dataReg), 6); err != nil {
		return delta, err
	}
	on, err := d.avg(dataReg, mask)
	if err != nil {
		return delta, err
	}
	for i := range delta {
		delta[i] = math.Abs(on[i] - off[i])
	}
	return delta, nil
}

func (d *LSM6DSLFull) selfTest(ctrlReg, ctrlVal, stVal, dataReg, mask, saved byte, lo, hi, lsb, scale float64) (bool, [3]float32, error) {
	var out [3]float32
	if err := d.w(regLsmCtrl5C, 0x00); err != nil {
		return false, out, err
	}
	delta, runErr := d.selfTestRun(ctrlReg, ctrlVal, stVal, dataReg, mask)
	restoreErr := d.w(regLsmCtrl5C, 0x00)
	if err := d.w(ctrlReg, saved); err != nil && restoreErr == nil {
		restoreErr = err
	}
	time.Sleep(80 * time.Millisecond)
	if runErr != nil {
		return false, out, runErr
	}
	if restoreErr != nil {
		return false, out, restoreErr
	}
	pass := true
	for i := range delta {
		v := delta[i] * lsb
		if v < lo || v > hi {
			pass = false
		}
		out[i] = float32(v / 1000.0 * scale)
	}
	return pass, out, nil
}

// SelfTestAccel runs the accelerometer self-test (keep the device still). It
// returns whether every axis changed by 90-1700 mg and the output change in
// m/s².
func (d *LSM6DSLFull) SelfTestAccel() (bool, [3]float32, error) {
	return d.selfTest(regLsmCtrl1Xl, 0x30, 0x01, regLsmOutxLXl, 0x01, d.ctrl1, 90, 1700, 0.061, lsmG)
}

// SelfTestGyro runs the gyroscope self-test (keep the device still). It
// returns whether every axis changed by 150-700 dps and the output change in
// rad/s.
func (d *LSM6DSLFull) SelfTestGyro() (bool, [3]float32, error) {
	return d.selfTest(regLsmCtrl2G, 0x5C, 0x04, regLsmOutxLG, 0x02, d.ctrl2, 150000, 700000, 70, lsmDegRad)
}

// Reset soft-resets the chip and waits 35 ms; cached state returns to the
// reset values.
func (d *LSM6DSLFull) Reset() error {
	if err := d.softReset(); err != nil {
		return err
	}
	d.ctrl1, d.ctrl2, d.ctrl4, d.ctrl6, d.ctrl7, d.ctrl8, d.ctrl10 = 0, 0, 0, 0, 0, 0, 0
	d.ctrl3 = 0x04
	d.tapCfg, d.tapThs, d.wakeThs, d.wakeDur = 0, 0, 0, 0
	d.int1, d.int2, d.md1, d.md2 = 0, 0, 0, 0
	d.fifoModeOdr = 0
	d.funcUsers = 0
	d.accelFs, d.gyroFs = 0, 1
	return nil
}

// -- interrupts ----------------------------------------------------------

// ConfigureInterruptPins configures the interrupt pads: active-low polarity
// (H_LACTIVE), open-drain outputs (PP_OD), latched event interrupts, 75 µs
// data-ready pulses and OR-ing every source onto INT1 (INT2_on_INT1).
func (d *LSM6DSLFull) ConfigureInterruptPins(activeLow, openDrain, latched, pulsedDataReady, allOnInt1 bool) error {
	if err := d.setCtrl3(d.ctrl3&^0x30 | lsmBit(activeLow, 0x20) | lsmBit(openDrain, 0x10)); err != nil {
		return err
	}
	if err := d.setTapCfg(d.tapCfg&^0x01 | lsmBit(latched, 0x01)); err != nil {
		return err
	}
	if err := d.w(regLsmDrdyPulse, lsmBit(pulsedDataReady, 0x80)); err != nil {
		return err
	}
	return d.setCtrl4(d.ctrl4&^0x20 | lsmBit(allOnInt1, 0x20))
}

func (d *LSM6DSLFull) route(source uint16, pin uint8, on bool) error {
	ctrlBit, mdBit, pins, ok := lsmRoute(source)
	if !ok {
		return fmt.Errorf("LSM6DSL: unknown interrupt source 0x%04X", source)
	}
	if pin < 1 || pin > 2 || pins&(1<<(pin-1)) == 0 {
		return fmt.Errorf("LSM6DSL: source 0x%04X cannot be routed to INT%d", source, pin)
	}
	var reg byte
	var cur *byte
	var bit byte
	switch {
	case ctrlBit != 0 && pin == 1:
		reg, cur, bit = regLsmInt1Ctrl, &d.int1, ctrlBit
	case ctrlBit != 0:
		reg, cur, bit = regLsmInt2Ctrl, &d.int2, ctrlBit
	case pin == 1:
		reg, cur, bit = regLsmMd1Cfg, &d.md1, mdBit
	default:
		reg, cur, bit = regLsmMd2Cfg, &d.md2, mdBit
	}
	if on {
		*cur |= bit
	} else {
		*cur &^= bit
	}
	return d.w(reg, *cur)
}

// EnableInterrupt routes one interrupt source (LSM6DSLSource* constant) to
// INT1 (pin 1) or INT2 (pin 2).
func (d *LSM6DSLFull) EnableInterrupt(source uint16, pin uint8) error {
	if err := d.route(source, pin, true); err != nil {
		return err
	}
	if _, mdBit, _, _ := lsmRoute(source); mdBit != 0 {
		return d.basicInts()
	}
	return nil
}

// DisableInterrupt removes one interrupt source from INT1 (pin 1) or INT2 (pin 2).
func (d *LSM6DSLFull) DisableInterrupt(source uint16, pin uint8) error {
	if err := d.route(source, pin, false); err != nil {
		return err
	}
	if d.md1 == 0 && d.md2 == 0 {
		return d.EnableBasicInterrupts(false)
	}
	return nil
}

// PollInterrupt reads the status and source registers (clearing latched
// flags) and returns the combined LSM6DSLSource* bits.
func (d *LSM6DSLFull) PollInterrupt() (uint16, error) {
	src, err := d.conn.ReadReg(regLsmWakeUpSrc, 4) // WAKE_UP_SRC, TAP_SRC, D6D_SRC, STATUS_REG
	if err != nil {
		return 0, err
	}
	fifo, err := d.r1(regLsmFifoStatus2)
	if err != nil {
		return 0, err
	}
	fn, err := d.r1(regLsmFuncSrc1)
	if err != nil {
		return 0, err
	}
	wu, tap, d6d, st := src[0], src[1], src[2], src[3]
	status := uint16(st & 0x07)
	for _, m := range []struct {
		cond bool
		bit  uint16
	}{
		{fifo&0x80 != 0, LSM6DSLSourceFifoThreshold},
		{fifo&0x40 != 0, LSM6DSLSourceFifoOverrun},
		{fifo&0x20 != 0, LSM6DSLSourceFifoFull},
		{wu&0x08 != 0, LSM6DSLSourceWakeUp},
		{wu&0x20 != 0, LSM6DSLSourceFreeFall},
		{wu&0x10 != 0, LSM6DSLSourceSleep},
		{tap&0x20 != 0, LSM6DSLSourceSingleTap},
		{tap&0x10 != 0, LSM6DSLSourceDoubleTap},
		{d6d&0x40 != 0, LSM6DSLSourceOrientation},
		{fn&0x20 != 0, LSM6DSLSourceTilt},
		{fn&0x10 != 0, LSM6DSLSourceStepDetected},
		{fn&0x40 != 0, LSM6DSLSourceSignificantMotion},
		{fn&0x08 != 0, LSM6DSLSourceStepOverflow},
	} {
		if m.cond {
			status |= m.bit
		}
	}
	return status, nil
}

// OnInterrupt subscribes callback to rising edges of the interrupt pin. The
// callback receives the PollInterrupt status and is only called for a
// non-zero status. The delivery uses the connection's IntPin when one is wired
// and falls back to a polling goroutine otherwise.
func (d *LSM6DSLFull) OnInterrupt(callback func(uint16)) error {
	if err := d.OffInterrupt(); err != nil {
		return err
	}
	d.mu.Lock()
	d.callback = callback
	d.mu.Unlock()

	var pin connection.InputPin = d.conn.IntPin()
	if d.conn.IntPin() == nil {
		poll := connection.NewDefaultPollingInputPin()
		d.mu.Lock()
		d.pollPin = poll
		d.mu.Unlock()
		pin = poll
	}
	unsub := pin.OnEdge(connection.Rising, func() { d.handleEdge() })
	d.mu.Lock()
	d.unsubscribe = unsub
	d.mu.Unlock()
	return nil
}

// OffInterrupt unsubscribes and stops the interrupt delivery.
func (d *LSM6DSLFull) OffInterrupt() error {
	d.mu.Lock()
	unsub := d.unsubscribe
	d.unsubscribe = nil
	d.callback = nil
	poll := d.pollPin
	d.pollPin = nil
	d.mu.Unlock()
	if unsub != nil {
		unsub()
	}
	if poll != nil {
		return poll.Close()
	}
	return nil
}

func (d *LSM6DSLFull) handleEdge() {
	d.mu.Lock()
	cb := d.callback
	d.mu.Unlock()
	if cb == nil {
		return
	}
	if status, err := d.PollInterrupt(); err == nil && status != 0 {
		cb(status)
	}
}
