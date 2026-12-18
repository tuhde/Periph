package comms

import (
	"errors"
	"fmt"
	"github.com/tuhde/Periph/go/periph"
	"math"
	"sync"
	"time"

	"github.com/tuhde/Periph/go/periph/connection"
)

// SX1272 / SX1273 register addresses (LoRa mode). The register map differs from the SX1276
// (RFM9x): bandwidth is in RegModemConfig1[7:6], there is no RegModemConfig3 and RegPaDac is
// at 0x5A.
const (
	sx1272RegFifo          = 0x00
	sx1272RegOpMode        = 0x01
	sx1272RegFrfMsb        = 0x06
	sx1272RegFrfMid        = 0x07
	sx1272RegFrfLsb        = 0x08
	sx1272RegPaConfig      = 0x09
	sx1272RegOcp           = 0x0B
	sx1272RegLna           = 0x0C
	sx1272RegFifoAddrPtr   = 0x0D
	sx1272RegFifoTxBase    = 0x0E
	sx1272RegFifoRxBase    = 0x0F
	sx1272RegFifoRxCurrent = 0x10
	sx1272RegIrqFlagsMask  = 0x11
	sx1272RegIrqFlags      = 0x12
	sx1272RegRxNbBytes     = 0x13
	sx1272RegPktSnr        = 0x19
	sx1272RegPktRssi       = 0x1A
	sx1272RegRssi          = 0x1B
	sx1272RegModemConfig1  = 0x1D
	sx1272RegModemConfig2  = 0x1E
	sx1272RegSymbTimeout   = 0x1F
	sx1272RegPreambleMsb   = 0x20
	sx1272RegPreambleLsb   = 0x21
	sx1272RegPayloadLength = 0x22
	sx1272RegMaxPayloadLen = 0x23
	sx1272RegHopPeriod     = 0x24
	sx1272RegDetectOptim   = 0x31
	sx1272RegInvertIQ      = 0x33
	sx1272RegDetectThresh  = 0x37
	sx1272RegSyncWord      = 0x39
	sx1272RegInvertIQ2     = 0x3B
	sx1272RegDioMapping1   = 0x40
	sx1272RegVersion       = 0x42
	sx1272RegPaDac         = 0x5A
)

const (
	sx1272Lora       = 0x80
	sx1272ModeSleep  = 0x00
	sx1272ModeStdby  = 0x01
	sx1272ModeTx     = 0x03
	sx1272ModeRxCont = 0x05
	sx1272ModeRxOne  = 0x06
	sx1272ModeCad    = 0x07

	sx1272DIO0RxDone  = 0x00
	sx1272DIO0TxDone  = 0x40
	sx1272DIO0CadDone = 0x80

	sx1272FXOSC           uint64 = 32_000_000
	sx1272ExpectedVersion uint8  = 0x22

	// SX1272FreqMinHz and SX1272FreqMaxHz bound the carrier frequency.
	SX1272FreqMinHz uint32 = 860_000_000
	SX1272FreqMaxHz uint32 = 1_020_000_000
)

// RegIrqFlags bits, as passed to an interrupt callback and returned by PollInterrupt.
const (
	SX1272SourceRxTimeout       uint8 = 0x80
	SX1272SourceRxDone          uint8 = 0x40
	SX1272SourcePayloadCrcError uint8 = 0x20
	SX1272SourceValidHeader     uint8 = 0x10
	SX1272SourceTxDone          uint8 = 0x08
	SX1272SourceCadDone         uint8 = 0x04
	SX1272SourceFhssChangeChan  uint8 = 0x02
	SX1272SourceCadDetected     uint8 = 0x01
)

// sx1272Base owns every register-level operation of the SX1272 and SX1273.
// Only Send and the Minimal-stage Receive are exported; the Full-stage operations are
// unexported and re-exposed by sx1272FullOps.
type sx1272Base struct {
	conn     connection.Connection
	resetPin connection.OutputPin
	maxSF    uint8

	frequencyHz    uint32
	paBoost        bool
	sf             uint8
	bwCode         uint8
	bwKHz          int
	crCode         uint8
	crcOn          bool
	implicitLength uint8
	preamble       uint16
	symbTimeout    uint16
	ldro           uint8
	rxPending      bool

	mu       sync.Mutex
	unsub    func()
	pollStop chan struct{}
	callback func(status uint8)
}

