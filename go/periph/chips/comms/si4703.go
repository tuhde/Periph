package comms

import (
	"errors"
	"fmt"
	"github.com/tuhde/Periph/go/periph"
	"sync"
	"time"

	"github.com/tuhde/Periph/go/periph/connection"
)

// Si4702/03 band constants.
const (
	Si4703BandUSEurope  uint8 = 0 // 87.5-108 MHz
	Si4703BandJapanWide uint8 = 1 // 76-108 MHz
	Si4703BandJapan     uint8 = 2 // 76-90 MHz
)

// Si4702/03 channel spacing constants.
const (
	Si4703Space200K uint8 = 0
	Si4703Space100K uint8 = 1
	Si4703Space50K  uint8 = 2
)

// Si4702/03 GPIO mode constants.
const (
	Si4703GPIOHighZ    uint8 = 0
	Si4703GPIOFunction uint8 = 1 // GPIO2: interrupt, GPIO3: stereo indicator
	Si4703GPIOLow      uint8 = 2
	Si4703GPIOHigh     uint8 = 3
)

// Si4702/03 interrupt sources.
const (
	Si4703SourceRDSReady         uint8 = 0x01
	Si4703SourceSeekTuneComplete uint8 = 0x02
)

// Si4703Addr is the fixed 7-bit I²C address.
const Si4703Addr uint8 = 0x10

// Errors returned by the Si4702/03 drivers.
var (
	ErrSi4703NotFound = errors.New("si4703: chip not found (DEVICEID is not 0x1242)")
	ErrSi4703Timeout  = periph.NewTimeoutError("si4703: timeout waiting for STC")
	ErrSi4703Standby  = errors.New("si4703: chip is in standby")
	ErrSi4703NoRDS    = errors.New("si4703: Si4702 has no RDS")
	ErrSi4703Argument = errors.New("si4703: argument out of range")
)

var si4703BaseKHz = [3]uint32{87500, 76000, 76000}
var si4703TopKHz = [3]uint32{108000, 108000, 90000}
var si4703SpaceKHz = [3]uint32{200, 100, 50}

const si4703DeviceID uint16 = 0x1242

const (
	si4703DSMUTE  uint16 = 0x8000
	si4703DMUTE   uint16 = 0x4000
	si4703MONO    uint16 = 0x2000
	si4703RDSM    uint16 = 0x0800
	si4703SKMODE  uint16 = 0x0400
	si4703SEEKUP  uint16 = 0x0200
	si4703SEEK    uint16 = 0x0100
	si4703DISABLE uint16 = 0x0040
	si4703ENABLE  uint16 = 0x0001

	si4703TUNE uint16 = 0x8000

	si4703RDSIEN uint16 = 0x8000
	si4703STCIEN uint16 = 0x4000
	si4703RDS    uint16 = 0x1000
	si4703DE     uint16 = 0x0800
	si4703AGCD   uint16 = 0x0400

	si4703VOLEXT uint16 = 0x0100
	si4703AHIZEN uint16 = 0x4000

	si4703RDSR  uint16 = 0x8000
	si4703STC   uint16 = 0x4000
	si4703SFBL  uint16 = 0x2000
	si4703AFCRL uint16 = 0x1000
	si4703RDSS  uint16 = 0x0800
	si4703ST    uint16 = 0x0100
)

// Si4703Reset2Wire resets the chip into 2-wire (I²C) mode. Call it before creating the I²C bus.
//
// With sdio (datasheet method 1) SDIO is held low during the rising edge of RST; SEN must be
// high. Pass nil for sdio (method 2) when the board straps GPIO1 and GPIO3 high; only RST is
// pulsed. The caller releases SDIO afterwards.
func Si4703Reset2Wire(rst, sdio connection.OutputPin) error {
	if sdio != nil {
		if err := sdio.Set(false); err != nil {
			return err
		}
	}
	if err := rst.Set(false); err != nil {
		return err
	}
	time.Sleep(time.Millisecond)
	if err := rst.Set(true); err != nil {
		return err
	}
	time.Sleep(time.Millisecond)
	return nil
}

