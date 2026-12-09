//go:build linux && !tinygo

// IL3820 minimal example — Linux host (Raspberry Pi).
//
// IL3820 e-paper panel (128 x 296, believed). Each refresh blocks for several seconds.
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
	conn.SetResetTiming(10*time.Millisecond, 10*time.Millisecond)        // Set reset timing, (pulse, settle)
	epd, err := display.NewIL3820Minimal(conn, 128, 296, 30*time.Second) // Create IL3820 driver, (conn, width=240, height=320, busyTimeout) → (*IL3820Minimal, error)
	must(err)
	epd.Clear(display.IL3820White)            // Fill framebuffer, (color)
	epd.SetPixel(10, 10, display.IL3820Black) // Set one pixel, (x, y, color)
	for x := 20; x < 120; x++ {
		epd.SetPixel(x, 40, display.IL3820Black) // Set one pixel, (x, y, color)
	}
	must(epd.Show())  // Refresh panel (several seconds), () → error
	must(epd.Sleep()) // Enter deep sleep, () → error
	must(conn.Close())
}
