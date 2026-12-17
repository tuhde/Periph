package temperature

// The calibration extraction and the temperature calculation are a port of
// the Melexis reference library mlx90640-library
// (https://github.com/melexis/mlx90640-library, Apache License 2.0,
// functions/MLX90640_API.c at commit f6be7ca), checked against the worked
// example of datasheet section 11.2. Where the two differ the driver follows
// the datasheet formulas: emissivity before the gradient (TGC) compensation,
// the compensation pixel chosen by the pixel pattern, and the range-specific
// recalculation only outside 0 °C…CT3.

import (
	"errors"
	"github.com/tuhde/Periph/go/periph"
	"math"
	"time"

	"github.com/tuhde/Periph/go/periph/connection"
)

// MLX90640I2CAddress is the default 7-bit slave address (programmable in EEPROM 0x240F).
const MLX90640I2CAddress uint8 = 0x33

// MLX90640 memory map and register bits (16-bit addresses).
const (
	mlx90640RAMBase       uint32 = 0x0400
	mlx90640RAMWords             = 832
	mlx90640EEBase        uint32 = 0x2400
	mlx90640EEWords              = 832
	mlx90640EELast        uint32 = 0x273F
	mlx90640EEI2CAddress  uint32 = 0x240F
	mlx90640RegStatus     uint32 = 0x8000
	mlx90640RegControl1   uint32 = 0x800D
	mlx90640StatStart     uint16 = 0x0020
	mlx90640StatNewData   uint16 = 0x0008
	mlx90640StatSubpage   uint16 = 0x0007
	mlx90640CtrlChess     uint16 = 0x1000
	mlx90640CtrlResMask   uint16 = 0x0C00
	mlx90640CtrlRateMask  uint16 = 0x0380
	mlx90640CtrlSelMask   uint16 = 0x0070
	mlx90640CtrlRepeat    uint16 = 0x0008
	mlx90640CtrlSubpages  uint16 = 0x0001
	mlx90640Pixels               = 768
	mlx90640Rows                 = 24
	mlx90640Columns              = 32
	mlx90640ChunkWords           = 32
	mlx90640PollMs               = 5
	mlx90640StartupMs            = 80
	mlx90640EEPROMWriteMs        = 5
	mlx90640TaShift              = 8.0
)

// mlx90640Sleep is a variable so unit tests can skip the waits.
var mlx90640Sleep = func(ms int) { time.Sleep(time.Duration(ms) * time.Millisecond) }

// MLX90640SubpageMode selects which subpages the chip measures.
type MLX90640SubpageMode uint8

// MLX90640 subpage modes.
const (
	MLX90640Alternate MLX90640SubpageMode = 0 // toggle subpage 0/1 (default)
	MLX90640Subpage0  MLX90640SubpageMode = 1 // repeat subpage 0 only
	MLX90640Subpage1  MLX90640SubpageMode = 2 // repeat subpage 1 only
)

// Errors returned by the MLX90640 driver.
var (
	ErrMLX90640Timeout     = periph.NewTimeoutError("MLX90640: new-data timeout")
	ErrMLX90640Argument    = errors.New("MLX90640: argument out of range")
	ErrMLX90640EEPROMGuard = errors.New("MLX90640: EEPROM write not allowed (pass allowEEPROMWrite=true)")
	ErrMLX90640Protected   = errors.New("MLX90640: WriteRegister refuses the EEPROM region 0x2400-0x273F")
)

func mlx90640S(v uint16, bits uint) int {
	v &= uint16(1<<bits - 1)
	if v >= uint16(1<<(bits-1)) {
		return int(v) - 1<<bits
	}
	return int(v)
}

func mlx90640Root4(x float64) float64 {
	if x < 0 {
		return math.NaN()
	}
	return math.Sqrt(math.Sqrt(x))
}