// Si4703Minimal is the Si4702/03 FM stereo radio tuner driver (Silicon Labs, 76-108 MHz) —
// minimal interface: tune, set the volume, mute, seek.
//
// One driver serves both parts: the Si4703 adds an RDS decoder. The chip has no register
// pointer: writes always start at register 0x02 and reads at 0x0A (wrapping from 0x0F to 0x00).
// The driver keeps a shadow of registers 0x02-0x07 and resends 0x02 upward on every change;
// register 0x07 is only written during the crystal start-up and in Standby.
//
// The chip must be reset into 2-wire mode (Si4703Reset2Wire) since power-on. The constructor runs
// the initialization sequence (about 0.3 s, 0.9 s with the crystal oscillator). The 3-wire
// interface is not SPI compatible and is not supported.
type Si4703Minimal struct {
	connection connection.Connection
	regs       [6]uint16
	band       uint8
	space      uint8
	xosc       bool
	standby    bool
	ahiz       bool
	rdsBefore  bool
	muteBefore bool
	freqMhz    float64
	device     uint8
	revision   uint8
	firmware   uint8

	mu       sync.Mutex
	callback func(status uint8)
	unsub    func()
	pollStop chan struct{}
}

// NewSi4703Minimal runs the initialization sequence and tunes to frequencyMhz.
//
// conn must be an I²C connection bound to address 0x10 (plain Read/Write). volume is 0 (mute)
// to 15. crystalOscillator is true if a 32.768 kHz crystal sits on RCLK and GPIO3.
func NewSi4703Minimal(conn connection.Connection, frequencyMhz float64, volume uint8, crystalOscillator bool) (*Si4703Minimal, error) {
	if volume > 15 {
		return nil, ErrSi4703Argument
	}
	d := &Si4703Minimal{
		connection: conn,
		band:       Si4703BandUSEurope,
		space:      Si4703Space100K,
		xosc:       crystalOscillator,
		freqMhz:    frequencyMhz,
	}
	if err := d.checkFrequency(frequencyMhz); err != nil {
		return nil, err
	}
	w, err := d.readWords(16)
	if err != nil {
		return nil, err
	}
	if w[6] != si4703DeviceID {
		return nil, fmt.Errorf("%w (read 0x%04X)", ErrSi4703NotFound, w[6])
	}
	copy(d.regs[:], w[8:14])
	if d.xosc {
		d.regs[5] = 0x8100
		if err := d.writeRegs(5); err != nil {
			return nil, err
		}
		time.Sleep(500 * time.Millisecond)
	}
	d.regs[0] = si4703DMUTE | si4703SKMODE | si4703ENABLE
	if err := d.writeRegs(0); err != nil {
		return nil, err
	}
	time.Sleep(110 * time.Millisecond)
	if w, err = d.readWords(16); err != nil {
		return nil, err
	}
	d.device = uint8((w[7] >> 6) & 0x0F)
	d.revision = uint8((w[7] >> 10) & 0x3F)
	d.firmware = uint8(w[7] & 0x3F)

	d.regs[2] = si4703DE
	d.regs[3] = (0x19 << 8) | (uint16(Si4703Space100K) << 4) | uint16(volume)
	d.regs[4] = (4 << 4) | 8
	if err := d.writeRegs(4); err != nil {
		return nil, err
	}
	if err := d.SetFrequency(frequencyMhz); err != nil {
		return nil, err
	}
	return d, nil
}

func (d *Si4703Minimal) writeRegs(last int) error {
	buf := make([]byte, (last+1)*2)
	for i := 0; i <= last; i++ {
		buf[i*2] = byte(d.regs[i] >> 8)
		buf[i*2+1] = byte(d.regs[i] & 0xFF)
	}
	return d.connection.Write(buf)
}

func (d *Si4703Minimal) readWords(count int) ([]uint16, error) {
	buf, err := d.connection.Read(count * 2)
	if err != nil {
		return nil, err
	}
	words := make([]uint16, count)
	for i := range words {
		words[i] = (uint16(buf[i*2]) << 8) | uint16(buf[i*2+1])
	}
	return words, nil
}

func (d *Si4703Minimal) checkActive() error {
	if d.standby {
		return ErrSi4703Standby
	}
	return nil
}

func (d *Si4703Minimal) checkFrequency(frequencyMhz float64) error {
	khz := int64(frequencyMhz*1000.0 + 0.5)
	if khz < int64(si4703BaseKHz[d.band]) || khz > int64(si4703TopKHz[d.band]) {
		return ErrSi4703Argument
	}
	return nil
}

func (d *Si4703Minimal) chanFor(frequencyMhz float64) uint16 {
	khz := int64(frequencyMhz*1000.0 + 0.5)
	spacing := int64(si4703SpaceKHz[d.space])
	return uint16((khz - int64(si4703BaseKHz[d.band]) + spacing/2) / spacing)
}

