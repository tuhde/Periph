package comms

import (
	"errors"
	"github.com/tuhde/Periph/go/periph"
	"time"

	"github.com/tuhde/Periph/go/periph/connection"
)

// TEA5767Addr is the TEA5767's fixed 7-bit I²C address.
const TEA5767Addr uint8 = 0x60

// TEA5767 band limits for the search.
const (
	TEA5767BandUSEurope uint8 = 0 // 87.5-108 MHz
	TEA5767BandJapan    uint8 = 1 // 76-91 MHz
)

// TEA5767 clock sources.
const (
	TEA5767Clock32K uint8 = 0 // 32.768 kHz crystal
	TEA5767Clock13M uint8 = 1 // 13 MHz crystal
	TEA5767Clock6M5 uint8 = 2 // 6.5 MHz external clock on XTAL2
)

// TEA5767 de-emphasis time constants.
const (
	TEA5767DeEmphasis50us uint8 = 0 // Europe and most of the world
	TEA5767DeEmphasis75us uint8 = 1 // US
)

// TEA5767 search stop levels.
const (
	TEA5767SSLLow  uint8 = 1 // level ADC = 5
	TEA5767SSLMid  uint8 = 2 // level ADC = 7
	TEA5767SSLHigh uint8 = 3 // level ADC = 10
)

// ErrTEA5767InvalidArgument is returned (and nothing written) when a
// frequency, port or configuration constant is out of range.
var ErrTEA5767InvalidArgument = errors.New("tea5767: argument out of range")

// ErrTEA5767SeekTimeout is returned when a search does not finish within 10 s.
var ErrTEA5767SeekTimeout = periph.NewTimeoutError("tea5767: seek timeout")

// Write block bit masks (W1..W5 = index 0..4 of the shadow).
const (
	teaMUTE     uint8 = 0x80 // W1
	teaSM       uint8 = 0x40 // W1
	teaSUD      uint8 = 0x80 // W3
	teaSSLShift       = 5    // W3 bits 6:5
	teaSSLMask  uint8 = 0x60
	teaHLSI     uint8 = 0x10 // W3
	teaMS       uint8 = 0x08 // W3
	teaMR       uint8 = 0x04 // W3
	teaML       uint8 = 0x02 // W3
	teaSWP1     uint8 = 0x01 // W3
	teaSWP2     uint8 = 0x80 // W4
	teaSTBY     uint8 = 0x40 // W4
	teaBL       uint8 = 0x20 // W4
	teaXTAL     uint8 = 0x10 // W4
	teaSMUTE    uint8 = 0x08 // W4
	teaHCC      uint8 = 0x04 // W4
	teaSNC      uint8 = 0x02 // W4
	teaSI       uint8 = 0x01 // W4
	teaPLLREF   uint8 = 0x80 // W5
	teaDTC      uint8 = 0x40 // W5
)

// Read block bit masks.
const (
	teaRF     uint8 = 0x80 // R1
	teaBLF    uint8 = 0x40 // R1
	teaSTEREO uint8 = 0x80 // R3
)

const (
	teaFIFHz      int64 = 225000
	teaFreqMinMhz       = 76.0
	teaFreqMaxMhz       = 108.0
	// Datasheet Fig 3: PLL and level ADC are valid 10 ms after a write.
	teaSettle = 10 * time.Millisecond
	// RF poll after a preset tune: 18 x 5 ms (+ the 10 ms settle = 100 ms).
	teaTunePoll  = 5 * time.Millisecond
	teaTunePolls = 18
	// Search: poll every 10 ms, give up after 10 s.
	teaSeekPoll  = 10 * time.Millisecond
	teaSeekPolls = 1000
)

func teaFrefHz(clock uint8) int64 {
	if clock == TEA5767Clock32K {
		return 32768
	}
	return 50000
}

func teaFreqToPll(frequencyMhz float64, highSide bool, clock uint8) uint16 {
	// Quantize the input to 1 kHz first so float noise cannot move a rounding edge.
	fHz := int64(frequencyMhz*1000+0.5) * 1000
	fLo := fHz - teaFIFHz
	if highSide {
		fLo = fHz + teaFIFHz
	}
	fref := teaFrefHz(clock)
	// Round half up: floor((4*fLo + fref/2) / fref).
	n := (8*fLo + fref) / (2 * fref)
	if n < 0 {
		n = 0
	}
	if n > 0x3FFF {
		n = 0x3FFF
	}
	return uint16(n)
}