func newSX1272Base(conn connection.Connection, frequencyHz uint32, paBoost bool, maxSF uint8, resetPin connection.OutputPin) (*sx1272Base, error) {
	if err := sx1272CheckFrequency(frequencyHz); err != nil {
		return nil, err
	}
	b := &sx1272Base{conn: conn, resetPin: resetPin, maxSF: maxSF, frequencyHz: frequencyHz, paBoost: paBoost}
	if resetPin != nil {
		if err := b.pulseReset(); err != nil {
			return nil, err
		}
	} else {
		time.Sleep(10 * time.Millisecond)
	}
	if err := b.initRegisters(); err != nil {
		return nil, err
	}
	return b, nil
}

func sx1272CheckFrequency(frequencyHz uint32) error {
	if frequencyHz < SX1272FreqMinHz || frequencyHz > SX1272FreqMaxHz {
		return fmt.Errorf("sx1272: frequency_hz %d out of range [%d, %d]", frequencyHz, SX1272FreqMinHz, SX1272FreqMaxHz)
	}
	return nil
}

func (b *sx1272Base) writeReg(reg, value uint8) error {
	return b.conn.Write([]byte{reg | 0x80, value})
}

func (b *sx1272Base) readReg(reg uint8) (uint8, error) {
	buf, err := b.conn.WriteRead([]byte{reg & 0x7F}, 1)
	if err != nil {
		return 0, err
	}
	return buf[0], nil
}

func (b *sx1272Base) pulseReset() error {
	if err := b.resetPin.Set(true); err != nil {
		return err
	}
	time.Sleep(time.Millisecond)
	if err := b.resetPin.Set(false); err != nil {
		return err
	}
	time.Sleep(5 * time.Millisecond)
	return nil
}

// writeSeq writes register/value pairs in order, stopping at the first error.
func (b *sx1272Base) writeSeq(pairs ...uint8) error {
	for i := 0; i+1 < len(pairs); i += 2 {
		if err := b.writeReg(pairs[i], pairs[i+1]); err != nil {
			return err
		}
	}
	return nil
}

func (b *sx1272Base) initRegisters() error {
	version, err := b.readReg(sx1272RegVersion)
	if err != nil {
		return err
	}
	if version != sx1272ExpectedVersion {
		return fmt.Errorf("sx1272: version mismatch: expected 0x%02X, got 0x%02X", sx1272ExpectedVersion, version)
	}
	if err := b.writeSeq(sx1272RegOpMode, 0x00, sx1272RegOpMode, sx1272Lora|sx1272ModeSleep); err != nil {
		return err
	}
	if err := b.writeFrequency(b.frequencyHz); err != nil {
		return err
	}
	if err := b.writeSeq(sx1272RegFifoTxBase, 0x00, sx1272RegFifoRxBase, 0x00, sx1272RegLna, 0x23); err != nil {
		return err
	}
	b.sf, b.bwCode, b.bwKHz, b.crCode = 7, 0, 125, 1
	b.crcOn, b.implicitLength, b.preamble, b.symbTimeout, b.ldro = true, 0, 8, 0x64, 0
	if err := b.writeModemConfig(); err != nil {
		return err
	}
	if err := b.writeSeq(
		sx1272RegSymbTimeout, uint8(b.symbTimeout&0xFF),
		sx1272RegPreambleMsb, 0x00, sx1272RegPreambleLsb, 0x08,
		sx1272RegPayloadLength, 0x01, sx1272RegMaxPayloadLen, 0xFF, sx1272RegHopPeriod, 0x00,
		sx1272RegSyncWord, 0x12,
	); err != nil {
		return err
	}
	detect, err := b.readReg(sx1272RegDetectOptim)
	if err != nil {
		return err
	}
	if err := b.writeSeq(
		sx1272RegDetectOptim, (detect&0x78)|0x03, sx1272RegDetectThresh, 0x0A,
		sx1272RegInvertIQ, 0x27, sx1272RegInvertIQ2, 0x1D,
	); err != nil {
		return err
	}
	if b.paBoost {
		err = b.writeTxPower(17, true)
	} else {
		err = b.writeTxPower(14, false)
	}
	if err != nil {
		return err
	}
	return b.writeSeq(sx1272RegIrqFlagsMask, 0x00, sx1272RegIrqFlags, 0xFF, sx1272RegOpMode, sx1272Lora|sx1272ModeStdby)
}