func (d *Si4703Minimal) chanToFreq(chan10 uint16) float64 {
	return (float64(si4703BaseKHz[d.band]) + float64(chan10)*float64(si4703SpaceKHz[d.space])) / 1000.0
}

func (d *Si4703Minimal) waitSTC(set bool, pollMs, timeoutMs int) ([]uint16, error) {
	elapsed := 0
	for {
		status, err := d.readWords(2)
		if err != nil {
			return nil, err
		}
		if (status[0]&si4703STC != 0) == set {
			return status, nil
		}
		if elapsed >= timeoutMs {
			return nil, ErrSi4703Timeout
		}
		time.Sleep(time.Duration(pollMs) * time.Millisecond)
		elapsed += pollMs
	}
}

// SetFrequency tunes to the nearest channel, blocking until the tune completes. It returns
// ErrSi4703Argument outside the band, ErrSi4703Standby in standby and ErrSi4703Timeout if STC
// never arrives.
func (d *Si4703Minimal) SetFrequency(frequencyMhz float64) error {
	if err := d.checkActive(); err != nil {
		return err
	}
	if err := d.checkFrequency(frequencyMhz); err != nil {
		return err
	}
	d.regs[1] = si4703TUNE | d.chanFor(frequencyMhz)
	if err := d.writeRegs(1); err != nil {
		return err
	}
	time.Sleep(60 * time.Millisecond)
	_, waitErr := d.waitSTC(true, 10, 500)
	d.regs[1] &^= si4703TUNE
	if err := d.writeRegs(1); err != nil {
		return err
	}
	if waitErr != nil {
		return waitErr
	}
	if _, err := d.waitSTC(false, 10, 100); err != nil {
		return err
	}
	d.freqMhz = frequencyMhz
	return nil
}

// Frequency reads the tuned frequency in MHz, from READCHAN.
func (d *Si4703Minimal) Frequency() (float64, error) {
	if err := d.checkActive(); err != nil {
		return 0, err
	}
	w, err := d.readWords(2)
	if err != nil {
		return 0, err
	}
	return d.chanToFreq(w[1] & 0x03FF), nil
}

// SetVolume sets the output volume, 0 (mute) to 15.
func (d *Si4703Minimal) SetVolume(level uint8) error {
	if level > 15 {
		return ErrSi4703Argument
	}
	d.regs[3] = (d.regs[3] &^ 0x000F) | uint16(level)
	return d.writeRegs(3)
}

// Mute mutes (true, DMUTE = 0) or unmutes (false) the audio output.
func (d *Si4703Minimal) Mute(enable bool) error {
	if enable {
		d.regs[0] &^= si4703DMUTE
	} else {
		d.regs[0] |= si4703DMUTE
	}
	return d.writeRegs(0)
}

// Seek seeks to the next station, blocking until the seek completes. It returns the new
// frequency in MHz, or nil if the seek hit the band limit (SF/BL set).
func (d *Si4703Minimal) Seek(up bool) (*float64, error) {
	if err := d.checkActive(); err != nil {
		return nil, err
	}
	if up {
		d.regs[0] |= si4703SEEKUP
	} else {
		d.regs[0] &^= si4703SEEKUP
	}
	d.regs[0] |= si4703SEEK
	if err := d.writeRegs(0); err != nil {
		return nil, err
	}
	channels := int((si4703TopKHz[d.band]-si4703BaseKHz[d.band])/si4703SpaceKHz[d.space]) + 1
	poll := 50
	if d.xosc {
		poll = 200
	}
	status, waitErr := d.waitSTC(true, poll, 60*channels+1000)
	d.regs[0] &^= si4703SEEK
	if err := d.writeRegs(0); err != nil {
		return nil, err
	}
	if waitErr != nil {
		return nil, waitErr
	}
	if _, err := d.waitSTC(false, 10, 100); err != nil {
		return nil, err
	}
	if status[0]&si4703SFBL != 0 {
		return nil, nil
	}
	f := d.chanToFreq(status[1] & 0x03FF)
	d.freqMhz = f
	return &f, nil
}

// Si4703Full is the Si4702/03 full driver — it embeds Si4703Minimal and adds band and seek
// configuration, RDS, status, standby and the GPIO2 interrupt.
type Si4703Full struct {
	*Si4703Minimal
}

