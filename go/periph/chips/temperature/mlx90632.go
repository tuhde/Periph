package temperature

import (
	"errors"
	"github.com/tuhde/Periph/go/periph"
	"math"
	"time"

	"github.com/tuhde/Periph/go/periph/connection"
)

// MLX90632I2CAddress is the default 7-bit slave address (ADDR pin low; 0x3B with ADDR high).
const MLX90632I2CAddress uint8 = 0x3A

// MLX90632 EEPROM words and registers (16-bit addresses).
const (
	mlx90632EEID0            uint32 = 0x2405
	mlx90632EEProduct        uint32 = 0x2409
	mlx90632EEPR             uint32 = 0x240C
	mlx90632EEPG             uint32 = 0x240E
	mlx90632EEPT             uint32 = 0x2410
	mlx90632EEPO             uint32 = 0x2412
	mlx90632EEEa             uint32 = 0x2424
	mlx90632EEEb             uint32 = 0x2426
	mlx90632EEFa             uint32 = 0x2428
	mlx90632EEFb             uint32 = 0x242A
	mlx90632EEGa             uint32 = 0x242C
	mlx90632EEGb             uint32 = 0x242E
	mlx90632EEKa             uint32 = 0x242F
	mlx90632EEHa             uint32 = 0x2481
	mlx90632EEHb             uint32 = 0x2482
	mlx90632EEMeas1          uint32 = 0x24E1
	mlx90632EEMeas2          uint32 = 0x24E2
	mlx90632EEFirst          uint32 = 0x2400
	mlx90632EELast           uint32 = 0x24FF
	mlx90632RegControl       uint32 = 0x3001
	mlx90632RegI2CCmd        uint32 = 0x3005
	mlx90632RegStatus        uint32 = 0x3FFF
	mlx90632RAMBase          uint32 = 0x4000 // RAM_1; RAM_n at base + n - 1
	mlx90632CmdReset         uint16 = 0x0006
	mlx90632CmdEEUnlock      uint16 = 0x554C
	mlx90632StatNewData      uint16 = 0x0001
	mlx90632StatBrownOut     uint16 = 0x0100
	mlx90632StatEEBusy       uint16 = 0x0200
	mlx90632CtrlMode         uint16 = 0x0006
	mlx90632CtrlSOC          uint16 = 0x0008
	mlx90632CtrlMeas         uint16 = 0x01F0
	mlx90632MeasExtended     uint16 = 0x11
	mlx90632RefreshMask      uint16 = 0x0700
	mlx90632Iterations              = 3
	mlx90632NewDataTimeoutMs        = 7000
	mlx90632EEPROMTimeoutMs         = 500
	mlx90632PollMs                  = 2
)

// mlx90632Sleep is a variable so unit tests can skip the waits.
var mlx90632Sleep = func(ms int) { time.Sleep(time.Duration(ms) * time.Millisecond) }

// MLX90632Mode is the operating mode in REG_CONTROL bits 2:1.
type MLX90632Mode uint8

// MLX90632 operating modes.
const (
	MLX90632ModeHalt       MLX90632Mode = 0
	MLX90632ModeSleepStep  MLX90632Mode = 1
	MLX90632ModeStep       MLX90632Mode = 2
	MLX90632ModeContinuous MLX90632Mode = 3
)

// Errors returned by the MLX90632 driver.
var (
	ErrMLX90632Timeout     = periph.NewTimeoutError("MLX90632: new-data timeout")
	ErrMLX90632EEPROMBusy  = periph.NewTimeoutError("MLX90632: EEPROM busy timeout")
	ErrMLX90632Argument    = errors.New("MLX90632: argument out of range")
	ErrMLX90632EEPROMGuard = errors.New("MLX90632: EEPROM write not allowed (pass allowEEPROMWrite=true)")
	ErrMLX90632Protected   = errors.New("MLX90632: WriteRegister refuses the EEPROM region 0x2400-0x24FF")
)