func (b *sx1272Base) writeModemConfig() error {
	cfg1 := b.bwCode<<6 | b.crCode<<3 | b.ldro
	if b.implicitLength != 0 {
		cfg1 |= 0x04
	}
	if b.crcOn {
		cfg1 |= 0x02
	}
	return b.writeSeq(
		sx1272RegModemConfig1, cfg1,
		sx1272RegModemConfig2, b.sf<<4|0x04|uint8((b.symbTimeout>>8)&0x03),
	)
}

func (b *sx1272Base) writeFrequency(frequencyHz uint32) error {
	frf := (uint64(frequencyHz)*524288 + sx1272FXOSC/2) / sx1272FXOSC
	return b.writeSeq(
		sx1272RegFrfMsb, uint8(frf>>16), sx1272RegFrfMid, uint8(frf>>8), sx1272RegFrfLsb, uint8(frf),
	)
}

func (b *sx1272Base) setFrequency(frequencyHz uint32) error {
	if err := sx1272CheckFrequency(frequencyHz); err != nil {
		return err
	}
	if err := b.standby(); err != nil {
		return err
	}
	if err := b.writeFrequency(frequencyHz); err != nil {
		return err
	}
	b.frequencyHz = frequencyHz
	return nil
}

func (b *sx1272Base) writeTxPower(powerDbm int, paBoost bool) error {
	if paBoost {
		if powerDbm >= 20 {
			return b.writeSeq(sx1272RegPaDac, 0x87, sx1272RegOcp, 0x3B, sx1272RegPaConfig, 0x8F)
		}
		if powerDbm < 2 {
			powerDbm = 2
		}
		if powerDbm > 17 {
			powerDbm = 17
		}
		return b.writeSeq(sx1272RegPaDac, 0x84, sx1272RegOcp, 0x2B, sx1272RegPaConfig, 0x80|uint8(powerDbm-2))
	}
	if powerDbm < -1 {
		powerDbm = -1
	}
	if powerDbm > 14 {
		powerDbm = 14
	}
	return b.writeSeq(sx1272RegPaDac, 0x84, sx1272RegOcp, 0x2B, sx1272RegPaConfig, uint8(powerDbm+1))
}

func (b *sx1272Base) setTxPower(powerDbm int, paBoost *bool) error {
	pin := b.paBoost
	if paBoost != nil {
		pin = *paBoost
	}
	if err := b.writeTxPower(powerDbm, pin); err != nil {
		return err
	}
	b.paBoost = pin
	return nil
}

func (b *sx1272Base) configure(sf uint8, bandwidthKHz int, codingRate uint8, crc bool, implicitLength uint8) error {
	var bwCode uint8
	switch bandwidthKHz {
	case 125:
		bwCode = 0
	case 250:
		bwCode = 1
	case 500:
		bwCode = 2
	default:
		return errors.New("sx1272: bandwidthKHz must be 125, 250 or 500")
	}
	if sf < 6 || sf > b.maxSF {
		return fmt.Errorf("sx1272: sf %d out of range [6, %d]", sf, b.maxSF)
	}
	if codingRate < 5 || codingRate > 8 {
		return errors.New("sx1272: codingRate must be in [5, 8]")
	}
	if sf == 6 && implicitLength == 0 {
		return errors.New("sx1272: SF6 requires implicit header (implicitLength > 0)")
	}
	if err := b.standby(); err != nil {
		return err
	}
	b.sf, b.bwCode, b.bwKHz, b.crCode = sf, bwCode, bandwidthKHz, codingRate-4
	b.crcOn, b.implicitLength = crc, implicitLength
	b.ldro = 0
	if 1<<sf >= 16*bandwidthKHz {
		b.ldro = 1
	}
	if err := b.writeModemConfig(); err != nil {
		return err
	}
	detect, err := b.readReg(sx1272RegDetectOptim)
	if err != nil {
		return err
	}
	if sf == 6 {
		err = b.writeSeq(sx1272RegDetectOptim, (detect&0x78)|0x05, sx1272RegDetectThresh, 0x0C)
	} else {
		err = b.writeSeq(sx1272RegDetectOptim, (detect&0x78)|0x03, sx1272RegDetectThresh, 0x0A)
	}
	if err != nil {
		return err
	}
	if implicitLength != 0 {
		return b.writeReg(sx1272RegPayloadLength, implicitLength)
	}
	return nil
}

