package temperature

import (
	"errors"
	"math"
	"time"

	"github.com/tuhde/Periph/go/periph/connection"
)

// MLX90614 command codes.
const (
	mlx90614CmdRAM    uint8 = 0x00
	mlx90614CmdEEPROM uint8 = 0x20
	mlx90614CmdFlags  uint8 = 0xF0
	mlx90614CmdSleep  uint8 = 0xFF
)

// MLX90614 RAM and EEPROM words.
const (
	mlx90614RAMRawIR1 uint8 = 0x04
	mlx90614RAMRawIR2 uint8 = 0x05
	mlx90614RAMTa     uint8 = 0x06
	mlx90614RAMTobj1  uint8 = 0x07
	mlx90614RAMTobj2  uint8 = 0x08

	mlx90614EETomax      uint8 = 0x00
	mlx90614EETomin      uint8 = 0x01
	mlx90614EEEmissivity uint8 = 0x04
	mlx90614EEConfig1    uint8 = 0x05
	mlx90614EEAddress    uint8 = 0x0E
	mlx90614EEID         uint8 = 0x1C

	mlx90614ConfigDual uint16 = 0x0040
)

// MLX90614I2CAddress is the factory-default 7-bit slave address.
const MLX90614I2CAddress uint8 = 0x5A

// MLX90614 flag bits returned by ReadFlags.
const (
	MLX90614FlagEEBusy uint16 = 0x80
	MLX90614FlagEEDead uint16 = 0x20
	MLX90614FlagInit   uint16 = 0x10
)

// Waits used by WriteEEPROM and Wake; variables so unit tests can shorten them.
var (
	mlx90614EEPROMWait = 10 * time.Millisecond
	mlx90614WakeLow    = 40 * time.Millisecond
	mlx90614WakeValid  = 250 * time.Millisecond
)

// Errors returned by the MLX90614 driver.
var (
	ErrMLX90614PEC         = errors.New("MLX90614: PEC mismatch")
	ErrMLX90614ErrorFlag   = errors.New("MLX90614: temperature error flag set")
	ErrMLX90614SingleZone  = errors.New("MLX90614: single-zone part")
	ErrMLX90614Argument    = errors.New("MLX90614: argument out of range")
	ErrMLX90614Protected   = errors.New("MLX90614: EEPROM address not writable")
	ErrMLX90614EEPROMWrite = errors.New("MLX90614: EEPROM read-back mismatch")
	ErrMLX90614NoWakePin   = errors.New("MLX90614: wake needs a wake pin (or a power cycle)")
)

// MLX90614CRC8 computes the SMBus PEC: CRC-8, polynomial x^8 + x^2 + x + 1,
// init 0.
func MLX90614CRC8(data []byte) uint8 {
	var crc uint8
	for _, b := range data {
		crc ^= b
		for i := 0; i < 8; i++ {
			if crc&0x80 != 0 {
				crc = crc<<1 ^ 0x07
			} else {
				crc <<= 1
			}
		}
	}
	return crc
}

func mlx90614ToCelsius(word uint16) float32 {
	return float32(float64(word)*0.02 - 273.15)
}

// MLX90614Minimal is the minimal MLX90614 interface: read the object
// temperature of IR zone 1.
//
// MLX90614 infra-red thermometer (Melexis): object −70…+380 °C and ambient
// −40…+125 °C, 0.02 °C resolution. Every transfer is an SMBus word with a
// PEC, which the driver computes and verifies, so it needs the 7-bit slave
// address the connection is bound to. Keep the bus at 100 kHz or less.
type MLX90614Minimal struct {
	conn    connection.RegisterConnection
	address uint8
}

// NewMLX90614Minimal creates an MLX90614Minimal bound to the slave address
// address (normally MLX90614I2CAddress). It makes no bus access; the factory
// EEPROM settings (emissivity 1.0, filters, SMBus mode) are used as they are.
func NewMLX90614Minimal(conn connection.RegisterConnection, address uint8) *MLX90614Minimal {
	return &MLX90614Minimal{conn: conn, address: address & 0x7F}
}

func (d *MLX90614Minimal) readWord(command uint8) (uint16, error) {
	b, err := d.conn.ReadReg(uint32(command), 3)
	if err != nil {
		return 0, err
	}
	saW := d.address << 1
	if MLX90614CRC8([]byte{saW, command, saW | 1, b[0], b[1]}) != b[2] &&
		!(command == mlx90614CmdFlags && MLX90614CRC8([]byte{saW | 1, command, b[0], b[1]}) == b[2]) {
		return 0, ErrMLX90614PEC
	}
	return uint16(b[0]) | uint16(b[1])<<8, nil
}

func (d *MLX90614Minimal) writeWord(command uint8, value uint16) error {
	lsb, msb := byte(value), byte(value>>8)
	pec := MLX90614CRC8([]byte{d.address << 1, command, lsb, msb})
	return d.conn.WriteReg(uint32(command), []byte{lsb, msb, pec})
}