// MLX90632Minimal is the MLX90632 far-infrared thermometer (Melexis) —
// minimal interface.
//
// Factory-calibrated contactless thermometer: object and sensor (ambient)
// temperature. Registers are 16-bit big-endian words at 16-bit addresses: the
// connection must be created with a register width of 2
// (NewI2CConnectionWithWidth). The constructor waits for the EEPROM copy,
// reads the calibration constants once and sets brown_out; the chip stays
// in its default continuous medical/standard measurement at the EEPROM
// refresh rate, emissivity 1.0.
type MLX90632Minimal struct {
	conn       connection.RegisterConnection
	emissivity float64
	extended   bool

	pR, pG, pT, pO, ea, eb, fa, fb, ga, gb, ka, ha, hb float64
}

// NewMLX90632Minimal creates an MLX90632Minimal, reads the calibration and sets brown_out.
func NewMLX90632Minimal(conn connection.RegisterConnection) (*MLX90632Minimal, error) {
	d := &MLX90632Minimal{conn: conn, emissivity: 1.0}
	if err := d.initDevice(); err != nil {
		return nil, err
	}
	return d, nil
}

func (d *MLX90632Minimal) readWords(addr uint32, n int) ([]uint16, error) {
	b, err := d.conn.ReadReg(addr, 2*n)
	if err != nil {
		return nil, err
	}
	w := make([]uint16, n)
	for i := range w {
		w[i] = uint16(b[2*i])<<8 | uint16(b[2*i+1])
	}
	return w, nil
}

func (d *MLX90632Minimal) readWord(addr uint32) (uint16, error) {
	w, err := d.readWords(addr, 1)
	if err != nil {
		return 0, err
	}
	return w[0], nil
}

func (d *MLX90632Minimal) writeWord(addr uint32, v uint16) error {
	return d.conn.WriteReg(addr, []byte{uint8(v >> 8), uint8(v)})
}

func (d *MLX90632Minimal) waitEEPROM() error {
	for waited := 0; ; waited++ {
		s, err := d.readWord(mlx90632RegStatus)
		if err != nil {
			return err
		}
		if s&mlx90632StatEEBusy == 0 {
			return nil
		}
		if waited >= mlx90632EEPROMTimeoutMs {
			return ErrMLX90632EEPROMBusy
		}
		mlx90632Sleep(1)
	}
}

func (d *MLX90632Minimal) initDevice() error {
	if err := d.waitEEPROM(); err != nil {
		return err
	}
	cal, err := d.readWords(mlx90632EEPR, int(mlx90632EEKa-mlx90632EEPR+1))
	if err != nil {
		return err
	}
	s32 := func(addr uint32, shift int) float64 {
		i := addr - mlx90632EEPR
		return float64(int32(uint32(cal[i+1])<<16|uint32(cal[i]))) / math.Ldexp(1, shift)
	}
	s16 := func(addr uint32, shift int) float64 {
		return float64(int16(cal[addr-mlx90632EEPR])) / math.Ldexp(1, shift)
	}
	d.pR, d.pG, d.pT, d.pO = s32(mlx90632EEPR, 8), s32(mlx90632EEPG, 20), s32(mlx90632EEPT, 44), s32(mlx90632EEPO, 8)
	d.ea, d.eb = s32(mlx90632EEEa, 16), s32(mlx90632EEEb, 8)
	d.fa, d.fb, d.ga = s32(mlx90632EEFa, 46), s32(mlx90632EEFb, 36), s32(mlx90632EEGa, 36)
	d.gb, d.ka = s16(mlx90632EEGb, 10), s16(mlx90632EEKa, 10)
	h, err := d.readWords(mlx90632EEHa, 2)
	if err != nil {
		return err
	}
	d.ha, d.hb = float64(int16(h[0]))/16384, float64(int16(h[1]))/1024
	status, err := d.readWord(mlx90632RegStatus)
	if err != nil {
		return err
	}
	if err := d.writeWord(mlx90632RegStatus, (status|mlx90632StatBrownOut)&^mlx90632StatNewData); err != nil {
		return err
	}
	control, err := d.readWord(mlx90632RegControl)
	if err != nil {
		return err
	}
	d.extended = (control&mlx90632CtrlMeas)>>4 == mlx90632MeasExtended
	return nil
}