func (b *sx1272Base) symbolTimeS() float64 {
	return float64(uint32(1)<<b.sf) / (float64(b.bwKHz) * 1000.0)
}

func (b *sx1272Base) timeOnAir(length int) float64 {
	sf := int(b.sf)
	ih, crc := 0, 0
	if b.implicitLength != 0 {
		ih = 1
	}
	if b.crcOn {
		crc = 1
	}
	num := 8*length - 4*sf + 28 + 16*crc - 20*ih
	den := 4 * (sf - 2*int(b.ldro))
	blocks := 0
	if num > 0 {
		blocks = (num + den - 1) / den
	}
	nPay := 8 + blocks*(int(b.crCode)+4)
	return (float64(b.preamble) + 4.25 + float64(nPay)) * b.symbolTimeS()
}

func (b *sx1272Base) standby() error { return b.writeReg(sx1272RegOpMode, sx1272Lora|sx1272ModeStdby) }
func (b *sx1272Base) sleep() error   { return b.writeReg(sx1272RegOpMode, sx1272Lora|sx1272ModeSleep) }
func (b *sx1272Base) version() (uint8, error) {
	return b.readReg(sx1272RegVersion)
}

func (b *sx1272Base) startOperation(dio0 uint8) error {
	if err := b.standby(); err != nil {
		return err
	}
	if err := b.writeSeq(sx1272RegIrqFlags, 0xFF, sx1272RegDioMapping1, dio0); err != nil {
		return err
	}
	b.rxPending = false
	return nil
}

// Send transmits one packet and waits for it to leave the antenna. data must be 1-255 bytes
// (exactly the implicit length in implicit header mode); it fails if TxDone does not arrive
// within 2 x time on air + 100 ms.
func (b *sx1272Base) Send(data []byte) error {
	n := len(data)
	if n < 1 || n > 255 {
		return fmt.Errorf("sx1272: payload length %d not in 1..255", n)
	}
	if b.implicitLength != 0 && n != int(b.implicitLength) {
		return fmt.Errorf("sx1272: implicit header mode needs exactly %d bytes", b.implicitLength)
	}
	if err := b.startOperation(sx1272DIO0TxDone); err != nil {
		return err
	}
	if err := b.writeReg(sx1272RegFifoAddrPtr, 0x00); err != nil {
		return err
	}
	if err := b.conn.Write(append([]byte{sx1272RegFifo | 0x80}, data...)); err != nil {
		return err
	}
	if err := b.writeSeq(sx1272RegPayloadLength, uint8(n), sx1272RegOpMode, sx1272Lora|sx1272ModeTx); err != nil {
		return err
	}
	limit := time.Duration(2000.0*b.timeOnAir(n)+100) * time.Millisecond
	start := time.Now()
	for {
		flags, err := b.readReg(sx1272RegIrqFlags)
		if err != nil {
			return err
		}
		if flags&SX1272SourceTxDone != 0 {
			break
		}
		if time.Since(start) > limit {
			_ = b.standby()
			return periph.NewTimeoutError("sx1272: TX timeout")
		}
		time.Sleep(time.Millisecond)
	}
	if err := b.writeReg(sx1272RegIrqFlags, SX1272SourceTxDone); err != nil {
		return err
	}
	return b.standby()
}

// Receive receives a single packet. It returns nil on timeout or payload CRC error.
func (b *sx1272Base) Receive(timeoutMs int) ([]byte, error) {
	return b.receive(timeoutMs, false)
}