// MLX90640Minimal is the MLX90640 32 × 24 far-infrared thermal array
// (Melexis) — minimal interface.
//
// Registers are 16-bit big-endian words at 16-bit addresses: the connection
// must be created with a register width of 2 (NewI2CConnectionWithWidth).
// The constructor waits the start-up time (80 ms plus one refresh period)
// and reads the whole EEPROM (832 words, kept in the driver; the per-pixel
// parameters are derived from it on the fly). The chip stays at its EEPROM
// defaults (chess pattern, 2 Hz per subpage, 18-bit ADC); emissivity 1.0,
// reflected temperature Ta − 8 °C. Each subpage transfers 1664 bytes
// (about 40 ms at 400 kHz, 17 ms at 1 MHz), which limits the usable
// refresh rate to 16 Hz at 400 kHz and 32 Hz at 1 MHz.
type MLX90640Minimal struct {
	conn       connection.RegisterConnection
	emissivity float64
	tr         float64 // NaN = Ta − 8 °C
	ta         float64
	frame      []float32
	correct    bool
	ee         [mlx90640EEWords]uint16

	kVdd, vdd25, kvPTAT, ktPTAT, vPTAT25, alphaPTAT float64
	gainEE, tgc, ksTa                               float64
	resEE                                           int
	ct, ksTo, alphaCorr                             [4]float64
	alphaCP, offsetCP                               [2]float64
	ktaCP, kvCP                                     float64
	calChess                                        bool
	ilChess                                         [3]float64
	occRow, accRow                                  [mlx90640Rows]int
	occCol, accCol                                  [mlx90640Columns]int
	occScales, accScales                            [3]uint
	offsetRef, alphaRef                             int
	alphaDiv, ktaScale1, kvScale                    float64
	ktaRC, kvT                                      [4]int
	ktaScale2                                       uint
}

// NewMLX90640Minimal creates an MLX90640Minimal and reads the calibration data.
func NewMLX90640Minimal(conn connection.RegisterConnection) (*MLX90640Minimal, error) {
	d := &MLX90640Minimal{}
	if err := d.setup(conn); err != nil {
		return nil, err
	}
	return d, nil
}

func (d *MLX90640Minimal) setup(conn connection.RegisterConnection) error {
	d.conn, d.emissivity, d.tr = conn, 1.0, math.NaN()
	period, err := d.periodMs()
	if err != nil {
		return err
	}
	mlx90640Sleep(mlx90640StartupMs + int(period))
	if err := d.readWordsInto(mlx90640EEBase, d.ee[:]); err != nil {
		return err
	}
	d.extract()
	return nil
}

func (d *MLX90640Minimal) readWordsInto(addr uint32, out []uint16) error {
	for i := 0; i < len(out); i += mlx90640ChunkWords {
		n := len(out) - i
		if n > mlx90640ChunkWords {
			n = mlx90640ChunkWords
		}
		b, err := d.conn.ReadReg(addr+uint32(i), 2*n)
		if err != nil {
			return err
		}
		for k := 0; k < n; k++ {
			out[i+k] = uint16(b[2*k])<<8 | uint16(b[2*k+1])
		}
	}
	return nil
}

func (d *MLX90640Minimal) readWord(addr uint32) (uint16, error) {
	var w [1]uint16
	err := d.readWordsInto(addr, w[:])
	return w[0], err
}

func (d *MLX90640Minimal) writeWord(addr uint32, v uint16) error {
	return d.conn.WriteReg(addr, []byte{uint8(v >> 8), uint8(v)})
}

func (d *MLX90640Minimal) periodMs() (float64, error) {
	c, err := d.readWord(mlx90640RegControl1)
	if err != nil {
		return 0, err
	}
	return 2000.0 / float64(int(1)<<((c&mlx90640CtrlRateMask)>>7)), nil
}

