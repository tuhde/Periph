// SGP40 MOx VOC sensor (Sensirion) — raw signal and VOC Index.
//
// The SGP40 speaks a command protocol on I²C (fixed address 0x59): a 16-bit command is written
// MSB first, optionally followed by parameter words each with a CRC-8 (polynomial 0x31, init
// 0xFF); commands themselves carry no CRC. The response is read in a separate transaction
// after the measurement duration as 16-bit words, each followed by a CRC-8. There is no
// register file, so the driver uses a plain Connection.
//
// The VOC Index (1–500, 100 = typical) is computed by the Gas Index Algorithm, ported from
// Sensirion's open-source reference implementation
// (https://github.com/Sensirion/gas-index-algorithm, version 3.2.0):
//
//	Copyright (c) 2022, Sensirion AG. All rights reserved.
//	BSD 3-Clause License — redistribution and use in source and binary forms, with or without
//	modification, are permitted provided that the copyright notice, the list of conditions and
//	the disclaimer of the BSD 3-Clause License are retained; the name of Sensirion AG may not
//	be used to endorse derived products without permission.
//
// The algorithm assumes one sample per second; the caller owns that cadence.

package gas

import (
	"encoding/binary"
	"errors"
	"fmt"
	"math"
	"sync"
	"time"

	"github.com/tuhde/Periph/go/periph/connection"
)

const (
	sgp40CmdMeasureRaw    uint16 = 0x260F
	sgp40CmdSelfTest      uint16 = 0x280E
	sgp40CmdHeaterOff     uint16 = 0x3615
	sgp40CmdGetSerial     uint16 = 0x3682
	sgp40GeneralCallReset byte   = 0x06
	sgp40SelfTestPassed   byte   = 0xD4
	sgp40DefaultRHTicks   uint16 = 0x8000
	sgp40DefaultTempTicks uint16 = 0x6666
	sgp40MeasureTime             = 30 * time.Millisecond
	sgp40SelfTestTime            = 320 * time.Millisecond
	sgp40ShortTime               = time.Millisecond
	sgp40ResetTime               = time.Millisecond
)

// SGP40Address is the fixed 7-bit I²C address.
const SGP40Address uint8 = 0x59

var (
	// ErrSGP40CRC is returned when the CRC-8 of a response word is wrong.
	ErrSGP40CRC = errors.New("sgp40: CRC error")
	// ErrSGP40Argument is returned for an argument out of range or a missing connection.
	ErrSGP40Argument = errors.New("sgp40: invalid argument")
)

// SGP40Measurement holds one VOC measurement.
type SGP40Measurement struct {
	VOCRaw   uint16 // SRAW_VOC ticks (0–65535)
	VOCIndex int    // VOC Index: 0 during the initial blackout, otherwise 1–500
}

// SGP40CRC8 is the Sensirion CRC-8 (polynomial 0x31, init 0xFF; CRC(0xBEEF) = 0x92).
func SGP40CRC8(data []byte) byte {
	crc := byte(0xFF)
	for _, b := range data {
		crc ^= b
		for i := 0; i < 8; i++ {
			if crc&0x80 != 0 {
				crc = crc<<1 ^ 0x31
			} else {
				crc <<= 1
			}
		}
	}
	return crc
}

// Gas Index Algorithm constants (VOC variant, default tuning).
const (
	giaInitialBlackout        = 45.0
	giaIndexGain              = 230.0
	giaSrawStdInitial         = 50.0
	giaSrawStdBonus           = 220.0
	giaTauInitialMean         = 20.0
	giaInitDurationMean       = 3600.0 * 0.75
	giaInitTransitionMean     = 0.01
	giaTauInitialVariance     = 2500.0
	giaInitDurationVariance   = 3600.0 * 1.45
	giaInitTransitionVariance = 0.01
	giaGatingThreshold        = 340.0
	giaGatingThresholdInit    = 510.0
	giaGatingThresholdTrans   = 0.09
	giaGatingMaxDurationMin   = 60.0 * 3.0
	giaGatingMaxRatio         = 0.3
	giaSigmoidL               = 500.0
	giaSigmoidK               = -0.0065
	giaSigmoidX0              = 213.0
	giaIndexOffset            = 100.0
	giaLPTauFast              = 20.0
	giaLPTauSlow              = 500.0
	giaLPAlpha                = -0.2
	giaSrawMinimum            = 20000
	giaTauMeanHours           = 12.0
	giaTauVarianceHours       = 12.0
	giaGammaScaling           = 64.0
	giaAdditionalGammaMean    = 8.0
	giaFix16Max               = 32767.0
)

