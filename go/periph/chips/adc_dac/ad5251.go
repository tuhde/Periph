package adcdac

import (
	"errors"
	"github.com/tuhde/Periph/go/periph"

	"github.com/tuhde/Periph/go/periph/connection"
)

// The AD5251 is the 64-position version of the AD5252 (same instruction set, quick
// commands and EEMEM); it reuses the AD5252 driver with 64 positions.

// AD5251I2CAddress is the default 7-bit I²C address (AD1 = AD0 = GND);
// 0x2C–0x2F are possible.
const AD5251I2CAddress uint8 = 0x2C

// Default resistance model: 50 kΩ part, typical wiper resistance.
const (
	AD5251DefaultRAB    float32 = 50000.0
	AD5251DefaultRWiper float32 = 75.0
)

// AD5251Both selects both channels in the quick-command methods.
const AD5251Both uint8 = 0xFF

// ErrAD5251InvalidChannel is returned when a channel is not 0 or 1 (or a user
// EEMEM index is outside 4–15).
var ErrAD5251InvalidChannel = errors.New("AD5251: channel must be 0 or 1 (index 4-15)")

// ErrAD5251Timeout is returned when the chip does not acknowledge again within
// 100 ms after an EEMEM write.
var ErrAD5251Timeout = periph.NewTimeoutError("AD5251: EEMEM write did not finish")

var ad5251Params = &ad525xParams{64, ErrAD5251InvalidChannel, ErrAD5251Timeout}

// AD5251Minimal sets and reads back the wiper position (or wiper-to-B
// resistance) of either channel of an AD5251 dual 64-position digital
// potentiometer with EEMEM (Analog Devices). Resistances follow
// R_WB = D/64·RAB + RW. Wipers power up from EEMEM (midscale until a value
// is stored).
type AD5251Minimal = AD5252Minimal

// NewAD5251Minimal creates an AD5251Minimal. rAB is the end-to-end resistance
// in Ω (default part: AD5251DefaultRAB) and rWiper the wiper resistance RW in
// Ω (AD5251DefaultRWiper). It performs no I²C traffic — the chip has no
// identity register and needs no initialisation.
func NewAD5251Minimal(conn connection.RegisterConnection, rAB, rWiper float32) (*AD5251Minimal, error) {
	return &AD5251Minimal{conn: conn, p: ad5251Params, rAB: rAB, rW: rWiper}, nil
}

// AD5251Full extends AD5251Minimal with ratio and W–A helpers, quick commands
// (±1 step, ±6 dB), EEMEM store/restore/reset, user EEMEM and the factory RAB
// tolerance. Channel arguments of the quick commands accept AD5251Both.
type AD5251Full struct {
	AD5251Minimal
	ad525xFull
}

// NewAD5251Full creates an AD5251Full; the parameters match NewAD5251Minimal.
func NewAD5251Full(conn connection.RegisterConnection, rAB, rWiper float32) (*AD5251Full, error) {
	f := &AD5251Full{AD5251Minimal: AD5251Minimal{conn: conn, p: ad5251Params, rAB: rAB, rW: rWiper}}
	f.ad525xFull.AD5252Minimal = &f.AD5251Minimal
	return f, nil
}
