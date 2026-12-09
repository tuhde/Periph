//go:build linux && !tinygo

// IL0376F minimal example — Linux host (Raspberry Pi).
//
// 200 x 300 B/W/R e-paper panel. Each refresh blocks for tens of seconds.
// Wiring: DIN=GPIO10 (SPI0 MOSI), CLK=GPIO11, CS=GPIO8 (CE0), DC=GPIO25, RST=GPIO17, BUSY=GPIO24.
package main

import (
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
	conn, err := connection.NewDisplayConnectionHardwareSPI(0, 0, 4_000_000, dc, res, busy, connection.WireModeSimplex) // Create display connection, (bus, device, speedHz, dc, res, busy, wireMode)
	must(err)
	// Placeholder waveform: all zero does not drive the panel. Replace it with the module vendor's
	// 120-byte LUT set (eight 15-byte tables for commands 0x20..0x27).
	waveform := make([]byte, 120)
	epd, err := display.NewIL0376FMinimal(conn, waveform, 200, 300, 30*time.Second) // Create IL0376F driver, (conn, waveform, width=200, height=300, busyTimeout) → (*IL0376FMinimal, error)
	must(err)
	epd.Clear(display.IL0376FWhite)            // Fill framebuffer, (color=White)
	epd.SetPixel(10, 10, display.IL0376FBlack) // Set one pixel, (x, y, color)
	for x := 20; x < 120; x++ {
		epd.SetPixel(x, 40, display.IL0376FBlack) // Set one pixel, (x, y, color)
	}
	must(epd.Show())  // Refresh panel (tens of seconds), () → error
	must(epd.Sleep()) // Power off the controller, () → error
	must(conn.Close())
}