// extract restores the common calibration parameters (datasheet 11.1).
func (d *MLX90640Minimal) extract() {
	ee := &d.ee
	d.kVdd = float64(mlx90640S(ee[0x33]>>8, 8) * 32)
	d.vdd25 = float64((int(ee[0x33]&0xFF)-256)*32 - 8192)
	d.kvPTAT = float64(mlx90640S(ee[0x32]>>10, 6)) / 4096
	d.ktPTAT = float64(mlx90640S(ee[0x32], 10)) / 8
	d.vPTAT25 = float64(int16(ee[0x31]))
	d.alphaPTAT = float64(ee[0x10]>>12)/4 + 8
	d.gainEE = float64(int16(ee[0x30]))
	d.tgc = float64(mlx90640S(ee[0x3C], 8)) / 32
	d.resEE = int(ee[0x38]>>12) & 0x3
	d.ksTa = float64(mlx90640S(ee[0x3C]>>8, 8)) / 8192
	step := int(ee[0x3F]>>12&0x3) * 10
	ct3 := int(ee[0x3F]>>4&0xF) * step
	ct4 := ct3 + int(ee[0x3F]>>8&0xF)*step
	d.ct = [4]float64{-40, 0, float64(ct3), float64(ct4)}
	scale := math.Ldexp(1, int(ee[0x3F]&0xF)+8)
	d.ksTo = [4]float64{float64(mlx90640S(ee[0x3D], 8)) / scale, float64(mlx90640S(ee[0x3D]>>8, 8)) / scale,
		float64(mlx90640S(ee[0x3E], 8)) / scale, float64(mlx90640S(ee[0x3E]>>8, 8)) / scale}
	k := d.ksTo
	d.alphaCorr = [4]float64{1 / (1 + k[0]*40), 1, 1 + k[1]*float64(ct3),
		(1 + k[1]*float64(ct3)) * (1 + k[2]*float64(ct4-ct3))}
	a0 := float64(mlx90640S(ee[0x39], 10)) / math.Ldexp(1, int(ee[0x20]>>12)+27)
	d.alphaCP = [2]float64{a0, a0 * (1 + float64(mlx90640S(ee[0x39]>>10, 6))/128)}
	off0 := mlx90640S(ee[0x3A], 10)
	d.offsetCP = [2]float64{float64(off0), float64(off0 + mlx90640S(ee[0x3A]>>10, 6))}
	kta1 := int(ee[0x38]>>4&0xF) + 8
	kvs := int(ee[0x38] >> 8 & 0xF)
	d.ktaCP = float64(mlx90640S(ee[0x3B], 8)) / math.Ldexp(1, kta1)
	d.kvCP = float64(mlx90640S(ee[0x3B]>>8, 8)) / math.Ldexp(1, kvs)
	d.calChess = ee[0x0A]&0x0800 == 0
	d.ilChess = [3]float64{float64(mlx90640S(ee[0x35], 6)) / 16, float64(mlx90640S(ee[0x35]>>6, 5)) / 2,
		float64(mlx90640S(ee[0x35]>>11, 5)) / 8}
	for i := 0; i < mlx90640Rows; i++ {
		sh := uint(4 * (i % 4))
		d.occRow[i] = mlx90640S(ee[0x12+i/4]>>sh, 4)
		d.accRow[i] = mlx90640S(ee[0x22+i/4]>>sh, 4)
	}
	for j := 0; j < mlx90640Columns; j++ {
		sh := uint(4 * (j % 4))
		d.occCol[j] = mlx90640S(ee[0x18+j/4]>>sh, 4)
		d.accCol[j] = mlx90640S(ee[0x28+j/4]>>sh, 4)
	}
	d.occScales = [3]uint{uint(ee[0x10] >> 8 & 0xF), uint(ee[0x10] >> 4 & 0xF), uint(ee[0x10] & 0xF)}
	d.accScales = [3]uint{uint(ee[0x20] >> 8 & 0xF), uint(ee[0x20] >> 4 & 0xF), uint(ee[0x20] & 0xF)}
	d.offsetRef = int(int16(ee[0x11]))
	d.alphaRef = int(ee[0x21])
	d.alphaDiv = math.Ldexp(1, int(ee[0x20]>>12)+30)
	d.ktaRC = [4]int{mlx90640S(ee[0x36]>>8, 8), mlx90640S(ee[0x37]>>8, 8), mlx90640S(ee[0x36], 8), mlx90640S(ee[0x37], 8)}
	d.ktaScale1 = math.Ldexp(1, kta1)
	d.ktaScale2 = uint(ee[0x38] & 0xF)
	d.kvT = [4]int{mlx90640S(ee[0x34]>>12, 4), mlx90640S(ee[0x34]>>4, 4), mlx90640S(ee[0x34]>>8, 4), mlx90640S(ee[0x34], 4)}
	d.kvScale = math.Ldexp(1, kvs)
}

