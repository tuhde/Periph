//go:build tinygo

// IL91874 complete example — TinyGo / Raspberry Pi Pico W.
//
// 320 x 300 B/W e-paper panel. Each refresh blocks for tens of seconds.
// Wiring: DIN=GP19 (SPI0 TX), CLK=GP18 (SPI0 SCK), CS=GP17, DC=GP20, RST=GP21, BUSY=GP22.
package main

import (
	"fmt"
	"machine"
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
	must(machine.SPI0.Configure(machine.SPIConfig{
		SCK:       machine.GP18,
		SDO:       machine.GP19,
		SDI:       machine.GP16,
		Frequency: 1_000_000,
		Mode:      0,
	}))
	dc := connection.NewGpioOutputPin(machine.GP20)                                                                                      // Create D/C# pin, (pin=GP20) → *GpioOutputPin
	res := connection.NewGpioOutputPin(machine.GP21)                                                                                     // Create RES# pin, (pin=GP21) → *GpioOutputPin
	busy := connection.NewGpioInputPin(machine.GP22)                                                                                     // Create BUSY_N pin, (pin=GP22) → *GpioInputPin
	conn, err := connection.NewDisplayConnectionHardwareSPI(machine.SPI0, machine.GP17, dc, res, busy, connection.WireModeHalfDuplexPin) // Create display connection, (spi, cs, dc, res, busy, wireMode)
	must(err)
	epd, err := display.NewIL91874Full(conn, 320, 300, 30*time.Second) // Create IL91874 driver, (conn, width=320, height=300, busyTimeout) → (*IL91874Full, error)
	must(err)
	epd.Clear(display.IL91874White) // Fill framebuffer, (color)
	// framebuffer set to white
	epd.SetPixel(5, 5, display.IL91874Black) // Set one pixel, (x, y, color)
	// clears the framebuffer bit for that pixel
	epd.DrawRect(20, 20, 100, 60, display.IL91874Black, true) // Draw rectangle, (x, y, w, h, color, fill)
	// filled black block
	epd.DrawLine(0, 0, 319, 299, display.IL91874Black) // Draw line, (x0, y0, x1, y1, color)
	// Bresenham diagonal
	epd.Blit(150, 20, []byte{0xFF, 0x81, 0x81, 0xFF}, 8, 4, display.IL91874Black) // Copy 1-bpp bitmap, (x, y, data, w, h, color)
	// 8 x 4 box, MSB first
	colour := epd.GetPixel(30, 30) // Read framebuffer pixel, (x, y) → uint8
	// BLACK here
	must(epd.SetMode(display.IL91874ModeKW)) // Select pixel mode, (mode) → error
	// PSR.BWR set: black/white (IL91874ModeKWR adds the red plane)
	must(epd.SetFlip(false, false)) // Mirror output, (horizontal, vertical) → error
	// PSR.SHL / UD at power-on values
	must(epd.SetPower(10.0, 10.0, 3.0, 16.0)) // Set source/gate power, (vsh V, vsl V, vshr V, vgh V) → error
	// PWR: +-10 V sources, +-16 V gates
	must(epd.SetOsc(0, 60)) // Set oscillator, (sel_div 0–3, sel_f 0–63) → error
	// power-on value 0x3C = 76.29 Hz
	must(epd.SetSoftStart(0x17, 0x17, 0x17)) // Set booster soft start, (a, b, c) → error
	// vendor BTST phases
	must(epd.SetPowerOffDelays(5, 10, 40)) // Set power-off delays, (vsh_ms, vsl_ms, vshr_ms: 5/10/20/40) → error
	// PFS: VSH 5 ms, VSL 10 ms, VSHR 40 ms
	must(epd.SetInterval(7, 2, 1)) // Set VCOM/data interval, (cdi 0–15, border, polarity) → error
	// keeps DDX = 01 so the framebuffer mapping holds
	must(epd.SetTemperatureSensor(false, 0)) // Select temperature sensor, (external, offset -7..7 °C) → error
	// internal sensor, no offset
	status, err := epd.ReadStatus() // Read FLG, () → (uint8, error)
	must(err)
	// needs DOUT wired (half-duplex)
	temperature, err := epd.ReadTemperature() // Read sensor, () → (int °C, error)
	must(err)
	// signed internal temperature
	lutRev, err := epd.ReadRevision() // Read REV, () → (uint8, error)
	must(err)
	// LUT_REV
	must(epd.Show()) // Refresh panel, () → error
	// DTM1 (OLD), DTM2 (NEW), PON, DRF, POF; takes tens of seconds
	epd.DrawRect(40, 100, 80, 40, display.IL91874Black, true) // Draw rectangle, (x, y, w, h, color, fill)
	must(epd.ShowRegion(40, 100, 80, 40, false))              // Refresh a window, (x, y, w, h, dataFollowVcom) → error
	// PDTM1/PDTM2 + PDRF: only the window is written and refreshed
	ready, err := epd.WaitBusy(time.Second) // Wait for BUSY_N high, (timeout) → (bool, error)
	must(err)
	// true when the controller is idle
	must(epd.SendCommand(0x50, []byte{0x97})) // Send raw command, (command, data) → error
	// rewrites CDI with its B/W value
	must(epd.Sleep()) // Enter deep sleep, () → error
	must(epd.Wake())  // Reset and re-initialise, () → error
	// framebuffer is kept
	fmt.Println("colour", colour, "status", status, "temperature", temperature, "lutRev", lutRev, "ready", ready)
	fmt.Println("===DONE: 0 passed, 0 failed===")
	must(conn.Close())
}