func (b *sx1272Base) receive(timeoutMs int, useInterrupt bool) ([]byte, error) {
	var pin connection.InputPin
	if useInterrupt {
		pin = b.conn.IntPin()
		if pin == nil {
			return nil, errors.New("sx1272: useInterrupt requires the connection's int pin")
		}
	}
	if err := b.startOperation(sx1272DIO0RxDone); err != nil {
		return nil, err
	}
	symbols := int(math.Ceil(float64(timeoutMs) / 1000.0 / b.symbolTimeS()))
	if symbols < 4 {
		symbols = 4
	}
	if symbols > 1023 {
		symbols = 1023
	}
	b.symbTimeout = uint16(symbols)
	if err := b.writeSeq(
		sx1272RegModemConfig2, b.sf<<4|0x04|uint8((symbols>>8)&0x03),
		sx1272RegSymbTimeout, uint8(symbols&0xFF),
		sx1272RegFifoAddrPtr, 0x00,
	); err != nil {
		return nil, err
	}
	if b.implicitLength != 0 {
		if err := b.writeReg(sx1272RegPayloadLength, b.implicitLength); err != nil {
			return nil, err
		}
	}
	if err := b.writeReg(sx1272RegOpMode, sx1272Lora|sx1272ModeRxOne); err != nil {
		return nil, err
	}
	guard := time.Duration(timeoutMs+int(1000.0*b.timeOnAir(255))+1) * time.Millisecond
	budget := time.Duration(timeoutMs) * time.Millisecond
	start := time.Now()
	for {
		flags, err := b.readReg(sx1272RegIrqFlags)
		if err != nil {
			return nil, err
		}
		if pin != nil {
			high, err := pin.IsHigh()
			if err != nil {
				return nil, err
			}
			if !high {
				flags &= SX1272SourceRxTimeout
			}
		}
		if flags&SX1272SourceRxDone != 0 {
			if err := b.writeReg(sx1272RegIrqFlags, 0xFF); err != nil {
				return nil, err
			}
			if flags&SX1272SourcePayloadCrcError != 0 {
				return nil, nil
			}
			return b.readPayload()
		}
		if flags&SX1272SourceRxTimeout != 0 {
			if err := b.writeReg(sx1272RegIrqFlags, SX1272SourceRxTimeout); err != nil {
				return nil, err
			}
			if time.Since(start) >= budget {
				return nil, nil
			}
			if err := b.writeSeq(sx1272RegFifoAddrPtr, 0x00, sx1272RegOpMode, sx1272Lora|sx1272ModeRxOne); err != nil {
				return nil, err
			}
		}
		if time.Since(start) > guard {
			_ = b.standby()
			return nil, nil
		}
		time.Sleep(time.Millisecond)
	}
}

func (b *sx1272Base) readPayload() ([]byte, error) {
	current, err := b.readReg(sx1272RegFifoRxCurrent)
	if err != nil {
		return nil, err
	}
	if err := b.writeReg(sx1272RegFifoAddrPtr, current); err != nil {
		return nil, err
	}
	n, err := b.readReg(sx1272RegRxNbBytes)
	if err != nil {
		return nil, err
	}
	if n == 0 {
		return []byte{}, nil
	}
	return b.conn.WriteRead([]byte{sx1272RegFifo & 0x7F}, int(n))
}

func (b *sx1272Base) receiveContinuous() error {
	if err := b.startOperation(sx1272DIO0RxDone); err != nil {
		return err
	}
	if err := b.writeReg(sx1272RegFifoAddrPtr, 0x00); err != nil {
		return err
	}
	if b.implicitLength != 0 {
		if err := b.writeReg(sx1272RegPayloadLength, b.implicitLength); err != nil {
			return err
		}
	}
	return b.writeReg(sx1272RegOpMode, sx1272Lora|sx1272ModeRxCont)
}

func (b *sx1272Base) readPacket() ([]byte, error) {
	flags, err := b.readReg(sx1272RegIrqFlags)
	if err != nil {
		return nil, err
	}
	if flags&SX1272SourceRxDone == 0 && !b.rxPending {
		return nil, nil
	}
	b.rxPending = false
	if flags != 0 {
		if err := b.writeReg(sx1272RegIrqFlags, flags); err != nil {
			return nil, err
		}
	}
	if flags&SX1272SourcePayloadCrcError != 0 {
		return nil, nil
	}
	return b.readPayload()
}

func (b *sx1272Base) stopReceive() error { return b.standby() }

func (b *sx1272Base) channelActive() (bool, error) {
	if err := b.startOperation(sx1272DIO0CadDone); err != nil {
		return false, err
	}
	if err := b.writeReg(sx1272RegOpMode, sx1272Lora|sx1272ModeCad); err != nil {
		return false, err
	}
	limit := 100*time.Millisecond + time.Duration(8000.0*b.symbolTimeS()*float64(time.Millisecond))
	start := time.Now()
	var flags uint8
	for {
		var err error
		flags, err = b.readReg(sx1272RegIrqFlags)
		if err != nil {
			return false, err
		}
		if flags&SX1272SourceCadDone != 0 {
			break
		}
		if time.Since(start) > limit {
			_ = b.standby()
			return false, periph.NewTimeoutError("sx1272: CAD timeout")
		}
		time.Sleep(time.Millisecond)
	}
	if err := b.writeReg(sx1272RegIrqFlags, SX1272SourceCadDone|SX1272SourceCadDetected); err != nil {
		return false, err
	}
	if err := b.standby(); err != nil {
		return false, err
	}
	return flags&SX1272SourceCadDetected != 0, nil
}