// pixelParams returns offset, alpha, Kta and Kv of pixel index p (datasheet 11.1.3–11.1.6).
func (d *MLX90640Minimal) pixelParams(p int) (offset, alpha, kta, kv float64) {
	w := d.ee[0x40+p]
	i, j := p/mlx90640Columns, p%mlx90640Columns
	s := d.occScales
	offset = float64(d.offsetRef + d.occRow[i]<<s[0] + d.occCol[j]<<s[1] + mlx90640S(w>>10, 6)*(1<<s[2]))
	s = d.accScales
	alpha = float64(d.alphaRef+d.accRow[i]<<s[0]+d.accCol[j]<<s[1]+mlx90640S(w>>4, 6)*(1<<s[2])) / d.alphaDiv
	split := 2*(i%2) + j%2
	kta = float64(d.ktaRC[split]+mlx90640S(w>>1, 3)*(1<<d.ktaScale2)) / d.ktaScale1
	kv = float64(d.kvT[split]) / d.kvScale
	return
}

func (d *MLX90640Minimal) waitNewData() (uint16, error) {
	period, err := d.periodMs()
	if err != nil {
		return 0, err
	}
	timeout := 3*int(period) + 100
	for waited := 0; ; waited += mlx90640PollMs {
		s, err := d.readWord(mlx90640RegStatus)
		if err != nil {
			return 0, err
		}
		if s&mlx90640StatNewData != 0 {
			return s, nil
		}
		if waited >= timeout {
			return 0, ErrMLX90640Timeout
		}
		mlx90640Sleep(mlx90640PollMs)
	}
}

func (d *MLX90640Minimal) clearNewData() error {
	s, err := d.readWord(mlx90640RegStatus)
	if err != nil {
		return err
	}
	return d.writeWord(mlx90640RegStatus, s&^(mlx90640StatNewData|mlx90640StatStart))
}

func (d *MLX90640Minimal) readRAM(ram *[mlx90640RAMWords]int16) error {
	var w [mlx90640RAMWords]uint16
	if err := d.readWordsInto(mlx90640RAMBase, w[:]); err != nil {
		return err
	}
	for i, v := range w {
		ram[i] = int16(v)
	}
	return nil
}

// acquire waits for a subpage, reads the RAM and control register 1 and clears new_data.
func (d *MLX90640Minimal) acquire(ram *[mlx90640RAMWords]int16) (subpage int, control uint16, err error) {
	s, err := d.waitNewData()
	if err != nil {
		return 0, 0, err
	}
	if err = d.readRAM(ram); err != nil {
		return 0, 0, err
	}
	if err = d.clearNewData(); err != nil {
		return 0, 0, err
	}
	control, err = d.readWord(mlx90640RegControl1)
	return int(s & mlx90640StatSubpage), control, err
}

func (d *MLX90640Minimal) vddTa(ram *[mlx90640RAMWords]int16, control uint16) (vdd, ta float64) {
	resCorr := math.Ldexp(1, d.resEE) / math.Ldexp(1, int(control&mlx90640CtrlResMask>>10))
	vdd = (resCorr*float64(ram[810])-d.vdd25)/d.kVdd + 3.3
	ptat := float64(ram[800])
	ptatArt := ptat / (ptat*d.alphaPTAT + float64(ram[768])) * 262144
	ta = (ptatArt/(1+d.kvPTAT*(vdd-3.3))-d.vPTAT25)/d.ktPTAT + 25
	return
}

