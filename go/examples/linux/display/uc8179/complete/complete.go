//go:build linux && !tinygo

// UC8179 complete example — Linux host (Raspberry Pi).
//
// 800 x 600 B/W/R e-paper panel. Each refresh blocks for tens of seconds.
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
	epd, err := display.NewUC8179Full(conn, 800, 600, 60*time.Second) // Create UC8179 driver, (conn, width=800, height=600, busyTimeout) → (*UC8179Full, error)
	must(err)
	epd.Clear(display.UC8179White) // Fill framebuffer, (color)
	// both planes set to white
	epd.SetPixel(5, 5, display.UC8179Black) // Set one pixel, (x, y, color)
	// clears the B/W bit for that pixel
	epd.DrawRect(20, 20, 100, 60, display.UC8179Red, true) // Draw rectangle, (x, y, w, h, color, fill)
	// filled red block
	epd.DrawLine(0, 0, 799, 599, display.UC8179Black) // Draw line, (x0, y0, x1, y1, color)
	// Bresenham diagonal
	epd.Blit(150, 20, []byte{0xFF, 0x81, 0x81, 0xFF}, 8, 4, display.UC8179Black) // Copy 1-bpp bitmap, (x, y, data, w, h, color)
	// 8 x 4 box, MSB first
	colour := epd.GetPixel(30, 30) // Read framebuffer pixel, (x, y) → uint8
	// RED here
	must(epd.SetMode(display.UC8179ModeKWR)) // Select pixel mode, (mode) → error
	// PSR.KW/R cleared: black/white/red
	must(epd.SetFlip(false, false)) // Mirror output, (horizontal, vertical) → error
	// PSR.SHL / UD at power-on values
	must(epd.SetPower(10.0, 10.0, 10.0, 20.0)) // Set source/gate power, (vdh V, vdl V, vdhr V, vgh V) → error
	// PWR: +-10 V sources, +-20 V gates
	must(epd.SetFrameRate(50)) // Set frame rate, (hz 5–200) → error
	// nearest FRS entry (50 Hz)
	must(epd.SetSoftStart(0x17, 0x17, 0x17, 0x17)) // Set booster soft start, (a, b, c1, c2) → error
	// vendor BTST phases
	must(epd.SetInterval(7, 3, 1)) // Set VCOM/data interval, (cdi 0–15, border, polarity) → error
	// keeps DDX = 01 so the framebuffer mapping holds
	must(epd.SetTemperatureSensor(false, 0)) // Select temperature sensor, (external, offset -8..7 °C) → error
	// internal sensor, no offset
	status, err := epd.ReadStatus() // Read FLG, () → (uint8, error)
	must(err)
	// needs DOUT wired (half-duplex)
	temperature, err := epd.ReadTemperature() // Read sensor, () → (int °C, error)
	must(err)
	// signed internal temperature
	prodRev, lutRev, chipRev, err := epd.ReadRevision() // Read REV, () → (prodRev, lutRev uint32, chipRev uint8, error)
	must(err)
	// PROD_REV, LUT_REV and CHIP_REV
	must(epd.Show()) // Refresh panel, () → error
	// DTM1, DTM2, PON, DRF, POF; takes tens of seconds
	epd.DrawRect(40, 100, 80, 40, display.UC8179Black, true) // Draw rectangle, (x, y, w, h, color, fill)
	must(epd.ShowRegion(40, 100, 80, 40))                    // Refresh a window, (x, y, w, h) → error
	// sends only the window's rows (RAM saving)
	ready, err := epd.WaitBusy(time.Second) // Wait for BUSY_N high, (timeout) → (bool, error)
	must(err)
	// true when the controller is idle
	must(epd.SendCommand(0x50, []byte{0x31, 0x07})) // Send raw command, (command, data) → error
	// rewrites CDI with its default
	must(epd.Sleep()) // Enter deep sleep, () → error
	must(epd.Wake())  // Reset and re-initialise, () → error
	// framebuffer is kept
	fmt.Println("colour", colour, "status", status, "temperature", temperature, "prodRev", prodRev, "lutRev", lutRev, "chipRev", chipRev, "ready", ready)
	fmt.Println("===DONE: 0 passed, 0 failed===")
	must(conn.Close())
}