func (b *sx1272Base) rssi() (float64, error) {
	raw, err := b.readReg(sx1272RegRssi)
	if err != nil {
		return 0, err
	}
	return -139.0 + float64(raw), nil
}

func (b *sx1272Base) lastPacketSNR() (float64, error) {
	raw, err := b.readReg(sx1272RegPktSnr)
	if err != nil {
		return 0, err
	}
	return float64(int8(raw)) / 4.0, nil
}

func (b *sx1272Base) lastPacketRSSI() (float64, error) {
	raw, err := b.readReg(sx1272RegPktRssi)
	if err != nil {
		return 0, err
	}
	snr, err := b.lastPacketSNR()
	if err != nil {
		return 0, err
	}
	if snr < 0 {
		return -139.0 + float64(raw) + snr, nil
	}
	return -139.0 + float64(raw), nil
}

func (b *sx1272Base) pollInterrupt() (uint8, error) {
	flags, err := b.readReg(sx1272RegIrqFlags)
	if err != nil {
		return 0, err
	}
	if flags != 0 {
		if err := b.writeReg(sx1272RegIrqFlags, flags); err != nil {
			return 0, err
		}
	}
	if flags&SX1272SourceRxDone != 0 && flags&SX1272SourcePayloadCrcError == 0 {
		b.rxPending = true
	}
	return flags, nil
}

func (b *sx1272Base) onInterrupt(callback func(status uint8)) {
	b.offInterrupt()
	b.mu.Lock()
	defer b.mu.Unlock()
	b.callback = callback
	handler := func() {
		if status, err := b.pollInterrupt(); err == nil {
			callback(status)
		}
	}
	if pin := b.conn.IntPin(); pin != nil {
		b.unsub = pin.OnEdge(connection.Rising, handler)
		return
	}
	stop := make(chan struct{})
	b.pollStop = stop
	go func() {
		ticker := time.NewTicker(5 * time.Millisecond)
		defer ticker.Stop()
		for {
			select {
			case <-stop:
				return
			case <-ticker.C:
				if status, err := b.readReg(sx1272RegIrqFlags); err == nil && status&(SX1272SourceRxDone|SX1272SourceTxDone|SX1272SourceCadDone) != 0 {
					handler()
				}
			}
		}
	}()
}

func (b *sx1272Base) offInterrupt() {
	b.mu.Lock()
	defer b.mu.Unlock()
	if b.unsub != nil {
		b.unsub()
		b.unsub = nil
	}
	if b.pollStop != nil {
		close(b.pollStop)
		b.pollStop = nil
	}
	b.callback = nil
}

// SX1272Minimal is the SX1272 LoRa transceiver driver (860-1020 MHz) — minimal interface.
//
// Default configuration baked in at construction: SF7, 125 kHz bandwidth, coding rate 4/5,
// explicit header, CRC on, preamble length 8, sync word 0x12, +17 dBm on PA_BOOST (or +14 dBm
// on RFO), AGC on. Exported: Send and Receive.
type SX1272Minimal struct {
	*sx1272Base
}

// SX1273Minimal is the SX1273 variant of SX1272Minimal (spreading factor limited to 9).
type SX1273Minimal struct {
	*sx1272Base
}

func newSX1272Minimal(conn connection.Connection, frequencyHz uint32, paBoost bool, maxSF uint8, resetPin connection.OutputPin) (*SX1272Minimal, error) {
	b, err := newSX1272Base(conn, frequencyHz, paBoost, maxSF, resetPin)
	if err != nil {
		return nil, err
	}
	return &SX1272Minimal{sx1272Base: b}, nil
}

// NewSX1272Minimal creates the driver, runs the init sequence and validates RegVersion (0x22).
//
// conn must be a configured SPI connection (mode 0, at most 10 MHz) that does not add a
// register-address convention: the driver sets the write bit (0x80) itself. frequencyHz is
// 860 MHz to 1020 MHz; paBoost is true if the antenna is wired to PA_BOOST, false for RFO.
// The default +17 dBm exceeds the limit of some bands (14 dBm ERP in most of the EU
// 863-870 MHz band): the caller is responsible for transmit power and duty cycle.
func NewSX1272Minimal(conn connection.Connection, frequencyHz uint32, paBoost bool) (*SX1272Minimal, error) {
	return newSX1272Minimal(conn, frequencyHz, paBoost, 12, nil)
}