// compute writes To of the pixels measured in subpage into out (datasheet
// 11.2.2) and returns Ta.
func (d *MLX90640Minimal) compute(subpage int, ram *[mlx90640RAMWords]int16, control uint16, out []float32) float64 {
	vdd, ta := d.vddTa(ram, control)
	d.ta = ta
	dta, dvdd := ta-25, vdd-3.3
	gain := d.gainEE / float64(ram[778])
	chess := control&mlx90640CtrlChess != 0
	sameMode := chess == d.calChess
	cpScale := (1 + d.ktaCP*dta) * (1 + d.kvCP*dvdd)
	il0 := 0.0
	if !sameMode {
		il0 = d.ilChess[0]
	}
	cp := [2]float64{float64(ram[776])*gain - d.offsetCP[0]*cpScale,
		float64(ram[808])*gain - (d.offsetCP[1]+il0)*cpScale}
	tr := d.tr
	if math.IsNaN(tr) {
		tr = ta - mlx90640TaShift
	}
	ta4 := math.Pow(ta+273.15, 4)
	tr4 := math.Pow(tr+273.15, 4)
	taTr := tr4 - (tr4-ta4)/d.emissivity
	ksTa := 1 + d.ksTa*dta
	ks2 := d.ksTo[1]
	for p := 0; p < mlx90640Pixels; p++ {
		il := (p / mlx90640Columns) % 2
		pattern := il
		if chess {
			pattern = il ^ (p % 2)
		}
		if pattern != subpage {
			continue
		}
		if d.ee[0x40+p] == 0 {
			out[p] = float32(math.NaN())
			continue
		}
		offset, alpha, kta, kv := d.pixelParams(p)
		ir := float64(ram[p])*gain - offset*(1+kta*dta)*(1+kv*dvdd)
		if !sameMode {
			conv := float64(((p+2)/4 - (p+3)/4 + (p+1)/4 - p/4) * (1 - 2*il))
			ir += d.ilChess[2]*float64(2*il-1) - d.ilChess[1]*conv
		}
		ir = ir/d.emissivity - d.tgc*cp[pattern]
		a := (alpha - d.tgc*d.alphaCP[pattern]) * ksTa
		sx := ks2 * mlx90640Root4(a*a*a*ir+a*a*a*a*taTr)
		to := mlx90640Root4(ir/(a*(1-ks2*273.15)+sx)+taTr) - 273.15
		if to < 0 || to >= d.ct[2] {
			r := 0
			if to >= d.ct[3] {
				r = 3
			} else if to >= 0 {
				r = 2
			}
			to = mlx90640Root4(ir/(a*d.alphaCorr[r]*(1+d.ksTo[r]*(to-d.ct[r])))+taTr) - 273.15
		}
		out[p] = float32(to)
	}
	return ta
}

func (d *MLX90640Minimal) isBad(p int) bool {
	w := d.ee[0x40+p]
	return w == 0 || w&1 != 0
}

func (d *MLX90640Minimal) correctFrame(frame []float32) {
	src := make([]float32, len(frame))
	copy(src, frame)
	for p := 0; p < mlx90640Pixels; p++ {
		if !d.isBad(p) {
			continue
		}
		i, j := p/mlx90640Columns, p%mlx90640Columns
		sum, n := 0.0, 0
		for _, o := range [4][2]int{{-1, 0}, {1, 0}, {0, -1}, {0, 1}} {
			r, c := i+o[0], j+o[1]
			if r < 0 || r >= mlx90640Rows || c < 0 || c >= mlx90640Columns {
				continue
			}
			q := r*mlx90640Columns + c
			if d.isBad(q) || math.IsNaN(float64(src[q])) {
				continue
			}
			sum += float64(src[q])
			n++
		}
		if n > 0 {
			frame[p] = float32(sum / float64(n))
		} else {
			frame[p] = float32(math.NaN())
		}
	}
}

// ReadFrame waits for two subpages (clearing new_data after each) and returns
// 768 temperatures in °C, row-major (24 rows × 32 columns); failed pixels
// (EEPROM word 0x0000) are NaN.
func (d *MLX90640Minimal) ReadFrame() ([]float32, error) {
	frame := make([]float32, mlx90640Pixels)
	for i := range frame {
		frame[i] = float32(math.NaN())
	}
	var ram [mlx90640RAMWords]int16
	for k := 0; k < 2; k++ {
		sp, control, err := d.acquire(&ram)
		if err != nil {
			return nil, err
		}
		d.compute(sp, &ram, control, frame)
	}
	if d.correct {
		d.correctFrame(frame)
	}
	d.frame = frame
	return frame, nil
}

// ReadAmbient reads a new subpage and returns the ambient temperature Ta in °C.
func (d *MLX90640Minimal) ReadAmbient() (float32, error) {
	var ram [mlx90640RAMWords]int16
	_, control, err := d.acquire(&ram)
	if err != nil {
		return 0, err
	}
	_, d.ta = d.vddTa(&ram, control)
	return float32(d.ta), nil
}

