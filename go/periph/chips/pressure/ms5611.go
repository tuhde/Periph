package pressure

import (
	"errors"

	"github.com/tuhde/Periph/go/periph/connection"
)

// The MS5611 shares the command set, PROM layout and CRC-4 of the MS5607; only the compensation constants differ.
// Its driver is the MS5607 driver under the MS5611 names: the types are aliases and the constructors select the
// MS5611 constants and error values.

// MS5611 conversion kinds for StartConversion.
const (
	// MS5611Pressure selects a D1 (pressure) conversion.
	MS5611Pressure = MS5607Pressure
	// MS5611Temperature selects a D2 (temperature) conversion.
	MS5611Temperature = MS5607Temperature
)

// ErrMS5611CRC is returned by Init when the PROM CRC-4 does not match.
var ErrMS5611CRC = errors.New("ms5611: PROM CRC mismatch")

// ErrMS5611NotReady is returned when the ADC returns 0 (read too early,
// repeated, or no conversion started).
var ErrMS5611NotReady = errors.New("ms5611: ADC returned 0")

// ErrMS5611InvalidOSR is returned for an oversampling ratio other than 256,
// 512, 1024, 2048 or 4096.
var ErrMS5611InvalidOSR = errors.New("ms5611: invalid oversampling ratio")

var ms5611Params = &ms56xxParams{
	offShift: 16, sensShift: 15,
	off2: [2]int64{5, 2}, sens2: [2]int64{5, 4}, off2Low: [2]int64{7, 1}, sens2Low: [2]int64{11, 2},
	errCRC: ErrMS5611CRC, errNotReady: ErrMS5611NotReady, errInvalidOSR: ErrMS5611InvalidOSR,
}

// MS5611CRC4 computes the CRC-4 of the PROM (application note AN520); identical to MS5607CRC4.
func MS5611CRC4(words [8]uint16) uint8 { return MS5607CRC4(words) }

// MS5611Minimal is the MS5611 barometric pressure sensor driver
// (TE Connectivity) — minimal interface (alias of MS5607Minimal with the MS5611 constants).
type MS5611Minimal = MS5607Minimal

// NewMS5611Minimal creates the driver. conn must be a configured I²C
// connection bound to 0x77 (or 0x76 with CSB high).
func NewMS5611Minimal(conn connection.Connection) *MS5611Minimal {
	return &MS5611Minimal{conn: conn, osrIndex: 4, params: ms5611Params}
}

// MS5611Full is the MS5611 driver with the complete feature set (alias of MS5607Full).
type MS5611Full = MS5607Full

// NewMS5611Full creates the full driver; same argument as NewMS5611Minimal.
func NewMS5611Full(conn connection.Connection) *MS5611Full {
	return &MS5611Full{MS5607Minimal{conn: conn, osrIndex: 4, params: ms5611Params}}
}