func gaSigmoid(k, x0, sample float64) float64 {
	x := k * (sample - x0)
	if x < -50 {
		return 1
	}
	if x > 50 {
		return 0
	}
	return 1 / (1 + math.Exp(x))
}

// GasIndexAlgorithm is Sensirion's Gas Index Algorithm (VOC variant, default tuning): index 100
// is the typical indoor level, the learning time is 12 h and the first 46 samples (initial
// blackout) return 0. Port of the reference implementation (BSD 3-Clause, Copyright (c) 2022
// Sensirion AG). Feed one sample per second to Process.
type GasIndexAlgorithm struct {
	interval, uptime, sraw, gasIndex            float64
	initialized                                 bool
	mean, srawOffset, std                       float64
	gammaMean, gammaVariance                    float64
	gammaInitialMean, gammaInitialVariance      float64
	gMean, gVariance                            float64
	uptimeGamma, uptimeGating, gatingDurationMn float64
	moxStd, moxMean                             float64
	a1, a2, x1, x2, x3                          float64
	lpInitialized                               bool
}

// NewGasIndexAlgorithm returns an initialised algorithm instance.
func NewGasIndexAlgorithm() *GasIndexAlgorithm {
	g := &GasIndexAlgorithm{}
	g.Reset()
	return g
}

// Reset re-initialises all algorithm state (drops the learned baseline; the blackout restarts).
func (g *GasIndexAlgorithm) Reset() {
	*g = GasIndexAlgorithm{}
	g.interval = 1
	g.std = giaSrawStdInitial
	h := g.interval / 3600
	g.gammaMean = (giaAdditionalGammaMean * giaGammaScaling * h) / (giaTauMeanHours + h)
	g.gammaVariance = (giaGammaScaling * h) / (giaTauVarianceHours + h)
	g.gammaInitialMean = (giaAdditionalGammaMean * giaGammaScaling * g.interval) / (giaTauInitialMean + g.interval)
	g.gammaInitialVariance = (giaGammaScaling * g.interval) / (giaTauInitialVariance + g.interval)
	g.moxStd = g.std
	g.moxMean = g.mean + g.srawOffset
	g.a1 = g.interval / (giaLPTauFast + g.interval)
	g.a2 = g.interval / (giaLPTauSlow + g.interval)
}

func (g *GasIndexAlgorithm) calculateGamma() {
	limit := giaFix16Max - g.interval
	if g.uptimeGamma < limit {
		g.uptimeGamma += g.interval
	}
	if g.uptimeGating < limit {
		g.uptimeGating += g.interval
	}
	sigmoidGammaMean := gaSigmoid(giaInitTransitionMean, giaInitDurationMean, g.uptimeGamma)
	gammaMean := g.gammaMean + (g.gammaInitialMean-g.gammaMean)*sigmoidGammaMean
	gatingThresholdMean := giaGatingThreshold + (giaGatingThresholdInit-giaGatingThreshold)*
		gaSigmoid(giaInitTransitionMean, giaInitDurationMean, g.uptimeGating)
	sigmoidGatingMean := gaSigmoid(giaGatingThresholdTrans, gatingThresholdMean, g.gasIndex)
	g.gMean = sigmoidGatingMean * gammaMean
	sigmoidGammaVariance := gaSigmoid(giaInitTransitionVariance, giaInitDurationVariance, g.uptimeGamma)
	gammaVariance := g.gammaVariance + (g.gammaInitialVariance-g.gammaVariance)*(sigmoidGammaVariance-sigmoidGammaMean)
	gatingThresholdVariance := giaGatingThreshold + (giaGatingThresholdInit-giaGatingThreshold)*
		gaSigmoid(giaInitTransitionVariance, giaInitDurationVariance, g.uptimeGating)
	sigmoidGatingVariance := gaSigmoid(giaGatingThresholdTrans, gatingThresholdVariance, g.gasIndex)
	g.gVariance = sigmoidGatingVariance * gammaVariance
	g.gatingDurationMn += (g.interval / 60) * ((1-sigmoidGatingMean)*(1+giaGatingMaxRatio) - giaGatingMaxRatio)
	if g.gatingDurationMn < 0 {
		g.gatingDurationMn = 0
	}
	if g.gatingDurationMn > giaGatingMaxDurationMin {
		g.uptimeGating = 0
	}
}

