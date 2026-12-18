package humidity

import (
	"errors"
	"github.com/tuhde/Periph/go/periph"

	"github.com/tuhde/Periph/go/periph/connection"
)

// The HDC1080 shares the HDC1008 register map and measurement sequence, so this file reuses the
// HDC1008 driver and adds the manufacturer and device ID registers.

// ErrHDC1080Timeout is returned when the result is not ready within 50 ms.
var ErrHDC1080Timeout = periph.NewTimeoutError("hdc1080: measurement did not complete")

// ErrHDC1080Resolution is returned by SetResolution for unsupported bit counts.
var ErrHDC1080Resolution = errors.New("hdc1080: temperature bits must be 14 or 11, humidity bits 14, 11 or 8")

var hdc1080Errors = &hdc10xxErrors{ErrHDC1080Timeout, ErrHDC1080Resolution}

// HDC1080Minimal is the HDC1080 humidity and temperature sensor driver
// (Texas Instruments) — minimal interface.
//
// Init writes the configuration 0x1000 (14-bit T and RH, sequence mode, heater
// off). Read triggers one sequence measurement (pointer 0x00), polls the NACKed
// read header (timeout 50 ms) and converts the temperature and humidity words.
// The constructor does no bus access.
type HDC1080Minimal = HDC1008Minimal

// NewHDC1080Minimal creates the driver. conn must be a configured plain I²C
// connection bound to 0x40.
func NewHDC1080Minimal(conn connection.Connection) *HDC1080Minimal {
	return &HDC1080Minimal{conn: conn, errs: hdc1080Errors, config: hdc1008ConfigDefault}
}

// HDC1080Full is the full HDC1080 driver: single values, resolution, heater,
// battery flag, serial ID and the manufacturer/device ID registers. It extends
// HDC1080Minimal.
type HDC1080Full struct {
	*HDC1080Minimal
	hdc10xxFull
}

// NewHDC1080Full creates the full driver; see NewHDC1080Minimal.
func NewHDC1080Full(conn connection.Connection) *HDC1080Full {
	m := NewHDC1080Minimal(conn)
	return &HDC1080Full{HDC1080Minimal: m, hdc10xxFull: hdc10xxFull{m}}
}

func (d *HDC1080Full) readWord(reg byte) (uint16, error) {
	if err := d.conn.Write([]byte{reg}); err != nil {
		return 0, err
	}
	b, err := d.conn.Read(2)
	if err != nil {
		return 0, err
	}
	return uint16(b[0])<<8 | uint16(b[1]), nil
}

// ManufacturerID reads the manufacturer ID register 0xFE (0x5449 = Texas Instruments).
func (d *HDC1080Full) ManufacturerID() (uint16, error) { return d.readWord(0xFE) }

// DeviceID reads the device ID register 0xFF (0x1050 for the HDC1080).
func (d *HDC1080Full) DeviceID() (uint16, error) { return d.readWord(0xFF) }