func (d *MLX90632Minimal) waitNewData() error {
	for waited := 0; ; waited += mlx90632PollMs {
		s, err := d.readWord(mlx90632RegStatus)
		if err != nil {
			return err
		}
		if s&mlx90632StatNewData != 0 {
			return nil
		}
		if waited >= mlx90632NewDataTimeoutMs {
			return ErrMLX90632Timeout
		}
		mlx90632Sleep(mlx90632PollMs)
	}
}

func (d *MLX90632Minimal) ram() ([]int16, error) {
	addr, n := mlx90632RAMBase+3, 6 // RAM_4..RAM_9
	if d.extended {
		addr, n = mlx90632RAMBase+51, 9 // RAM_52..RAM_60
	}
	w, err := d.readWords(addr, n)
	if err != nil {
		return nil, err
	}
	r := make([]int16, n)
	for i, v := range w {
		r[i] = int16(v)
	}
	return r, nil
}

func (d *MLX90632Minimal) clearNewData() error {
	s, err := d.readWord(mlx90632RegStatus)
	if err != nil {
		return err
	}
	return d.writeWord(mlx90632RegStatus, s&^mlx90632StatNewData)
}

func (d *MLX90632Minimal) acquire() (int, []int16, error) {
	if err := d.waitNewData(); err != nil {
		return 0, nil, err
	}
	s, err := d.readWord(mlx90632RegStatus)
	if err != nil {
		return 0, nil, err
	}
	r, err := d.ram()
	if err != nil {
		return 0, nil, err
	}
	if err := d.clearNewData(); err != nil {
		return 0, nil, err
	}
	return int(s>>2) & 0x1F, r, nil
}

func (d *MLX90632Minimal) compute(position int, r []int16) (float32, float32) {
	var ambRaw, refRaw, s, fa float64
	if d.extended {
		ambRaw, refRaw = float64(r[2]), float64(r[5])
		s = float64(int(r[0])-int(r[1])-int(r[3])+int(r[4]))/2 + float64(r[6]) + float64(r[7])
		fa = d.fa / 2
	} else {
		ambRaw, refRaw = float64(r[2]), float64(r[5])
		if position == 2 {
			s = (float64(r[3]) + float64(r[4])) / 2
		} else {
			s = (float64(r[0]) + float64(r[1])) / 2
		}
		fa = d.fa
	}
	vrTa := refRaw + d.gb*(ambRaw/12)
	amb := ((ambRaw / 12) / vrTa) * 524288
	diff := amb - d.pR
	ambient := d.pO + diff/d.pG + d.pT*diff*diff
	vrTo := refRaw + d.ka*(ambRaw/12)
	sto := ((s / 12) / vrTo) * 524288
	taDut := (amb-d.eb)/d.ea + 25
	taK4 := math.Pow(taDut+273.15, 4)
	to := 25.0
	for i := 0; i < mlx90632Iterations; i++ {
		alpha := d.emissivity * fa * d.ha * (1 + d.ga*(to-25) + d.fb*(taDut-25))
		to = math.Sqrt(math.Sqrt(sto/alpha+taK4)) - 273.15 - d.hb
	}
	return float32(to), float32(ambient)
}

// Read waits for new data, reads cycle_position and the RAM words, clears
// new_data and returns the object and ambient temperature in °C.
func (d *MLX90632Minimal) Read() (object, ambient float32, err error) {
	pos, r, err := d.acquire()
	if err != nil {
		return 0, 0, err
	}
	object, ambient = d.compute(pos, r)
	return object, ambient, nil
}

// MLX90632Full is the MLX90632 full interface: modes, step measurements,
// emissivity, measurement type, refresh rate, IDs, reset and raw registers.
type MLX90632Full struct {
	MLX90632Minimal
}

// NewMLX90632Full creates an MLX90632Full, reads the calibration and sets brown_out.
func NewMLX90632Full(conn connection.RegisterConnection) (*MLX90632Full, error) {
	d := &MLX90632Full{MLX90632Minimal{conn: conn, emissivity: 1.0}}
	if err := d.initDevice(); err != nil {
		return nil, err
	}
	return d, nil
}