// NewSi4703Full creates a Si4703Full; the arguments are those of NewSi4703Minimal.
func NewSi4703Full(conn connection.Connection, frequencyMhz float64, volume uint8, crystalOscillator bool) (*Si4703Full, error) {
	m, err := NewSi4703Minimal(conn, frequencyMhz, volume, crystalOscillator)
	if err != nil {
		return nil, err
	}
	return &Si4703Full{Si4703Minimal: m}, nil
}

// Configure selects band, channel spacing, de-emphasis (50 or 75 microseconds) and the seek limit
// behaviour (seekWrap), then re-tunes to the current frequency, limited to the new band.
func (f *Si4703Full) Configure(band, space, deEmphasisUs uint8, seekWrap bool) error {
	if band > 2 || space > 2 || (deEmphasisUs != 50 && deEmphasisUs != 75) {
		return ErrSi4703Argument
	}
	if err := f.checkActive(); err != nil {
		return err
	}
	f.band = band
	f.space = space
	if deEmphasisUs == 50 {
		f.regs[2] |= si4703DE
	} else {
		f.regs[2] &^= si4703DE
	}
	f.regs[3] = (f.regs[3] &^ 0x00F0) | (uint16(space) << 4) | (uint16(band) << 6)
	if seekWrap {
		f.regs[0] &^= si4703SKMODE
	} else {
		f.regs[0] |= si4703SKMODE
	}
	if err := f.writeRegs(3); err != nil {
		return err
	}
	base := float64(si4703BaseKHz[band]) / 1000.0
	top := float64(si4703TopKHz[band]) / 1000.0
	freq := f.freqMhz
	if freq < base {
		freq = base
	}
	if freq > top {
		freq = top
	}
	return f.SetFrequency(freq)
}

// ConfigureSeek sets the seek qualifiers: RSSI threshold 0-127, snr 0 (off) to 7, impulse 0 (off) to 15.
func (f *Si4703Full) ConfigureSeek(threshold, snr, impulse uint8) error {
	if threshold > 127 || snr > 7 || impulse > 15 {
		return ErrSi4703Argument
	}
	f.regs[3] = (f.regs[3] & 0x00FF) | (uint16(threshold) << 8)
	f.regs[4] = (f.regs[4] &^ 0x00FF) | (uint16(snr) << 4) | uint16(impulse)
	return f.writeRegs(4)
}

// SetMono forces mono output (true) or allows stereo (false).
func (f *Si4703Full) SetMono(enable bool) error {
	if enable {
		f.regs[0] |= si4703MONO
	} else {
		f.regs[0] &^= si4703MONO
	}
	return f.writeRegs(0)
}

// SetSoftmute configures soft mute: enable (DSMUTE = 0), rate 0 (fastest) to 3 and attenuation
// 0 = 16 dB, 1 = 14 dB, 2 = 12 dB, 3 = 10 dB.
func (f *Si4703Full) SetSoftmute(enable bool, rate, attenuation uint8) error {
	if rate > 3 || attenuation > 3 {
		return ErrSi4703Argument
	}
	if enable {
		f.regs[0] &^= si4703DSMUTE
	} else {
		f.regs[0] |= si4703DSMUTE
	}
	f.regs[4] = (f.regs[4] & 0x0FFF) | (uint16(rate) << 14) | (uint16(attenuation) << 12)
	return f.writeRegs(4)
}

// SetExtendedVolumeRange lowers the volume range by 30 dB (VOLEXT).
func (f *Si4703Full) SetExtendedVolumeRange(enable bool) error {
	if enable {
		f.regs[4] |= si4703VOLEXT
	} else {
		f.regs[4] &^= si4703VOLEXT
	}
	return f.writeRegs(4)
}

// SetStereoBlend sets the stereo/mono blend range (BLNDADJ), 0-3.
func (f *Si4703Full) SetStereoBlend(rng uint8) error {
	if rng > 3 {
		return ErrSi4703Argument
	}
	f.regs[2] = (f.regs[2] &^ 0x00C0) | (uint16(rng) << 6)
	return f.writeRegs(2)
}

// SetAGC enables (true, AGCD = 0) or disables the automatic gain control.
func (f *Si4703Full) SetAGC(enable bool) error {
	if enable {
		f.regs[2] &^= si4703AGCD
	} else {
		f.regs[2] |= si4703AGCD
	}
	return f.writeRegs(2)
}