// MLX90640Full is the MLX90640 full interface: subpages, refresh rate,
// resolution, reading pattern, subpage mode, emissivity, reflected
// temperature, bad pixels, the I²C address and raw registers.
type MLX90640Full struct {
	MLX90640Minimal
}

// NewMLX90640Full creates an MLX90640Full and reads the calibration data.
func NewMLX90640Full(conn connection.RegisterConnection) (*MLX90640Full, error) {
	d := &MLX90640Full{}
	if err := d.setup(conn); err != nil {
		return nil, err
	}
	return d, nil
}

// ReadSubpage reads and computes one subpage: returns the subpage number
// (0 or 1) and 768 temperatures in °C of which only that subpage's pixels
// are valid; the others are NaN.
func (d *MLX90640Full) ReadSubpage() (int, []float32, error) {
	values := make([]float32, mlx90640Pixels)
	for i := range values {
		values[i] = float32(math.NaN())
	}
	var ram [mlx90640RAMWords]int16
	sp, control, err := d.acquire(&ram)
	if err != nil {
		return 0, nil, err
	}
	d.compute(sp, &ram, control, values)
	return sp, values, nil
}

// ReadPixel returns one pixel (row 0–23, column 0–31) of the latest frame in
// °C; a frame is read first if none was read yet.
func (d *MLX90640Full) ReadPixel(row, column int) (float32, error) {
	if row < 0 || row >= mlx90640Rows || column < 0 || column >= mlx90640Columns {
		return 0, ErrMLX90640Argument
	}
	if d.frame == nil {
		if _, err := d.ReadFrame(); err != nil {
			return 0, err
		}
	}
	return d.frame[row*mlx90640Columns+column], nil
}

// ReadRaw reads the RAM block 0x0400–0x073F (832 signed words) without waiting.
func (d *MLX90640Full) ReadRaw() ([]int16, error) {
	var ram [mlx90640RAMWords]int16
	if err := d.readRAM(&ram); err != nil {
		return nil, err
	}
	return ram[:], nil
}

// DataReady reports new_data in the status register.
func (d *MLX90640Full) DataReady() (bool, error) {
	s, err := d.readWord(mlx90640RegStatus)
	return s&mlx90640StatNewData != 0, err
}

// ClearDataReady clears new_data in the status register.
func (d *MLX90640Full) ClearDataReady() error { return d.clearNewData() }

func (d *MLX90640Full) updateControl(mask, value uint16) error {
	c, err := d.readWord(mlx90640RegControl1)
	if err != nil {
		return err
	}
	return d.writeWord(mlx90640RegControl1, c&^mask|value)
}

// SetRefreshRate sets the subpage refresh rate: 0.5, 1, 2, 4, 8, 16, 32 or 64 Hz.
func (d *MLX90640Full) SetRefreshRate(hertz float32) error {
	for c := 0; c < 8; c++ {
		if math.Abs(0.5*float64(int(1)<<c)-float64(hertz)) < 1e-6 {
			return d.updateControl(mlx90640CtrlRateMask, uint16(c)<<7)
		}
	}
	return ErrMLX90640Argument
}

// GetRefreshRate returns the subpage refresh rate in Hz.
func (d *MLX90640Full) GetRefreshRate() (float32, error) {
	c, err := d.readWord(mlx90640RegControl1)
	return 0.5 * float32(int(1)<<((c&mlx90640CtrlRateMask)>>7)), err
}

// SetResolution sets the ADC resolution (16–19 bits); the driver corrects
// for it in the calculation.
func (d *MLX90640Full) SetResolution(bits int) error {
	if bits < 16 || bits > 19 {
		return ErrMLX90640Argument
	}
	return d.updateControl(mlx90640CtrlResMask, uint16(bits-16)<<10)
}

// GetResolution returns the ADC resolution in bits (16–19).
func (d *MLX90640Full) GetResolution() (int, error) {
	c, err := d.readWord(mlx90640RegControl1)
	return 16 + int(c&mlx90640CtrlResMask>>10), err
}