func (g *GasIndexAlgorithm) estimatorProcess(sraw float64) {
	if !g.initialized {
		g.initialized = true
		g.srawOffset = sraw
		g.mean = 0
		return
	}
	if g.mean >= 100 || g.mean <= -100 {
		g.srawOffset += g.mean
		g.mean = 0
	}
	sraw -= g.srawOffset
	g.calculateGamma()
	delta := (sraw - g.mean) / giaGammaScaling
	var c float64
	if delta < 0 {
		c = g.std - delta
	} else {
		c = g.std + delta
	}
	scaling := 1.0
	if c > 1440 {
		scaling = (c / 1440) * (c / 1440)
	}
	g.std = math.Sqrt(scaling*(giaGammaScaling-g.gVariance)) *
		math.Sqrt(g.std*(g.std/(giaGammaScaling*scaling))+(g.gVariance*delta/scaling)*delta)
	g.mean += (g.gMean * delta) / giaAdditionalGammaMean
}

func gaSigmoidScaled(sample float64) float64 {
	x := giaSigmoidK * (sample - giaSigmoidX0)
	if x < -50 {
		return giaSigmoidL
	}
	if x > 50 {
		return 0
	}
	if sample >= 0 {
		// the VOC offset default (100) is not 1, so shift = (L - 5 * offset) / 4 = 0
		shift := (giaSigmoidL - 5*giaIndexOffset) / 4
		return (giaSigmoidL+shift)/(1+math.Exp(x)) - shift
	}
	return giaSigmoidL / (1 + math.Exp(x))
}

func (g *GasIndexAlgorithm) lowpass(sample float64) float64 {
	if !g.lpInitialized {
		g.x1, g.x2, g.x3 = sample, sample, sample
		g.lpInitialized = true
	}
	g.x1 = (1-g.a1)*g.x1 + g.a1*sample
	g.x2 = (1-g.a2)*g.x2 + g.a2*sample
	delta := math.Abs(g.x1 - g.x2)
	tau := (giaLPTauSlow-giaLPTauFast)*math.Exp(giaLPAlpha*delta) + giaLPTauFast
	a3 := g.interval / (g.interval + tau)
	g.x3 = (1-a3)*g.x3 + a3*sample
	return g.x3
}

// Process feeds one raw sample (one per second) and returns the VOC Index: 0 during the
// initial blackout (first 46 samples), otherwise 1–500.
func (g *GasIndexAlgorithm) Process(sraw int) int {
	if g.uptime <= giaInitialBlackout {
		g.uptime += g.interval
	} else {
		if sraw > 0 && sraw < 65000 {
			if sraw < giaSrawMinimum+1 {
				sraw = giaSrawMinimum + 1
			} else if sraw > giaSrawMinimum+32767 {
				sraw = giaSrawMinimum + 32767
			}
			g.sraw = float64(sraw - giaSrawMinimum)
		}
		model := ((g.sraw - g.moxMean) / (-1 * (g.moxStd + giaSrawStdBonus))) * giaIndexGain
		g.gasIndex = gaSigmoidScaled(model)
		g.gasIndex = g.lowpass(g.gasIndex)
		if g.gasIndex < 0.5 {
			g.gasIndex = 0.5
		}
		if g.sraw > 0 {
			g.estimatorProcess(g.sraw)
			g.moxStd = g.std
			g.moxMean = g.mean + g.srawOffset
		}
	}
	return int(g.gasIndex + 0.5)
}

// sgp40Ticks converts relative humidity (%RH, clamped to 0–100) and temperature (°C, clamped
// to -45–130) to the two 16-bit tick words.
func sgp40Ticks(humidityRH, temperatureC float64) (uint16, uint16) {
	rh := math.Min(math.Max(humidityRH, 0), 100)
	t := math.Min(math.Max(temperatureC, -45), 130)
	return uint16(math.Floor(rh*65535/100 + 0.5)), uint16(math.Floor((t+45)*65535/175 + 0.5))
}

// SGP40Minimal reads the raw VOC signal and the VOC Index. Defaults: compensation 50 %RH /
// 25 °C, Gas Index Algorithm with default tuning. All methods are safe for concurrent use.
type SGP40Minimal struct {
	conn connection.Connection
	mu   sync.Mutex
	alg  *GasIndexAlgorithm

	rhTicks uint16
	tTicks  uint16

	sleep func(time.Duration)
}

