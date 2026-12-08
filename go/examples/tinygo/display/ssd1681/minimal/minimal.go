//go:build tinygo

// SSD1681 minimal example — TinyGo / Raspberry Pi Pico W.
//
// Waveshare 1.54inch e-Paper (B/C) V2 (200 x 200). Each refresh blocks for several seconds.
// Wiring: DIN=GP19 (SPI0 TX), CLK=GP18 (SPI0 SCK), CS=GP17, DC=GP20, RST=GP21, BUSY=GP22.
package main

import (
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
		Frequency: 4_000_000,
		Mode:      0,
	}))
	dc := connection.NewGpioOutputPin(machine.GP20)                                                                                // Create D/C# pin, (pin=GP20) → *GpioOutputPin
	res := connection.NewGpioOutputPin(machine.GP21)                                                                               // Create RES# pin, (pin=GP21) → *GpioOutputPin
	busy := connection.NewGpioInputPin(machine.GP22)                                                                               // Create BUSY pin, (pin=GP22) → *GpioInputPin
	conn, err := connection.NewDisplayConnectionHardwareSPI(machine.SPI0, machine.GP17, dc, res, busy, connection.WireModeSimplex) // Create display connection, (spi, cs, dc, res, busy, wireMode)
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