// SetGPIO configures a general-purpose output: pin 1-3 and one of the Si4703GPIO* modes.
// Si4703GPIOFunction is invalid on pin 1; pin 3 is invalid with the crystal oscillator.
func (f *Si4703Full) SetGPIO(pin, mode uint8) error {
	if pin < 1 || pin > 3 || mode > 3 || (pin == 1 && mode == Si4703GPIOFunction) || (pin == 3 && f.xosc) {
		return ErrSi4703Argument
	}
	shift := [3]uint{0, 2, 4}[pin-1]
	f.regs[2] = (f.regs[2] &^ (3 << shift)) | (uint16(mode) << shift)
	return f.writeRegs(2)
}

func (f *Si4703Full) status() (uint16, error) {
	if err := f.checkActive(); err != nil {
		return 0, err
	}
	w, err := f.readWords(1)
	if err != nil {
		return 0, err
	}
	return w[0], nil
}

// SignalStrength reads the received signal strength in dBµV, 0-75.
func (f *Si4703Full) SignalStrength() (uint8, error) {
	s, err := f.status()
	return uint8(s & 0x00FF), err
}

// IsStereo reports whether the station is received in stereo.
func (f *Si4703Full) IsStereo() (bool, error) {
	s, err := f.status()
	return s&si4703ST != 0, err
}

// IsStation reports whether AFCRL is clear and RSSI is at least the seek threshold.
func (f *Si4703Full) IsStation() (bool, error) {
	s, err := f.status()
	if err != nil {
		return false, err
	}
	return s&si4703AFCRL == 0 && uint16(s&0xFF) >= f.regs[3]>>8, nil
}

// HasRDS reports whether the chip is a Si4703 (CHIPID.DEV).
func (f *Si4703Full) HasRDS() bool { return f.device == 9 }

// EnableRDS enables or disables the RDS decoder (RDS and verbose RDSM); ErrSi4703NoRDS on a Si4702.
func (f *Si4703Full) EnableRDS(enable bool) error {
	if !f.HasRDS() {
		return ErrSi4703NoRDS
	}
	if enable {
		f.regs[2] |= si4703RDS
		f.regs[0] |= si4703RDSM
	} else {
		f.regs[2] &^= si4703RDS
		f.regs[0] &^= si4703RDSM
	}
	return f.writeRegs(2)
}

// RDSSynchronized reports whether RDSS is set (verbose mode).
func (f *Si4703Full) RDSSynchronized() (bool, error) {
	s, err := f.status()
	return s&si4703RDSS != 0, err
}

// RDSReady reports whether a new RDS group is ready (RDSR).
func (f *Si4703Full) RDSReady() (bool, error) {
	s, err := f.status()
	return s&si4703RDSR != 0, err
}

// ReadRDSGroup reads the four RDS blocks [A, B, C, D] if a group is ready. It returns nil if none
// is ready or if a block's error level exceeds maxErrors (0-2).
func (f *Si4703Full) ReadRDSGroup(maxErrors uint8) (*[4]uint16, error) {
	if maxErrors > 2 {
		return nil, ErrSi4703Argument
	}
	if err := f.checkActive(); err != nil {
		return nil, err
	}
	w, err := f.readWords(6)
	if err != nil {
		return nil, err
	}
	if w[0]&si4703RDSR == 0 {
		return nil, nil
	}
	levels := [4]uint16{(w[0] >> 9) & 3, (w[1] >> 14) & 3, (w[1] >> 12) & 3, (w[1] >> 10) & 3}
	for _, l := range levels {
		if l > uint16(maxErrors) {
			return nil, nil
		}
	}
	return &[4]uint16{w[2], w[3], w[4], w[5]}, nil
}

func (f *Si4703Full) setAHIZ(enable bool) error {
	w, err := f.readWords(14)
	if err != nil {
		return err
	}
	reg7 := w[13] | si4703AHIZEN
	if !enable {
		reg7 = w[13] &^ si4703AHIZEN
	}
	words := append(append([]uint16{}, f.regs[:5]...), reg7)
	buf := make([]byte, 12)
	for i, v := range words {
		buf[i*2] = byte(v >> 8)
		buf[i*2+1] = byte(v & 0xFF)
	}
	if err := f.connection.Write(buf); err != nil {
		return err
	}
	f.ahiz = enable
	return nil
}