// NewSGP40Minimal creates the driver for a plain I²C Connection bound to 0x59 (no bus access).
func NewSGP40Minimal(conn connection.Connection) (*SGP40Minimal, error) {
	if conn == nil {
		return nil, ErrSGP40Argument
	}
	return &SGP40Minimal{conn: conn, alg: NewGasIndexAlgorithm(), rhTicks: sgp40DefaultRHTicks,
		tTicks: sgp40DefaultTempTicks, sleep: time.Sleep}, nil
}

func (d *SGP40Minimal) command(cmd uint16, words ...uint16) error {
	b := []byte{byte(cmd >> 8), byte(cmd)}
	for _, w := range words {
		p := []byte{byte(w >> 8), byte(w)}
		b = append(b, p[0], p[1], SGP40CRC8(p))
	}
	return d.conn.Write(b)
}

func (d *SGP40Minimal) readWords(cmd uint16, n int, wait time.Duration, params ...uint16) ([]uint16, error) {
	if err := d.command(cmd, params...); err != nil {
		return nil, err
	}
	d.sleep(wait)
	b, err := d.conn.Read(3 * n)
	if err != nil {
		return nil, err
	}
	if len(b) != 3*n {
		return nil, fmt.Errorf("sgp40: short read (%d of %d bytes)", len(b), 3*n)
	}
	words := make([]uint16, n)
	for i := range words {
		if SGP40CRC8(b[3*i:3*i+2]) != b[3*i+2] {
			return nil, ErrSGP40CRC
		}
		words[i] = binary.BigEndian.Uint16(b[3*i:])
	}
	return words, nil
}

func (d *SGP40Minimal) measureRaw(rh, t uint16) (uint16, error) {
	w, err := d.readWords(sgp40CmdMeasureRaw, 1, sgp40MeasureTime, rh, t)
	if err != nil {
		return 0, err
	}
	return w[0], nil
}

// Init reads the serial number (presence check); no measurement is started (the hotplate
// starts with the first Read).
func (d *SGP40Minimal) Init() error {
	d.mu.Lock()
	defer d.mu.Unlock()
	_, err := d.readWords(sgp40CmdGetSerial, 3, sgp40ShortTime)
	return err
}

// Read measures the VOC signal (0x260F with the stored compensation, 30 ms) and returns the
// raw ticks and the VOC Index. Call once per second; the first 46 samples (initial blackout)
// report a VOC Index of 0. On an error the algorithm is not advanced.
func (d *SGP40Minimal) Read() (SGP40Measurement, error) {
	d.mu.Lock()
	defer d.mu.Unlock()
	raw, err := d.measureRaw(d.rhTicks, d.tTicks)
	if err != nil {
		return SGP40Measurement{}, err
	}
	return SGP40Measurement{VOCRaw: raw, VOCIndex: d.alg.Process(int(raw))}, nil
}

// SGP40Full extends SGP40Minimal with raw and index reads that take live humidity/temperature,
// algorithm reset, stored compensation, the self-test, heater off, the serial number, the
// general-call soft reset and raw command access.
type SGP40Full struct {
	*SGP40Minimal
}

// NewSGP40Full creates the driver for a plain I²C Connection bound to 0x59 (no bus access).
func NewSGP40Full(conn connection.Connection) (*SGP40Full, error) {
	m, err := NewSGP40Minimal(conn)
	if err != nil {
		return nil, err
	}
	return &SGP40Full{m}, nil
}

// ReadRaw reads one SRAW_VOC signal (0x260F, 30 ms) with the stored compensation (default
// 50 %RH / 25 °C). The Gas Index Algorithm is not advanced.
func (d *SGP40Full) ReadRaw() (uint16, error) {
	d.mu.Lock()
	defer d.mu.Unlock()
	return d.measureRaw(d.rhTicks, d.tTicks)
}

// ReadRawCompensated reads one SRAW_VOC signal with live humidity (%RH, 0–100) and
// temperature (°C, -45–130) for this measurement only. The algorithm is not advanced.
func (d *SGP40Full) ReadRawCompensated(humidityRH, temperatureC float64) (uint16, error) {
	rh, t := sgp40Ticks(humidityRH, temperatureC)
	d.mu.Lock()
	defer d.mu.Unlock()
	return d.measureRaw(rh, t)
}

// ReadVOCIndex reads one raw sample with the stored compensation and returns the VOC Index
// (advances the algorithm once): 0 during the initial blackout, otherwise 1–500.
func (d *SGP40Full) ReadVOCIndex() (int, error) {
	m, err := d.Read()
	return m.VOCIndex, err
}