// NewSX1273Minimal is NewSX1272Minimal for the SX1273 (spreading factor limited to 9).
func NewSX1273Minimal(conn connection.Connection, frequencyHz uint32, paBoost bool) (*SX1273Minimal, error) {
	b, err := newSX1272Base(conn, frequencyHz, paBoost, 9, nil)
	if err != nil {
		return nil, err
	}
	return &SX1273Minimal{sx1272Base: b}, nil
}

// sx1272FullOps holds the exported Full-stage methods shared by SX1272Full and SX1273Full.
type sx1272FullOps struct {
	b *sx1272Base
}

// Reset pulses RESET (active high) and re-runs the init sequence, restoring all defaults.
// It fails if no reset pin was passed to the constructor.
func (f sx1272FullOps) Reset() error {
	if f.b.resetPin == nil {
		return errors.New("sx1272: Reset requires a reset pin")
	}
	if err := f.b.pulseReset(); err != nil {
		return err
	}
	return f.b.initRegisters()
}

// Configure sets the LoRa modulation: sf 6-12 (SX1273: 6-9), bandwidthKHz 125, 250 or 500,
// codingRate 5-8 (4/5 ... 4/8), crc on/off, implicitLength > 0 for implicit header mode with
// that payload length (required for SF6).
func (f sx1272FullOps) Configure(sf uint8, bandwidthKHz int, codingRate uint8, crc bool, implicitLength uint8) error {
	return f.b.configure(sf, bandwidthKHz, codingRate, crc, implicitLength)
}

// SetFrequency sets the carrier frequency in Hz (860 MHz to 1020 MHz); it returns the chip
// to STDBY first.
func (f sx1272FullOps) SetFrequency(frequencyHz uint32) error { return f.b.setFrequency(frequencyHz) }

// SetTxPower sets the TX power in dBm. RFO: -1 to +14. PA_BOOST: +2 to +17, or +20 (high-power
// mode, duty cycle at most 1 %); 18 and 19 are clamped to +17. paBoost selects the pin; nil
// keeps the current one.
func (f sx1272FullOps) SetTxPower(powerDbm int, paBoost *bool) error {
	return f.b.setTxPower(powerDbm, paBoost)
}

// SetPreambleLength sets the preamble length in symbols (6-65535).
func (f sx1272FullOps) SetPreambleLength(symbols uint16) error {
	if symbols < 6 {
		return errors.New("sx1272: symbols must be in [6, 65535]")
	}
	if err := f.b.writeSeq(sx1272RegPreambleMsb, uint8(symbols>>8), sx1272RegPreambleLsb, uint8(symbols&0xFF)); err != nil {
		return err
	}
	f.b.preamble = symbols
	return nil
}

// SetSyncWord sets the LoRa sync word (0x12 private networks, 0x34 LoRaWAN).
func (f sx1272FullOps) SetSyncWord(syncWord uint8) error {
	return f.b.writeReg(sx1272RegSyncWord, syncWord)
}

// SetInvertIQ inverts the I and Q signals on the receive and/or transmit path.
func (f sx1272FullOps) SetInvertIQ(rx, tx bool) error {
	v := uint8(0x26)
	if !tx {
		v |= 0x01
	}
	if rx {
		v |= 0x40
	}
	iq2 := uint8(0x1D)
	if rx || tx {
		iq2 = 0x19
	}
	return f.b.writeSeq(sx1272RegInvertIQ, v, sx1272RegInvertIQ2, iq2)
}

// ReceiveContinuous enters continuous receive mode; fetch packets with ReadPacket.
func (f sx1272FullOps) ReceiveContinuous() error { return f.b.receiveContinuous() }

// ReadPacket fetches the next packet received in continuous mode; nil if none is waiting or it
// had a payload CRC error.
func (f sx1272FullOps) ReadPacket() ([]byte, error) { return f.b.readPacket() }

// StopReceive leaves receive mode and returns to STDBY.
func (f sx1272FullOps) StopReceive() error { return f.b.stopReceive() }

// ChannelActive runs channel activity detection; true if a LoRa preamble was detected.
func (f sx1272FullOps) ChannelActive() (bool, error) { return f.b.channelActive() }

