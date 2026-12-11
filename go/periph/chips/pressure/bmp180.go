package pressure

import "github.com/tuhde/Periph/go/periph/connection"

// The BMP180 is the function-compatible successor of the BMP085 (same registers, chip ID, calibration
// layout and compensation), so its driver is the BMP085 driver under the BMP180 names: the types are
// aliases and the constructors only change the "bmp180:" prefix of the error messages. The oversampling
// constants (OssUlp … OssUltraHighRes) are shared.

// Bmp180Addr is the fixed 7-bit I²C address of the chip.
const Bmp180Addr uint8 = Bmp085Addr

// Bmp180Minimal is the BMP180 piezo-resistive pressure + temperature sensor driver — minimal interface
// (alias of Bmp085Minimal). Pressure is in Pa, temperature in °C.
type Bmp180Minimal = Bmp085Minimal

// NewBmp180Minimal creates a new Bmp180Minimal, verifies the chip ID, and loads the calibration
// coefficients. connection must be a configured I²C connection bound to address 0x77.
func NewBmp180Minimal(t connection.RegisterConnection) (*Bmp180Minimal, error) {
	return newBmp085Minimal(t, "bmp180")
}

// Bmp180Full is the BMP180 full interface (alias of Bmp085Full): oversampling control, altitude helpers,
// chip ID and soft reset.
type Bmp180Full = Bmp085Full

// NewBmp180Full creates a new Bmp180Full, verifies the chip ID, and loads the calibration coefficients.
func NewBmp180Full(t connection.RegisterConnection) (*Bmp180Full, error) {
	return newBmp085Full(t, "bmp180")
}