func (d *MLX90614Minimal) readTemperature(ram uint8) (float32, error) {
	w, err := d.readWord(mlx90614CmdRAM | ram)
	if err != nil {
		return 0, err
	}
	if w&0x8000 != 0 {
		return 0, ErrMLX90614ErrorFlag
	}
	return mlx90614ToCelsius(w), nil
}

// ReadObjectTemperature reads the object temperature of IR zone 1 (TOBJ1) in
// °C. It returns ErrMLX90614PEC on a PEC mismatch and ErrMLX90614ErrorFlag
// when bit 15 is set.
func (d *MLX90614Minimal) ReadObjectTemperature() (float32, error) {
	return d.readTemperature(mlx90614RAMTobj1)
}

// MLX90614Full extends MLX90614Minimal with ambient and second-zone
// temperatures, raw IR data, RAM/EEPROM access, emissivity, filters, gain,
// slave address, PWM range, flags, device ID, sleep and wake. EEPROM changes
// take effect after the next power cycle.
type MLX90614Full struct {
	*MLX90614Minimal
	wakePin connection.OutputPin
}

// NewMLX90614Full creates an MLX90614Full. wakePin is an optional output
// wired to SDA, used by Wake; pass nil if there is none. No bus access.
func NewMLX90614Full(conn connection.RegisterConnection, address uint8, wakePin connection.OutputPin) *MLX90614Full {
	return &MLX90614Full{MLX90614Minimal: NewMLX90614Minimal(conn, address), wakePin: wakePin}
}

// ReadAmbientTemperature reads the ambient (die) temperature (TA) in °C.
func (d *MLX90614Full) ReadAmbientTemperature() (float32, error) {
	return d.readTemperature(mlx90614RAMTa)
}

// ReadObject2Temperature reads the object temperature of IR zone 2 (TOBJ2)
// in °C. It returns ErrMLX90614SingleZone on single-zone parts (CONFIG1
// bit 6 clear).
func (d *MLX90614Full) ReadObject2Temperature() (float32, error) {
	cfg, err := d.GetConfig()
	if err != nil {
		return 0, err
	}
	if cfg&mlx90614ConfigDual == 0 {
		return 0, ErrMLX90614SingleZone
	}
	return d.readTemperature(mlx90614RAMTobj2)
}

// ReadRawIR reads the raw data of IR channel 1 or 2, sign-magnitude decoded.
func (d *MLX90614Full) ReadRawIR(channel uint8) (int32, error) {
	var ram uint8
	switch channel {
	case 1:
		ram = mlx90614RAMRawIR1
	case 2:
		ram = mlx90614RAMRawIR2
	default:
		return 0, ErrMLX90614Argument
	}
	w, err := d.readWord(mlx90614CmdRAM | ram)
	if err != nil {
		return 0, err
	}
	if w&0x8000 != 0 {
		return -int32(w & 0x7FFF), nil
	}
	return int32(w), nil
}

// ReadRAM reads one 16-bit RAM word (address 0x00-0x1F).
func (d *MLX90614Full) ReadRAM(address uint8) (uint16, error) {
	if address > 0x1F {
		return 0, ErrMLX90614Argument
	}
	return d.readWord(mlx90614CmdRAM | address)
}

// ReadEEPROM reads one 16-bit EEPROM word (address 0x00-0x1F).
func (d *MLX90614Full) ReadEEPROM(address uint8) (uint16, error) {
	if address > 0x1F {
		return 0, ErrMLX90614Argument
	}
	return d.readWord(mlx90614CmdEEPROM | address)
}

// WriteEEPROM writes one EEPROM word: erase, wait 10 ms, verify, write, wait
// 10 ms, verify. It refuses 0x0F, 0x19 (factory calibration) and 0x1C-0x1F
// (device ID) with ErrMLX90614Protected. The change takes effect after the
// next power cycle.
func (d *MLX90614Full) WriteEEPROM(address uint8, value uint16) error {
	if address > 0x1F || address == 0x0F || address == 0x19 || address >= 0x1C {
		return ErrMLX90614Protected
	}
	command := mlx90614CmdEEPROM | address
	for _, v := range []uint16{0x0000, value} {
		if err := d.writeWord(command, v); err != nil {
			return err
		}
		time.Sleep(mlx90614EEPROMWait)
		got, err := d.readWord(command)
		if err != nil {
			return err
		}
		if got != v {
			return ErrMLX90614EEPROMWrite
		}
	}
	return nil
}

// GetEmissivity reads the emissivity (EEPROM 0x04 / 65535).
func (d *MLX90614Full) GetEmissivity() (float32, error) {
	w, err := d.ReadEEPROM(mlx90614EEEmissivity)
	return float32(float64(w) / 65535), err
}

// SetEmissivity writes the emissivity (0.1-1.0) as round(65535 × ε).
func (d *MLX90614Full) SetEmissivity(epsilon float32) error {
	if !(epsilon >= 0.1 && epsilon <= 1.0) {
		return ErrMLX90614Argument
	}
	return d.WriteEEPROM(mlx90614EEEmissivity, uint16(math.Round(65535*float64(epsilon))))
}