// Standby powers the chip down (enable) or up and re-tunes. With audioHighImpedance the audio
// outputs are held at VIO/2 while powered down. While in standby the tune, seek and status calls
// return ErrSi4703Standby.
func (f *Si4703Full) Standby(enable, audioHighImpedance bool) error {
	if enable {
		if f.standby {
			return nil
		}
		f.rdsBefore = f.regs[2]&si4703RDS != 0
		f.muteBefore = f.regs[0]&si4703DMUTE != 0
		f.regs[2] &^= si4703RDS
		if err := f.writeRegs(2); err != nil {
			return err
		}
		if audioHighImpedance {
			if err := f.setAHIZ(true); err != nil {
				return err
			}
		}
		f.regs[0] = (f.regs[0] &^ si4703DMUTE) | si4703ENABLE | si4703DISABLE
		if err := f.writeRegs(0); err != nil {
			return err
		}
		time.Sleep(2 * time.Millisecond)
		f.regs[0] &^= si4703ENABLE | si4703DISABLE
		f.standby = true
		return nil
	}
	if !f.standby {
		return nil
	}
	if f.ahiz {
		if err := f.setAHIZ(false); err != nil {
			return err
		}
	}
	if f.muteBefore {
		f.regs[0] |= si4703DMUTE
	}
	f.regs[0] |= si4703ENABLE
	f.regs[0] &^= si4703DISABLE
	if err := f.writeRegs(0); err != nil {
		return err
	}
	time.Sleep(110 * time.Millisecond)
	f.standby = false
	if f.rdsBefore {
		f.regs[2] |= si4703RDS
		if err := f.writeRegs(2); err != nil {
			return err
		}
	}
	return f.SetFrequency(f.freqMhz)
}

// PartInfo returns the device (1 = Si4702, 9 = Si4703), revision and firmware from CHIPID.
func (f *Si4703Full) PartInfo() (device, revision, firmware uint8) {
	return f.device, f.revision, f.firmware
}

// EnableInterrupt enables interrupt sources (Si4703Source* bits) on GPIO2.
func (f *Si4703Full) EnableInterrupt(source uint8) error {
	if source&Si4703SourceRDSReady != 0 {
		f.regs[2] |= si4703RDSIEN
	}
	if source&Si4703SourceSeekTuneComplete != 0 {
		f.regs[2] |= si4703STCIEN
	}
	f.regs[2] = (f.regs[2] &^ 0x000C) | (uint16(Si4703GPIOFunction) << 2)
	return f.writeRegs(2)
}

// DisableInterrupt disables interrupt sources; GPIO2 returns to high impedance when none remain.
func (f *Si4703Full) DisableInterrupt(source uint8) error {
	if source&Si4703SourceRDSReady != 0 {
		f.regs[2] &^= si4703RDSIEN
	}
	if source&Si4703SourceSeekTuneComplete != 0 {
		f.regs[2] &^= si4703STCIEN
	}
	if f.regs[2]&(si4703RDSIEN|si4703STCIEN) == 0 {
		f.regs[2] &^= 0x000C
	}
	return f.writeRegs(2)
}

// PollInterrupt returns the pending interrupt sources (Si4703Source* bits) from RDSR and STC.
func (f *Si4703Full) PollInterrupt() (uint8, error) {
	w, err := f.readWords(1)
	if err != nil {
		return 0, err
	}
	var s uint8
	if w[0]&si4703RDSR != 0 {
		s |= Si4703SourceRDSReady
	}
	if w[0]&si4703STC != 0 {
		s |= Si4703SourceSeekTuneComplete
	}
	return s, nil
}

// OnInterrupt subscribes to GPIO2 pulses: a falling edge on the connection's IntPin, or a 20 ms
// polling goroutine without one. Call EnableInterrupt first. The callback receives the source bits.
func (f *Si4703Full) OnInterrupt(callback func(status uint8)) {
	f.OffInterrupt()
	f.mu.Lock()
	defer f.mu.Unlock()
	f.callback = callback
	handler := func() {
		if status, err := f.PollInterrupt(); err == nil && status != 0 {
			callback(status)
		}
	}
	if pin := f.connection.IntPin(); pin != nil {
		f.unsub = pin.OnEdge(connection.Falling, handler)
		return
	}
	stop := make(chan struct{})
	f.pollStop = stop
	go func() {
		ticker := time.NewTicker(20 * time.Millisecond)
		defer ticker.Stop()
		for {
			select {
			case <-stop:
				return
			case <-ticker.C:
				handler()
			}
		}
	}()
}

// OffInterrupt unsubscribes from GPIO2.
func (f *Si4703Full) OffInterrupt() {
	f.mu.Lock()
	defer f.mu.Unlock()
	if f.unsub != nil {
		f.unsub()
		f.unsub = nil
	}
	if f.pollStop != nil {
		close(f.pollStop)
		f.pollStop = nil
	}
	f.callback = nil
}