// ReadObject returns the object temperature in °C (reads the full RAM set).
func (d *MLX90632Full) ReadObject() (float32, error) {
	o, _, err := d.Read()
	return o, err
}

// ReadAmbient returns the sensor (ambient) temperature in °C (reads the full RAM set).
func (d *MLX90632Full) ReadAmbient() (float32, error) {
	_, a, err := d.Read()
	return a, err
}

// ReadRaw returns the current RAM words without waiting: RAM_4–RAM_9
// (medical/standard) or RAM_52–RAM_60 (extended range), signed.
func (d *MLX90632Full) ReadRaw() ([]int16, error) { return d.ram() }

// NewData reports REG_STATUS.new_data.
func (d *MLX90632Full) NewData() (bool, error) {
	s, err := d.readWord(mlx90632RegStatus)
	return s&mlx90632StatNewData != 0, err
}

// ClearNewData clears REG_STATUS.new_data (read-modify-write).
func (d *MLX90632Full) ClearNewData() error { return d.clearNewData() }

// CyclePosition returns REG_STATUS[6:2], the table position of the latest measurement.
func (d *MLX90632Full) CyclePosition() (int, error) {
	s, err := d.readWord(mlx90632RegStatus)
	return int(s>>2) & 0x1F, err
}

// SetEmissivity sets the driver-side emissivity (0.1–1.0) used in the object formula.
func (d *MLX90632Full) SetEmissivity(epsilon float32) error {
	if epsilon < 0.1 || epsilon > 1.0 {
		return ErrMLX90632Argument
	}
	d.emissivity = float64(epsilon)
	return nil
}

// GetEmissivity returns the emissivity used in the object formula.
func (d *MLX90632Full) GetEmissivity() float32 { return float32(d.emissivity) }

// SetMode sets REG_CONTROL.mode.
func (d *MLX90632Full) SetMode(mode MLX90632Mode) error {
	if mode > MLX90632ModeContinuous {
		return ErrMLX90632Argument
	}
	c, err := d.readWord(mlx90632RegControl)
	if err != nil {
		return err
	}
	return d.writeWord(mlx90632RegControl, c&^mlx90632CtrlMode|uint16(mode)<<1)
}

// MeasureOnce triggers two measurements (soc) in a step mode, each awaited
// through new_data, and returns the object and ambient temperature in °C.
func (d *MLX90632Full) MeasureOnce() (object, ambient float32, err error) {
	var pos int
	var r []int16
	for i := 0; i < 2; i++ {
		if err = d.clearNewData(); err != nil {
			return
		}
		var c uint16
		if c, err = d.readWord(mlx90632RegControl); err != nil {
			return
		}
		if err = d.writeWord(mlx90632RegControl, c|mlx90632CtrlSOC); err != nil {
			return
		}
		if pos, r, err = d.acquire(); err != nil {
			return
		}
	}
	object, ambient = d.compute(pos, r)
	return
}

// SetMeasurementType switches between the medical/standard (false) and the
// extended-range (true, medical version only) measurement: addressed reset,
// halt with the new meas_select, then the previous mode is restored. Lasts
// until the next reset.
func (d *MLX90632Full) SetMeasurementType(extended bool) error {
	c, err := d.readWord(mlx90632RegControl)
	if err != nil {
		return err
	}
	mode := c & mlx90632CtrlMode
	if err := d.writeWord(mlx90632RegI2CCmd, mlx90632CmdReset); err != nil {
		return err
	}
	mlx90632Sleep(1)
	if err := d.initDevice(); err != nil {
		return err
	}
	meas := uint16(0)
	if extended {
		meas = mlx90632MeasExtended
	}
	if c, err = d.readWord(mlx90632RegControl); err != nil {
		return err
	}
	if err := d.writeWord(mlx90632RegControl, c&^(mlx90632CtrlMode|mlx90632CtrlMeas)|meas<<4); err != nil {
		return err
	}
	if c, err = d.readWord(mlx90632RegControl); err != nil {
		return err
	}
	if err := d.writeWord(mlx90632RegControl, c&^mlx90632CtrlMode|mode); err != nil {
		return err
	}
	d.extended = extended
	return nil
}

