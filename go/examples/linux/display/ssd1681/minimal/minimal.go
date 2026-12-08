//go:build linux && !tinygo

// SSD1681 minimal example — Linux host (Raspberry Pi).
//
// Waveshare 1.54inch e-Paper (B/C) V2 (200 x 200). Each refresh blocks for several seconds.
// Wiring: DIN=GPIO10 (SPI0 MOSI), CLK=GPIO11, CS=GPIO8 (CE0), DC=GPIO25, RST=GPIO17, BUSY=GPIO24.
// CS# is framed by the kernel spidev driver, so it is released between a command and its data.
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
	busy, err := connection.NewGpioInputPin(24) // Create BUSY pin, (line=24) → (*GpioInputPin, error)
	must(err)
	conn, err := connection.NewDisplayConnectionHardwareSPI(0, 0, 4_000_000, dc, res, busy, connection.WireModeSimplex) // Create display connection, (bus, device, speedHz, dc, res, busy, wireMode)
	must(err)
	conn.SetResetTiming(10*time.Millisecond, 10*time.Millisecond)         // Set reset timing, (pulse, settle)
	epd, err := display.NewSSD1681Minimal(conn, 200, 200, 30*time.Second) // Create SSD1681 driver, (conn, width=200, height=200, busyTimeout) → (*SSD1681Minimal, error)
	must(err)
	epd.Clear(display.SSD1681White)            // Fill framebuffer, (color)
	epd.SetPixel(10, 10, display.SSD1681Black) // Set one pixel, (x, y, color)
	for x := 20; x < 120; x++ {
		epd.SetPixel(x, 40, display.SSD1681Red) // Set one pixel, (x, y, color)
	}
	must(epd.Show())  // Refresh panel (several seconds), () → error
	must(epd.Sleep()) // Enter deep sleep, () → error
	must(conn.Close())
}
