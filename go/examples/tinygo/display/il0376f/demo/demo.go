//go:build tinygo

// IL0376F demo example — TinyGo / Raspberry Pi Pico W.
//
// 200 x 300 B/W/R e-paper panel. Each refresh blocks for tens of seconds.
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
	dc := connection.NewGpioOutputPin(machine.GP20)                                                                                // Create D/C# pin, (pin=GP20) → *GpioOutputPin
	res := connection.NewGpioOutputPin(machine.GP21)                                                                               // Create RES# pin, (pin=GP21) → *GpioOutputPin
	busy := connection.NewGpioInputPin(machine.GP22)                                                                               // Create BUSY_N pin, (pin=GP22) → *GpioInputPin
	conn, err := connection.NewDisplayConnectionHardwareSPI(machine.SPI0, machine.GP17, dc, res, busy, connection.WireModeSimplex) // Create display connection, (spi, cs, dc, res, busy, wireMode)
	must(err)
	// Placeholder waveform: all zero does not drive the panel. Replace it with the module vendor's
	// 120-byte LUT set (eight 15-byte tables for commands 0x20..0x27).
	waveform := make([]byte, 120)
	epd, err := display.NewIL0376FFull(conn, waveform, 200, 300, 30*time.Second) // Create IL0376F driver, (conn, waveform, width=200, height=300, busyTimeout) → (*IL0376FFull, error)
	must(err)

	// --- Compose the status card in the framebuffer ---
	// White page, a one-pixel black border inset by 4 px (a frame on the very edge is
	// hidden by the panel bezel) and a filled black header bar across the top 40 rows.
	epd.Clear(display.IL0376FWhite)                           // Fill framebuffer, (color)
	epd.DrawRect(4, 4, 192, 292, display.IL0376FBlack, false) // Draw rectangle, (x, y, w, h, color, fill)
	epd.DrawRect(5, 5, 190, 40, display.IL0376FBlack, true)   // Draw rectangle, (x, y, w, h, color, fill)

	// --- Bar chart of eight readings ---
	// Axes first, then one filled bar per value; the tallest bar is an outline to flag the peak.
	epd.DrawLine(20, 270, 190, 270, display.IL0376FBlack) // Draw line, (x0, y0, x1, y1, color)
	epd.DrawLine(20, 70, 20, 270, display.IL0376FBlack)   // Draw line, (x0, y0, x1, y1, color)
	values := []int{30, 55, 80, 45, 120, 90, 60, 100}
	peak := 0
	for _, v := range values {
		if v > peak {
			peak = v
		}
	}
	for i, v := range values {
		epd.DrawRect(28+i*20, 270-v, 14, v, display.IL0376FBlack, v != peak) // Draw rectangle, (x, y, w, h, color, fill)
	}

	// --- Refresh and time it ---
	// Show blocks for the whole DTM1/DTM2/PON/DRF/POF sequence.
	start := time.Now()
	must(epd.Show()) // Refresh panel, () → error
	fmt.Println("refresh took", time.Since(start))

	// --- Save the image and power down ---
	// The panel keeps the picture without power; powering off stops the controller drawing current.
	must(epd.Sleep()) // Power off the controller, () → error
	must(conn.Close())
}