// SetChessMode selects the chess pattern (true, factory calibration) or the
// interleaved mode (false: interleaved offset correction, lower accuracy).
func (d *MLX90640Full) SetChessMode(chess bool) error {
	var v uint16
	if chess {
		v = mlx90640CtrlChess
	}
	return d.updateControl(mlx90640CtrlChess, v)
}

// SetSubpageMode selects alternating subpages or a repeated single subpage.
func (d *MLX90640Full) SetSubpageMode(mode MLX90640SubpageMode) error {
	v := mlx90640CtrlSubpages
	switch mode {
	case MLX90640Alternate:
	case MLX90640Subpage0:
		v |= mlx90640CtrlRepeat
	case MLX90640Subpage1:
		v |= mlx90640CtrlRepeat | 1<<4
	default:
		return ErrMLX90640Argument
	}
	return d.updateControl(mlx90640CtrlSubpages|mlx90640CtrlRepeat|mlx90640CtrlSelMask, v)
}

// SetEmissivity sets the driver-side emissivity (0.1–1.0).
func (d *MLX90640Full) SetEmissivity(epsilon float32) error {
	if epsilon < 0.1 || epsilon > 1.0 {
		return ErrMLX90640Argument
	}
	d.emissivity = float64(epsilon)
	return nil
}

// GetEmissivity returns the emissivity used in the calculation.
func (d *MLX90640Full) GetEmissivity() float32 { return float32(d.emissivity) }

// SetReflectedTemperature sets the reflected temperature Tr in °C; NaN
// selects the default Ta − 8 °C.
func (d *MLX90640Full) SetReflectedTemperature(celsius float32) { d.tr = float64(celsius) }

// StepMeasurement starts a measurement in step mode (start_of_measurement).
func (d *MLX90640Full) StepMeasurement() error {
	s, err := d.readWord(mlx90640RegStatus)
	if err != nil {
		return err
	}
	return d.writeWord(mlx90640RegStatus, (s|mlx90640StatStart)&^mlx90640StatNewData)
}

// BadPixels returns the frame indices (row*32 + column) of the failed
// (EEPROM word 0x0000) and outlier pixels.
func (d *MLX90640Full) BadPixels() []int {
	var bad []int
	for p := 0; p < mlx90640Pixels; p++ {
		if d.isBad(p) {
			bad = append(bad, p)
		}
	}
	return bad
}

// CorrectBadPixels enables replacing failed and outlier pixels in ReadFrame
// by the mean of their valid horizontal and vertical neighbours.
func (d *MLX90640Full) CorrectBadPixels(on bool) { d.correct = on }

// SetI2CAddress programs a new I²C address (0x01–0x7F) into EEPROM 0x240F,
// effective after a power cycle: erase (0x0000), wait 5 ms, write, wait 5 ms.
// Refused unless allowEEPROMWrite is true (about 10 write cycles).
func (d *MLX90640Full) SetI2CAddress(address uint8, allowEEPROMWrite bool) error {
	if address < 0x01 || address > 0x7F {
		return ErrMLX90640Argument
	}
	if !allowEEPROMWrite {
		return ErrMLX90640EEPROMGuard
	}
	old, err := d.readWord(mlx90640EEI2CAddress)
	if err != nil {
		return err
	}
	if err := d.writeWord(mlx90640EEI2CAddress, 0x0000); err != nil {
		return err
	}
	mlx90640Sleep(mlx90640EEPROMWriteMs)
	if err := d.writeWord(mlx90640EEI2CAddress, old&0xFF00|uint16(address)); err != nil {
		return err
	}
	mlx90640Sleep(mlx90640EEPROMWriteMs)
	return nil
}

// ReadRegister reads a raw 16-bit word (diagnostics).
func (d *MLX90640Full) ReadRegister(addr uint16) (uint16, error) { return d.readWord(uint32(addr)) }

// WriteRegister writes a raw 16-bit word (diagnostics); the EEPROM region
// 0x2400–0x273F is refused.
func (d *MLX90640Full) WriteRegister(addr uint16, value uint16) error {
	if uint32(addr) >= mlx90640EEBase && uint32(addr) <= mlx90640EELast {
		return ErrMLX90640Protected
	}
	return d.writeWord(uint32(addr), value)
}