func (d *MLX90632Full) writeEEPROM(addr uint32, v uint16) error {
	for _, value := range []uint16{0, v} {
		if err := d.writeWord(mlx90632RegI2CCmd, mlx90632CmdEEUnlock); err != nil {
			return err
		}
		if err := d.writeWord(addr, value); err != nil {
			return err
		}
		if err := d.waitEEPROM(); err != nil {
			return err
		}
	}
	return nil
}

// SetRefreshRate writes the medical/standard refresh rate (0.5, 1, 2, 4, 8,
// 16, 32 or 64 Hz) to EE_MEAS_1/EE_MEAS_2. EEPROM write: refused unless
// allowEEPROMWrite is true; words already holding the rate are not
// rewritten; the device is halted during the write and its mode restored.
func (d *MLX90632Full) SetRefreshRate(hertz float32, allowEEPROMWrite bool) error {
	code := -1
	for c := 0; c < 8; c++ {
		if math.Abs(0.5*float64(int(1)<<c)-float64(hertz)) < 1e-6 {
			code = c
		}
	}
	if code < 0 {
		return ErrMLX90632Argument
	}
	if !allowEEPROMWrite {
		return ErrMLX90632EEPROMGuard
	}
	control, err := d.readWord(mlx90632RegControl)
	if err != nil {
		return err
	}
	if err := d.writeWord(mlx90632RegControl, control&^mlx90632CtrlMode); err != nil {
		return err
	}
	var werr error
	for _, addr := range []uint32{mlx90632EEMeas1, mlx90632EEMeas2} {
		old, err := d.readWord(addr)
		if err != nil {
			werr = err
			break
		}
		nv := old&^mlx90632RefreshMask | uint16(code)<<8
		if nv != old {
			if werr = d.writeEEPROM(addr, nv); werr != nil {
				break
			}
		}
	}
	if err := d.writeWord(mlx90632RegControl, control); err != nil && werr == nil {
		werr = err
	}
	return werr
}

// GetRefreshRate returns the medical/standard refresh rate in Hz from EE_MEAS_1.
func (d *MLX90632Full) GetRefreshRate() (float32, error) {
	w, err := d.readWord(mlx90632EEMeas1)
	return 0.5 * float32(int(1)<<((w&mlx90632RefreshMask)>>8)), err
}

// ProductCode returns EE_PRODUCT_CODE (sensor version and field of view).
func (d *MLX90632Full) ProductCode() (uint16, error) { return d.readWord(mlx90632EEProduct) }

// ChipID returns the unique chip ID words ID0–ID2.
func (d *MLX90632Full) ChipID() ([3]uint16, error) {
	var id [3]uint16
	w, err := d.readWords(mlx90632EEID0, 3)
	if err != nil {
		return id, err
	}
	copy(id[:], w)
	return id, nil
}

// SoftReset sends the addressed reset (0x3005 ← 0x0006), waits and
// re-initialises; mode and measurement type return to their EEPROM defaults.
func (d *MLX90632Full) SoftReset() error {
	if err := d.writeWord(mlx90632RegI2CCmd, mlx90632CmdReset); err != nil {
		return err
	}
	mlx90632Sleep(1)
	return d.initDevice()
}

// ReadRegister reads a raw 16-bit word (diagnostics).
func (d *MLX90632Full) ReadRegister(addr uint16) (uint16, error) { return d.readWord(uint32(addr)) }

// WriteRegister writes a raw 16-bit word (diagnostics); the EEPROM region
// 0x2400–0x24FF is refused.
func (d *MLX90632Full) WriteRegister(addr uint16, value uint16) error {
	if uint32(addr) >= mlx90632EEFirst && uint32(addr) <= mlx90632EELast {
		return ErrMLX90632Protected
	}
	return d.writeWord(uint32(addr), value)
}