func teaPllToFreq(pll uint16, highSide bool, clock uint8) float64 {
	loX4 := int64(pll) * teaFrefHz(clock)
	fX4 := loX4 + 4*teaFIFHz
	if highSide {
		fX4 = loX4 - 4*teaFIFHz
	}
	// Round to the nearest 50 kHz.
	steps := (fX4 + 100000) / 200000
	return float64(steps) / 20
}

func teaPllOf(r []byte) uint16 {
	return uint16(r[0]&0x3F)<<8 | uint16(r[1])
}

func teaInRange(frequencyMhz float64) bool {
	return frequencyMhz >= teaFreqMinMhz && frequencyMhz <= teaFreqMaxMhz
}

// TEA5767Status is a decoded snapshot of all status fields from one 5-byte read.
type TEA5767Status struct {
	FrequencyMhz float64 // tuned frequency in MHz, rounded to 0.05 MHz
	Ready        bool    // RF: the last preset or search has completed
	BandLimit    bool    // BLF: a search ran into the band limit
	Stereo       bool    // STEREO: stereo reception
	SignalLevel  uint8   // level ADC, 0-15
	IFCounter    uint8   // raw IF counter, 0-127
}

// TEA5767Minimal is the TEA5767 single-chip FM stereo radio driver — minimal
// interface.
//
// Tunes to a station, mutes, and seeks the next station. No configuration
// required beyond the connection.
//
// The TEA5767 has no registers: every write sends five control bytes in
// fixed order and every read returns five status bytes. The driver keeps a
// 5-byte shadow of the control bytes and always writes all of them. Defaults
// match the common modules: 32.768 kHz crystal, high-side injection,
// US/Europe search band, 50 µs de-emphasis, soft mute, high cut control and
// stereo noise cancelling on.
//
// Fixed I²C address: 0x60.
type TEA5767Minimal struct {
	connection connection.Connection
	w          [5]byte
	clock      uint8
	highSide   bool
	muted      bool
	freq       float64
}

// NewTEA5767Minimal creates a new TEA5767Minimal, writes all five control
// bytes and waits for the initial tuning to settle.
//
// conn must be an I²C connection bound to address 0x60 (plain Read/Write).
// frequencyMhz is the initial frequency in MHz, 76.0-108.0; out of range
// returns ErrTEA5767InvalidArgument.
func NewTEA5767Minimal(conn connection.Connection, frequencyMhz float64) (*TEA5767Minimal, error) {
	if !teaInRange(frequencyMhz) {
		return nil, ErrTEA5767InvalidArgument
	}
	pll := teaFreqToPll(frequencyMhz, true, TEA5767Clock32K)
	d := &TEA5767Minimal{
		connection: conn,
		w: [5]byte{
			byte(pll>>8) & 0x3F,
			byte(pll & 0xFF),
			TEA5767SSLMid<<teaSSLShift | teaHLSI,
			teaXTAL | teaSMUTE | teaHCC | teaSNC,
			0x00,
		},
		clock:    TEA5767Clock32K,
		highSide: true,
		freq:     frequencyMhz,
	}
	if err := d.write(); err != nil {
		return nil, err
	}
	if err := d.waitTuned(); err != nil {
		return nil, err
	}
	return d, nil
}

func (d *TEA5767Minimal) write() error {
	if err := d.connection.Write(d.w[:]); err != nil {
		return err
	}
	time.Sleep(teaSettle)
	return nil
}

func (d *TEA5767Minimal) read() ([]byte, error) {
	return d.connection.Read(5)
}

func (d *TEA5767Minimal) setPll(pll uint16) {
	d.w[0] = d.w[0]&0xC0 | byte(pll>>8)&0x3F
	d.w[1] = byte(pll & 0xFF)
}

func (d *TEA5767Minimal) setBit(index int, mask uint8, enable bool) {
	if enable {
		d.w[index] |= mask
	} else {
		d.w[index] &^= mask
	}
}

func (d *TEA5767Minimal) waitTuned() error {
	if d.w[3]&teaSTBY != 0 {
		return nil
	}
	for i := 0; i < teaTunePolls; i++ {
		r, err := d.read()
		if err != nil {
			return err
		}
		if r[0]&teaRF != 0 {
			return nil
		}
		time.Sleep(teaTunePoll)
	}
	return nil
}

func (d *TEA5767Minimal) tune(frequencyMhz float64) error {
	d.setPll(teaFreqToPll(frequencyMhz, d.highSide, d.clock))
	d.freq = frequencyMhz
	if err := d.write(); err != nil {
		return err
	}
	return d.waitTuned()
}

