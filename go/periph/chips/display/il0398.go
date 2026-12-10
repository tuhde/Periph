package display

import (
	"time"

	"github.com/tuhde/Periph/go/periph/connection"
)

// The IL0398 is the same silicon as the UC8176 (the datasheet is titled IL0389), so its driver is the UC8176
// driver under the IL0398 names: the types, constants and errors below are aliases, and the error texts name
// the uc8176 package prefix.

// IL0398 colours.
const (
	IL0398Black = UC8176Black
	IL0398White = UC8176White
	IL0398Red   = UC8176Red
)

// IL0398 pixel modes.
const (
	IL0398ModeKW  = UC8176ModeKW
	IL0398ModeKWR = UC8176ModeKWR
)

// IL0398 maximum panel size.
const (
	IL0398MaxWidth  = UC8176MaxWidth
	IL0398MaxHeight = UC8176MaxHeight
)

// IL0398 errors.
var (
	// ErrIL0398BusyTimeout is returned when BUSY_N does not go high within the timeout.
	ErrIL0398BusyTimeout = ErrUC8176BusyTimeout
	// ErrIL0398InvalidTable is returned by WriteLUT for a table outside 0..4.
	ErrIL0398InvalidTable = ErrUC8176InvalidTable
	// ErrIL0398InvalidWindow is returned by ShowRegion for an empty or off-panel window.
	ErrIL0398InvalidWindow = ErrUC8176InvalidWindow
)

// IL0398Minimal drives an IL0398 black/white e-paper controller (up to
// 400 x 300; candidate module: Waveshare 4.2inch e-Paper V1, unverified). The
// datasheet is titled IL0389; the silicon matches the UC8176.
//
// The driver keeps the picture in a framebuffer and sends it on Show(). Every
// update is the datasheet sequence DTM1 + DTM2 -> PON -> DRF -> POF, waiting
// on BUSY_N (active low) after each power/refresh step; Show blocks for the
// whole refresh (no stated duration; not yet measured on a 400 x 300 panel).
//
// The connection is a connection.DisplayConn, which owns CS#, D/C#, RES# and
// BUSY_N (see specs/transport_display.md).
//
// Pixel polarity: black/white mode (PSR.BWR = 1, CDI.DDX = 01): bit 1 = white,
// bit 0 = black. The controller drives a pixel only when its NEW and OLD bits
// differ, so the driver sends OLD = NOT NEW and every pixel is driven to its
// final state. PSR and CDI are written explicitly at initialisation.
type IL0398Minimal = UC8176Minimal

// IL0398Full extends IL0398Minimal with drawing helpers, partial-window
// updates, pixel mode / scan direction, power and VCOM
// settings, frame rate, user LUTs and the read commands (status, temperature,
// revision, VCOM, low power, OTP).
//
// Register layouts follow the IL0389 datasheet; see specs/display/il0398.md. The Read*
// methods need a half-duplex wire mode; with a simplex connection they
// return connection.ErrReadUnavailable.
type IL0398Full = UC8176Full

// NewIL0398Minimal creates the minimal driver; see NewUC8176Minimal (width in 8..400, height in 1..300).
func NewIL0398Minimal(conn connection.DisplayConn, width, height int, busyTimeout time.Duration) (*IL0398Minimal, error) {
	return NewUC8176Minimal(conn, width, height, busyTimeout)
}

// NewIL0398Full is NewIL0398Minimal returning the full interface.
func NewIL0398Full(conn connection.DisplayConn, width, height int, busyTimeout time.Duration) (*IL0398Full, error) {
	return NewUC8176Full(conn, width, height, busyTimeout)
}