// GetConfig reads CONFIG1 (EEPROM 0x05).
func (d *MLX90614Full) GetConfig() (uint16, error) {
	return d.ReadEEPROM(mlx90614EEConfig1)
}

// SetFilters sets the FIR length (128, 256, 512 or 1024) and the IIR code
// (0-7); only CONFIG1 bits 10:8 and 2:0 change.
func (d *MLX90614Full) SetFilters(fir uint16, iir uint8) error {
	var code uint16
	switch fir {
	case 128:
		code = 4
	case 256:
		code = 5
	case 512:
		code = 6
	case 1024:
		code = 7
	default:
		return ErrMLX90614Argument
	}
	if iir > 7 {
		return ErrMLX90614Argument
	}
	cfg, err := d.GetConfig()
	if err != nil {
		return err
	}
	return d.WriteEEPROM(mlx90614EEConfig1, cfg&^0x0707|code<<8|uint16(iir))
}

// SetGain sets the amplifier gain code (0-7); only CONFIG1 bits 13:11 change.
func (d *MLX90614Full) SetGain(code uint8) error {
	if code > 7 {
		return ErrMLX90614Argument
	}
	cfg, err := d.GetConfig()
	if err != nil {
		return err
	}
	return d.WriteEEPROM(mlx90614EEConfig1, cfg&^0x3800|uint16(code)<<11)
}

// GetAddress reads the SMBus slave address (EEPROM 0x0E bits 6:0).
func (d *MLX90614Full) GetAddress() (uint8, error) {
	w, err := d.ReadEEPROM(mlx90614EEAddress)
	return uint8(w & 0x7F), err
}

// SetAddress writes a new slave address (0x01-0x7F); the MSB of the word is
// kept. It is used after the next power cycle; this driver keeps the
// current address.
func (d *MLX90614Full) SetAddress(address uint8) error {
	if address < 0x01 || address > 0x7F {
		return ErrMLX90614Argument
	}
	w, err := d.ReadEEPROM(mlx90614EEAddress)
	if err != nil {
		return err
	}
	return d.WriteEEPROM(mlx90614EEAddress, w&0xFF00|uint16(address))
}

// GetRange reads the object temperature range TOMIN/TOMAX in °C.
func (d *MLX90614Full) GetRange() (toMinC, toMaxC float32, err error) {
	lo, err := d.ReadEEPROM(mlx90614EETomin)
	if err != nil {
		return 0, 0, err
	}
	hi, err := d.ReadEEPROM(mlx90614EETomax)
	if err != nil {
		return 0, 0, err
	}
	return float32(float64(lo)/100 - 273.15), float32(float64(hi)/100 - 273.15), nil
}

// SetRange writes the object temperature range as 100 × (T + 273.15).
func (d *MLX90614Full) SetRange(toMinC, toMaxC float32) error {
	lo := math.Round((float64(toMinC) + 273.15) * 100)
	hi := math.Round((float64(toMaxC) + 273.15) * 100)
	if !(lo >= 0 && lo <= hi && hi <= 0xFFFF) {
		return ErrMLX90614Argument
	}
	if err := d.WriteEEPROM(mlx90614EETomin, uint16(lo)); err != nil {
		return err
	}
	return d.WriteEEPROM(mlx90614EETomax, uint16(hi))
}

// ReadFlags reads the flags word (command 0xF0): MLX90614FlagEEBusy,
// MLX90614FlagEEDead, MLX90614FlagInit.
func (d *MLX90614Full) ReadFlags() (uint16, error) {
	return d.readWord(mlx90614CmdFlags)
}

// ReadID reads the 64-bit device ID from EEPROM 0x1C-0x1F (ID_0 lowest).
func (d *MLX90614Full) ReadID() (uint64, error) {
	var id uint64
	for i := uint8(0); i < 4; i++ {
		w, err := d.ReadEEPROM(mlx90614EEID + i)
		if err != nil {
			return 0, err
		}
		id |= uint64(w) << (16 * i)
	}
	return id, nil
}

// Sleep enters sleep mode (command 0xFF + PEC, about 2.5 µA). Only Wake or a
// power cycle brings the chip back.
func (d *MLX90614Full) Sleep() error {
	return d.conn.Write([]byte{mlx90614CmdSleep, MLX90614CRC8([]byte{d.address << 1, mlx90614CmdSleep})})
}

// Wake leaves sleep mode: it pulls SDA low for 40 ms through the wake pin
// and waits 250 ms for valid data. It returns ErrMLX90614NoWakePin without a
// wake pin.
func (d *MLX90614Full) Wake() error {
	if d.wakePin == nil {
		return ErrMLX90614NoWakePin
	}
	if err := d.wakePin.Set(false); err != nil {
		return err
	}
	time.Sleep(mlx90614WakeLow)
	if err := d.wakePin.Set(true); err != nil {
		return err
	}
	time.Sleep(mlx90614WakeValid)
	return nil
}