// SetFrequency preset-tunes to frequencyMhz (76.0-108.0 MHz), blocking until
// the tuning has settled. Out of range returns ErrTEA5767InvalidArgument and
// writes nothing.
func (d *TEA5767Minimal) SetFrequency(frequencyMhz float64) error {
	if !teaInRange(frequencyMhz) {
		return ErrTEA5767InvalidArgument
	}
	return d.tune(frequencyMhz)
}

// Frequency reads the currently tuned frequency in MHz from the chip's PLL
// word, rounded to the nearest 0.05 MHz.
func (d *TEA5767Minimal) Frequency() (float64, error) {
	r, err := d.read()
	if err != nil {
		return 0, err
	}
	return teaPllToFreq(teaPllOf(r), d.highSide, d.clock), nil
}

// Mute mutes (true) or unmutes (false) both audio channels.
func (d *TEA5767Minimal) Mute(enable bool) error {
	d.muted = enable
	d.setBit(0, teaMUTE, enable)
	return d.write()
}

// Seek searches for the next station, blocking until the search ends. The
// audio is muted during the search. It returns a pointer to the found
// frequency in MHz, or nil at the band limit (the tuner is then re-tuned to
// the frequency it had before the seek). A search that does not finish
// within 10 s returns ErrTEA5767SeekTimeout.
func (d *TEA5767Minimal) Seek(up bool) (*float64, error) {
	f0 := d.freq
	start := f0 - 0.1
	if up {
		start = f0 + 0.1
	}
	d.setPll(teaFreqToPll(start, d.highSide, d.clock))
	d.w[0] |= teaSM | teaMUTE
	d.setBit(2, teaSUD, up)
	if err := d.write(); err != nil {
		return nil, err
	}
	var r []byte
	for i := 0; i < teaSeekPolls; i++ {
		s, err := d.read()
		if err != nil {
			return nil, err
		}
		if s[0]&teaRF != 0 {
			r = s
			break
		}
		time.Sleep(teaSeekPoll)
	}
	d.w[0] &^= teaSM
	d.setBit(0, teaMUTE, d.muted)
	if r == nil {
		if err := d.tune(f0); err != nil {
			return nil, err
		}
		return nil, ErrTEA5767SeekTimeout
	}
	pll := teaPllOf(r)
	d.setPll(pll)
	if err := d.write(); err != nil {
		return nil, err
	}
	if r[0]&teaBLF != 0 {
		return nil, d.tune(f0)
	}
	if err := d.waitTuned(); err != nil {
		return nil, err
	}
	d.freq = teaPllToFreq(pll, d.highSide, d.clock)
	f := d.freq
	return &f, nil
}

// TEA5767Full extends TEA5767Minimal with band, clock, injection and
// audio-processing configuration, standby, the software ports, and status
// readout.
type TEA5767Full struct {
	*TEA5767Minimal
}

// NewTEA5767Full creates a new TEA5767Full. Same arguments as NewTEA5767Minimal.
func NewTEA5767Full(conn connection.Connection, frequencyMhz float64) (*TEA5767Full, error) {
	m, err := NewTEA5767Minimal(conn, frequencyMhz)
	if err != nil {
		return nil, err
	}
	return &TEA5767Full{TEA5767Minimal: m}, nil
}

// Configure changes tuner-level settings and re-tunes to the current
// frequency; the PLL word is recomputed because clock and injection side
// change its meaning.
//
// band is TEA5767BandUSEurope or TEA5767BandJapan (bounds the search only);
// clock is TEA5767Clock32K, TEA5767Clock13M or TEA5767Clock6M5;
// highSideInjection selects high-side (true) or low-side LO injection;
// deEmphasis is TEA5767DeEmphasis50us or TEA5767DeEmphasis75us;
// searchStopLevel is TEA5767SSLLow, TEA5767SSLMid or TEA5767SSLHigh.
// Out-of-range constants return ErrTEA5767InvalidArgument and change nothing.
func (d *TEA5767Full) Configure(band, clock uint8, highSideInjection bool, deEmphasis, searchStopLevel uint8) error {
	if band > TEA5767BandJapan || clock > TEA5767Clock6M5 || deEmphasis > TEA5767DeEmphasis75us ||
		searchStopLevel < TEA5767SSLLow || searchStopLevel > TEA5767SSLHigh {
		return ErrTEA5767InvalidArgument
	}
	d.clock = clock
	d.highSide = highSideInjection
	d.setBit(3, teaBL, band == TEA5767BandJapan)
	d.setBit(3, teaXTAL, clock == TEA5767Clock32K)
	d.setBit(4, teaPLLREF, clock == TEA5767Clock6M5)
	d.setBit(2, teaHLSI, highSideInjection)
	d.setBit(4, teaDTC, deEmphasis == TEA5767DeEmphasis75us)
	d.w[2] = d.w[2]&^teaSSLMask | searchStopLevel<<teaSSLShift
	return d.tune(d.freq)
}