// ReadVOCIndexCompensated is ReadVOCIndex with live humidity (%RH) and temperature (°C) for
// this measurement only.
func (d *SGP40Full) ReadVOCIndexCompensated(humidityRH, temperatureC float64) (int, error) {
	raw, err := d.ReadRawCompensated(humidityRH, temperatureC)
	if err != nil {
		return 0, err
	}
	d.mu.Lock()
	defer d.mu.Unlock()
	return d.alg.Process(int(raw)), nil
}

// ResetAlgorithm re-initialises the Gas Index Algorithm (drops the learned baseline; the
// blackout restarts).
func (d *SGP40Full) ResetAlgorithm() {
	d.mu.Lock()
	defer d.mu.Unlock()
	d.alg.Reset()
}

// SetCompensation stores the humidity (%RH) and temperature (°C) used by later Read, ReadRaw
// and ReadVOCIndex calls.
func (d *SGP40Full) SetCompensation(humidityRH, temperatureC float64) {
	rh, t := sgp40Ticks(humidityRH, temperatureC)
	d.mu.Lock()
	defer d.mu.Unlock()
	d.rhTicks, d.tTicks = rh, t
}

// ClearCompensation restores the default compensation (50 %RH, 25 °C).
func (d *SGP40Full) ClearCompensation() {
	d.mu.Lock()
	defer d.mu.Unlock()
	d.rhTicks, d.tTicks = sgp40DefaultRHTicks, sgp40DefaultTempTicks
}

// SelfTest runs the hotplate/MOX self-test (0x280E, 320 ms); true when the result byte is
// 0xD4 (all tests passed).
func (d *SGP40Full) SelfTest() (bool, error) {
	d.mu.Lock()
	defer d.mu.Unlock()
	w, err := d.readWords(sgp40CmdSelfTest, 1, sgp40SelfTestTime)
	if err != nil {
		return false, err
	}
	return byte(w[0]>>8) == sgp40SelfTestPassed, nil
}

// HeaterOff turns the hotplate off (0x3615); the next measurement restarts it (allow warm-up).
func (d *SGP40Full) HeaterOff() error {
	d.mu.Lock()
	defer d.mu.Unlock()
	if err := d.command(sgp40CmdHeaterOff); err != nil {
		return err
	}
	d.sleep(sgp40ShortTime)
	return nil
}

// SerialNumber reads the 48-bit serial number (0x3682): word0 << 32 | word1 << 16 | word2.
func (d *SGP40Full) SerialNumber() (uint64, error) {
	d.mu.Lock()
	defer d.mu.Unlock()
	w, err := d.readWords(sgp40CmdGetSerial, 3, sgp40ShortTime)
	if err != nil {
		return 0, err
	}
	return uint64(w[0])<<32 | uint64(w[1])<<16 | uint64(w[2]), nil
}

// SoftReset sends the general-call soft reset (0x06 to address 0x00) over generalCall, a plain
// Connection bound to I²C address 0x00, waits 1 ms and clears the algorithm state. The reset
// reaches every device on the bus that supports the general call — use a dedicated bus.
func (d *SGP40Full) SoftReset(generalCall connection.Connection) error {
	if generalCall == nil {
		return ErrSGP40Argument
	}
	d.mu.Lock()
	defer d.mu.Unlock()
	if err := generalCall.Write([]byte{sgp40GeneralCallReset}); err != nil {
		return err
	}
	d.sleep(sgp40ResetTime)
	d.alg.Reset()
	return nil
}

// ReadWord is a raw read: write a 16-bit command, wait 30 ms and read one CRC-checked word.
func (d *SGP40Full) ReadWord(command uint16) (uint16, error) {
	d.mu.Lock()
	defer d.mu.Unlock()
	w, err := d.readWords(command, 1, sgp40MeasureTime)
	if err != nil {
		return 0, err
	}
	return w[0], nil
}

// WriteCommand is a raw write: a 16-bit command followed by data (MSB-first parameter words
// without CRCs, even length); the driver appends a CRC to every word and waits 1 ms.
func (d *SGP40Full) WriteCommand(command uint16, data []byte) error {
	if len(data)%2 != 0 {
		return ErrSGP40Argument
	}
	words := make([]uint16, len(data)/2)
	for i := range words {
		words[i] = binary.BigEndian.Uint16(data[2*i:])
	}
	d.mu.Lock()
	defer d.mu.Unlock()
	if err := d.command(command, words...); err != nil {
		return err
	}
	d.sleep(sgp40ShortTime)
	return nil
}
