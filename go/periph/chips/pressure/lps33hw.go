package pressure

import "github.com/tuhde/Periph/go/periph/connection"

// The LPS33HW is register- and wire-compatible with the LPS22HB (same WHO_AM_I,
// register map, scaling and FIFO), so its driver is the LPS22HB driver under the
// LPS33HW names: the types and constants below are aliases and only the chip name
// in the chip-ID error differs.

// LPS33HWMinimal is the LPS33HW absolute pressure + temperature driver — minimal
// interface (alias of LPS22HBMinimal). The default configuration baked in is
// ODR=1 Hz, BDU=1, EN_LPFP=0, IF_ADD_INC=1.
type LPS33HWMinimal = LPS22HBMinimal

// LPS33HWFull is the LPS33HW full interface (alias of LPS22HBFull): configuration,
// one-shot, FIFO, interrupt routing, AUTOZERO/AUTORIFP, soft reset, reboot, and
// pressure offset.
type LPS33HWFull = LPS22HBFull

// NewLPS33HWMinimal creates an LPS33HWMinimal, verifies the chip ID,
// software-resets, and applies the default configuration.
//
// t must be a configured I²C connection bound to the chip (I²C address
// 0x5C or 0x5D).
func NewLPS33HWMinimal(t connection.RegisterConnection, addr uint8) (*LPS33HWMinimal, error) {
	return newLPS22HBMinimal(t, addr, "LPS33HW")
}

// NewLPS33HWFull creates an LPS33HWFull and applies the default configuration.
func NewLPS33HWFull(t connection.RegisterConnection, addr uint8) (*LPS33HWFull, error) {
	return newLPS22HBFull(t, addr, "LPS33HW")
}

// LPS33HW constants (aliases of the LPS22HB ones).
const (
	LPS33HWFIFOModeBypass         = LPS22HBFIFOModeBypass
	LPS33HWFIFOModeBypassToFifo   = LPS22HBFIFOModeBypassToFifo
	LPS33HWFIFOModeBypassToStream = LPS22HBFIFOModeBypassToStream
	LPS33HWFIFOModeDynamicStream  = LPS22HBFIFOModeDynamicStream
	LPS33HWFIFOModeFifo           = LPS22HBFIFOModeFifo
	LPS33HWFIFOModeStream         = LPS22HBFIFOModeStream
	LPS33HWFIFOModeStreamToFifo   = LPS22HBFIFOModeStreamToFifo
	LPS33HWIntSDataSignals        = LPS22HBIntSDataSignals
	LPS33HWIntSPressureBoth       = LPS22HBIntSPressureBoth
	LPS33HWIntSPressureHigh       = LPS22HBIntSPressureHigh
	LPS33HWIntSPressureLow        = LPS22HBIntSPressureLow
	LPS33HWLPFPBWODR20            = LPS22HBLPFPBWODR20
	LPS33HWLPFPBWODR9             = LPS22HBLPFPBWODR9
	LPS33HWODR10Hz                = LPS22HBODR10Hz
	LPS33HWODR1Hz                 = LPS22HBODR1Hz
	LPS33HWODR25Hz                = LPS22HBODR25Hz
	LPS33HWODR50Hz                = LPS22HBODR50Hz
	LPS33HWODR75Hz                = LPS22HBODR75Hz
	LPS33HWODRPowerDown           = LPS22HBODRPowerDown
	LPS33HWStatusPDA              = LPS22HBStatusPDA
	LPS33HWStatusPDAFlag          = LPS22HBStatusPDAFlag
	LPS33HWStatusPORFlag          = LPS22HBStatusPORFlag
	LPS33HWStatusTDA              = LPS22HBStatusTDA
	LPS33HWStatusTDAFlag          = LPS22HBStatusTDAFlag
	LPS33HWStatusTORFlag          = LPS22HBStatusTORFlag
)
