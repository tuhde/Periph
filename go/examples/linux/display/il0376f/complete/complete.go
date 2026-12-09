//go:build linux && !tinygo

// IL0376F complete example — Linux host (Raspberry Pi).
//
// 200 x 300 B/W/R e-paper panel. Each refresh blocks for tens of seconds.
// Wiring: DIN=GPIO10 (SPI0 MOSI), CLK=GPIO11, CS=GPIO8 (CE0), DC=GPIO25, RST=GPIO17, BUSY=GPIO24.
package main

import (
	"fmt"
	"time"

	"github.com/tuhde/Periph/go/periph/chips/display"
	"github.com/tuhde/Periph/go/periph/connection"
)

func must(err error) {
	if err != nil {
		panic(err)
	}
}

func main() {
	dc, err := connection.NewGpioOutputPin(25) // Create D/C# pin, (line=25) → (*GpioOutputPin, error)
	must(err)
	res, err := connection.NewGpioOutputPin(17) // Create RES# pin, (line=17) → (*GpioOutputPin, error)
	must(err)
	busy, err := connection.NewGpioInputPin(24) // Create BUSY_N pin, (line=24) → (*GpioInputPin, error)
	must(err)
	conn, err := connection.NewDisplayConnectionHardwareSPI(0, 0, 1_000_000, dc, res, busy, connection.WireModeHalfDuplexPin) // Create display connection, (bus, device, speedHz, dc, res, busy, wireMode)
	must(err)
	// Placeholder waveform: all zero does not drive the panel. Replace it with the module vendor's
	// 120-byte LUT set (eight 15-byte tables for commands 0x20..0x27).
	waveform := make([]byte, 120)
	epd, err := display.NewIL0376FFull(conn, waveform, 200, 300, 30*time.Second) // Create IL0376F driver, (conn, waveform, width=200, height=300, busyTimeout) → (*IL0376FFull, error)
	must(err)
	epd.Clear(display.IL0376FWhite) // Fill framebuffer, (color)
	// framebuffer set to white
	epd.SetPixel(5, 5, display.IL0376FBlack) // Set one pixel, (x, y, color)
	// clears the framebuffer bit for that pixel
	epd.DrawRect(20, 20, 100, 60, display.IL0376FBlack, true) // Draw rectangle, (x, y, w, h, color, fill)
	// filled black block
	epd.DrawLine(0, 0, 199, 299, display.IL0376FBlack) // Draw line, (x0, y0, x1, y1, color)
	// Bresenham diagonal
	epd.Blit(150, 20, []byte{0xFF, 0x81, 0x81, 0xFF}, 8, 4, display.IL0376FBlack) // Copy 1-bpp bitmap, (x, y, data, w, h, color)
	// 8 x 4 box, MSB first
	must(epd.SetMode(display.IL0376FModeKWR)) // Select pixel mode, (mode) → error
	// PSR.KWR cleared: IL0376FRed becomes available and the red plane is allocated
	epd.DrawRect(20, 100, 60, 40, display.IL0376FRed, true) // Draw rectangle, (x, y, w, h, color, fill)
	// red block (white in the B/W plane + red bit)
	epd.DrawRect(100, 100, 40, 40, display.IL0376FGray1, true) // Draw rectangle, (x, y, w, h, color, fill)
	// light-gray block (DDX = 1: 01)
	colour := epd.GetPixel(30, 30) // Read framebuffer pixel, (x, y) → uint8
	// BLACK here
	must(epd.SetFlip(false, false)) // Mirror output, (horizontal, vertical) → error
	// PSR.SHL / UD at power-on values
	must(epd.SetPower(3, 20, 4.0, -4.0)) // Set power, (rvshls 0-3, vgh V, vdps V, vdns V) → error
	// PWR: +-15 V sources, 20 V gate, +-4 V red levels
	must(epd.SetVcomDc(-1.0)) // Set VCOM_DC, (volts 0 .. -6.3) → error
	// VDCS = 0x0A
	must(epd.SetFrameRate(50)) // Set frame rate, (hz 3..137) → error
	// PLL = 0x2A (power-on value)
	must(epd.SetSoftStart(0x17, 0x17, 0x17)) // Set booster soft start, (a, b, c) → error
	// vendor BTST phases
	must(epd.SetInterval(7, false, 1)) // Set VCOM/data interval, (cdi 0–15, borderFloating, ddx) → error
	// keeps DDX = 1 so the framebuffer mapping holds
	must(epd.SetTemperatureSensor(true)) // Select temperature sensor, (external) → error
	// external LM75 (initialisation default)
	must(epd.SetWaveform(waveform)) // Rewrite the eight LUTs, (waveform: 120 bytes) → error
	// use the vendor's LUTs here
	status, err := epd.ReadStatus() // Read FLG, () → (uint8, error)
	must(err)
	// needs DOUT wired (half-duplex)
	temperature, err := epd.ReadTemperature() // Read sensor, () → (int, error)
	must(err)
	// external: D[10:0] / 8, signed
	revision, err := epd.ReadRevision() // Read REV, () → (uint8, error)
	must(err)
	vcom, err := epd.ReadVcom() // Read measured VCOM, () → (float64 V, error)
	must(err)
	// -0.1 V x VV[5:0]
	lowPower, err := epd.ReadLowPower() // Read LPD, () → (bool, error)
	must(err)
	// true when VDD < 2.5 V
	must(epd.Show()) // Refresh panel, () → error
	// DTM1, DTM2, PON, DRF, POF; takes tens of seconds
	ready, err := epd.WaitBusy(time.Second) // Wait for BUSY_N high, (timeout) → (bool, error)
	must(err)
	// true when the controller is idle
	must(epd.SendCommand(0x50, []byte{0x17})) // Send raw command, (command, data) → error
	// rewrites CDI with its power-on value
	must(epd.Sleep()) // Power off the controller, () → error
	must(epd.Wake())  // Reset and re-initialise (LUTs rewritten), () → error
	// framebuffer is kept
	fmt.Println("colour", colour, "status", status, "temperature", temperature, "revision", revision, "vcom", vcom, "lowPower", lowPower, "ready", ready)
	fmt.Println("===DONE: 0 passed, 0 failed===")
	must(conn.Close())
}