// TimeOnAir returns the time on air in seconds of a packet of length payload bytes with the
// current settings.
func (f sx1272FullOps) TimeOnAir(length int) float64 { return f.b.timeOnAir(length) }

// RSSI returns the current channel RSSI in dBm (valid in RX modes).
func (f sx1272FullOps) RSSI() (float64, error) { return f.b.rssi() }

// LastPacketRSSI returns the RSSI of the last received packet in dBm.
func (f sx1272FullOps) LastPacketRSSI() (float64, error) { return f.b.lastPacketRSSI() }

// LastPacketSNR returns the SNR of the last received packet in dB (0.25 dB resolution).
func (f sx1272FullOps) LastPacketSNR() (float64, error) { return f.b.lastPacketSNR() }

// Sleep enters SLEEP mode (lowest power; FIFO contents are lost).
func (f sx1272FullOps) Sleep() error { return f.b.sleep() }

// Standby enters STANDBY mode (crystal on, FIFO accessible).
func (f sx1272FullOps) Standby() error { return f.b.standby() }

// Version reads RegVersion (0x22 for the SX1272 and SX1273).
func (f sx1272FullOps) Version() (uint8, error) { return f.b.version() }

// PollInterrupt reads and clears RegIrqFlags and returns the value; test it against the
// SX1272Source* constants. A packet received without CRC error is remembered for ReadPacket.
func (f sx1272FullOps) PollInterrupt() (uint8, error) { return f.b.pollInterrupt() }

// OnInterrupt subscribes callback to DIO0 (RxDone, TxDone or CadDone, whichever is running).
// Delivery is a rising edge on the connection's int pin; without one, a 5 ms polling goroutine.
// callback receives the RegIrqFlags value read at the interrupt.
func (f sx1272FullOps) OnInterrupt(callback func(status uint8)) { f.b.onInterrupt(callback) }

// OffInterrupt removes the subscription made by OnInterrupt.
func (f sx1272FullOps) OffInterrupt() { f.b.offInterrupt() }

// SX1272Full is the SX1272 driver — full interface. Extends SX1272Minimal with hardware reset,
// complete LoRa configuration, power, frequency, preamble, sync word, IQ inversion,
// interrupt-driven and continuous receive, channel activity detection and link-quality readouts.
type SX1272Full struct {
	*SX1272Minimal
	sx1272FullOps
}

// SX1273Full is the SX1273 variant of SX1272Full (spreading factor limited to 9).
type SX1273Full struct {
	*SX1273Minimal
	sx1272FullOps
}

// NewSX1272Full creates the full driver; see NewSX1272Minimal. resetPin is the optional RESET
// output (active high; nil if not wired); the DIO0 input is the connection's int pin.
func NewSX1272Full(conn connection.Connection, frequencyHz uint32, paBoost bool, resetPin connection.OutputPin) (*SX1272Full, error) {
	m, err := newSX1272Minimal(conn, frequencyHz, paBoost, 12, resetPin)
	if err != nil {
		return nil, err
	}
	return &SX1272Full{SX1272Minimal: m, sx1272FullOps: sx1272FullOps{b: m.sx1272Base}}, nil
}

// NewSX1273Full is NewSX1272Full for the SX1273 (spreading factor limited to 9).
func NewSX1273Full(conn connection.Connection, frequencyHz uint32, paBoost bool, resetPin connection.OutputPin) (*SX1273Full, error) {
	b, err := newSX1272Base(conn, frequencyHz, paBoost, 9, resetPin)
	if err != nil {
		return nil, err
	}
	m := &SX1273Minimal{sx1272Base: b}
	return &SX1273Full{SX1273Minimal: m, sx1272FullOps: sx1272FullOps{b: m.sx1272Base}}, nil
}

// Receive receives a single packet. timeoutMs is the receive timeout; with useInterrupt the
// call waits on the DIO0 level (the connection's int pin) instead of polling RxDone. It returns
// nil on timeout or payload CRC error.
func (f *SX1272Full) Receive(timeoutMs int, useInterrupt bool) ([]byte, error) {
	return f.b.receive(timeoutMs, useInterrupt)
}

// Receive receives a single packet; see SX1272Full.Receive.
func (f *SX1273Full) Receive(timeoutMs int, useInterrupt bool) ([]byte, error) {
	return f.b.receive(timeoutMs, useInterrupt)
}