func (d *TEA5767Full) setAndWrite(index int, mask uint8, enable bool) error {
	d.setBit(index, mask, enable)
	return d.write()
}

// SetMono forces mono (true) or allows stereo (false).
func (d *TEA5767Full) SetMono(enable bool) error { return d.setAndWrite(2, teaMS, enable) }

// SetChannelMute mutes the left and/or right channel; a muted channel forces mono.
func (d *TEA5767Full) SetChannelMute(left, right bool) error {
	d.setBit(2, teaML, left)
	d.setBit(2, teaMR, right)
	return d.write()
}

// SetSoftMute enables or disables soft mute (attenuation at low RF level).
func (d *TEA5767Full) SetSoftMute(enable bool) error { return d.setAndWrite(3, teaSMUTE, enable) }

// SetHighCutControl enables or disables high cut control (signal-dependent audio bandwidth).
func (d *TEA5767Full) SetHighCutControl(enable bool) error { return d.setAndWrite(3, teaHCC, enable) }

// SetStereoNoiseCancel enables or disables stereo noise cancelling (signal-dependent blend).
func (d *TEA5767Full) SetStereoNoiseCancel(enable bool) error {
	return d.setAndWrite(3, teaSNC, enable)
}

// Standby enters (true) or leaves (false) standby. Leaving standby blocks
// until the tuning has settled.
func (d *TEA5767Full) Standby(enable bool) error {
	if err := d.setAndWrite(3, teaSTBY, enable); err != nil {
		return err
	}
	if !enable {
		return d.waitTuned()
	}
	return nil
}

// SetPort drives software port 1 (SWPORT1) or 2 (SWPORT2); high = true
// releases the open-collector pin, false pulls it LOW. Any other port
// returns ErrTEA5767InvalidArgument and writes nothing.
func (d *TEA5767Full) SetPort(port uint8, high bool) error {
	switch port {
	case 1:
		return d.setAndWrite(2, teaSWP1, high)
	case 2:
		return d.setAndWrite(3, teaSWP2, high)
	}
	return ErrTEA5767InvalidArgument
}

// SetSearchIndicator routes the ready flag to pin SWPORT1 (true) instead of
// software port 1.
func (d *TEA5767Full) SetSearchIndicator(enable bool) error { return d.setAndWrite(3, teaSI, enable) }

// IsReady reports the ready flag: true once the last preset or search has completed.
func (d *TEA5767Full) IsReady() (bool, error) {
	r, err := d.read()
	if err != nil {
		return false, err
	}
	return r[0]&teaRF != 0, nil
}

// BandLimitReached reports the band limit flag: true if a search ran into the band limit.
func (d *TEA5767Full) BandLimitReached() (bool, error) {
	r, err := d.read()
	if err != nil {
		return false, err
	}
	return r[0]&teaBLF != 0, nil
}

// IsStereo reports whether the station is received in stereo.
func (d *TEA5767Full) IsStereo() (bool, error) {
	r, err := d.read()
	if err != nil {
		return false, err
	}
	return r[2]&teaSTEREO != 0, nil
}

// SignalLevel reads the level ADC, 0-15 (about 3 dB per step, no absolute scale).
func (d *TEA5767Full) SignalLevel() (uint8, error) {
	r, err := d.read()
	if err != nil {
		return 0, err
	}
	return r[3] >> 4, nil
}

// IFCounter reads the raw IF counter, 0-127; about 0x37 (225 kHz) when on tune.
func (d *TEA5767Full) IFCounter() (uint8, error) {
	r, err := d.read()
	if err != nil {
		return 0, err
	}
	return r[2] & 0x7F, nil
}

// ReadStatus reads and decodes all status fields from one 5-byte read.
func (d *TEA5767Full) ReadStatus() (TEA5767Status, error) {
	r, err := d.read()
	if err != nil {
		return TEA5767Status{}, err
	}
	return TEA5767Status{
		FrequencyMhz: teaPllToFreq(teaPllOf(r), d.highSide, d.clock),
		Ready:        r[0]&teaRF != 0,
		BandLimit:    r[0]&teaBLF != 0,
		Stereo:       r[2]&teaSTEREO != 0,
		SignalLevel:  r[3] >> 4,
		IFCounter:    r[2] & 0x7F,
	}, nil
}
