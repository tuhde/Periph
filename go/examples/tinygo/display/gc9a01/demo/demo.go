//go:build tinygo

// GC9A01 demo: test card and motion — TinyGo / Raspberry Pi Pico W.
//
// Round 240 x 240 TFT module. Analogue gauge: three colour bands, tick marks every 6 degrees and a
// needle sweeping 270 degrees; the L mark belongs left of the top centre (on the right means a wrong
// mirrorX). The face is redrawn in all four rotations.
// Wiring: SDA=GP19 (SPI0 TX), SCL=GP18, CS=GP17, DC=GP20, RES=GP21, BL=GP22.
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

// sinTable holds sin(0), sin(3), ... sin(90 degrees), scaled by 1000.
var sinTable = [31]int{0, 52, 105, 156, 208, 259, 309, 358, 407, 454, 500, 545, 588, 629, 669, 707,
	743, 777, 809, 839, 866, 891, 914, 934, 951, 966, 978, 988, 995, 999, 1000}

// sin1000 returns 1000 * sin(deg) for multiples of 3 degrees.
func sin1000(deg int) int {
	d, sign := deg%360, 1
	if d >= 180 {
		d, sign = d-180, -1
	}
	if d > 90 {
		d = 180 - d
	}
	return sign * sinTable[d/3]
}

// point is the screen position radius pixels from the centre, clockwise from 12 o'clock.
func point(deg, radius int) (int, int) {
	return 120 + radius*sin1000(deg)/1000, 120 - radius*sin1000(deg+90)/1000
}

// disc draws a filled circle around the centre, one rectangle per row.
func disc(tft *display.GC9A01Full, radius int, color uint16) {
	x := radius
	for dy := 0; dy <= radius; dy++ {
		for x*x+dy*dy > radius*radius {
			x--
		}
		must(tft.FillRect(120-x, 120-dy, 2*x+1, 1, color)) // Fill rectangle, (x, y, w, h, color) → error
		must(tft.FillRect(120-x, 120+dy, 2*x+1, 1, color)) // Fill rectangle, (x, y, w, h, color) → error
	}
}

// face draws the colour bands, the ticks and the L mark.
func face(tft *display.GC9A01Full) {
	disc(tft, 119, display.TFTRed)
	disc(tft, 112, display.TFTYellow)
	disc(tft, 105, display.TFTGreen)
	disc(tft, 98, display.TFTBlack)
	for deg := 0; deg < 360; deg += 6 {
		inner := 90
		if deg%30 == 0 {
			inner = 82
		}
		x0, y0 := point(deg, inner)
		x1, y1 := point(deg, 96)
		must(tft.DrawLine(x0, y0, x1, y1, display.TFTWhite)) // Line, (x0, y0, x1, y1, color) → error
	}
	must(tft.FillRect(92, 44, 4, 20, display.TFTCyan)) // Fill rectangle, (x, y, w, h, color) → error
	must(tft.FillRect(92, 60, 12, 4, display.TFTCyan)) // Fill rectangle, (x, y, w, h, color) → error
}

func main() {
	must(machine.SPI0.Configure(machine.SPIConfig{
		SCK:       machine.GP18,
		SDO:       machine.GP19,
		SDI:       machine.GP16,
		Frequency: 10_000_000,
		Mode:      0,
	}))
	dc := connection.NewGpioOutputPin(machine.GP20)                                                                               // Create D/C# pin, (pin=GP20) → *GpioOutputPin
	res := connection.NewGpioOutputPin(machine.GP21)                                                                              // Create RES# pin, (pin=GP21) → *GpioOutputPin
	bl := connection.NewGpioOutputPin(machine.GP22)                                                                               // Create backlight pin, (pin=GP22) → *GpioOutputPin
	conn, err := connection.NewDisplayConnectionHardwareSPI(machine.SPI0, machine.GP17, dc, res, nil, connection.WireModeSimplex) // Create display connection, (spi, cs, dc, res, busy=nil, wireMode)
	must(err)
	must(conn.SetBacklightPin(bl))                               // Attach backlight, (pin) → error
	tft, err := display.NewGC9A01Full(conn, 0, true, true, true) // Create GC9A01 driver, (conn, rotation, mirrorX, invert, bgr) → (*GC9A01Full, error)
	must(err)

	start := time.Now()
	must(tft.Fill(display.TFTBlack)) // Fill screen, (color) → error
	println("full-screen fill:", time.Since(start).Milliseconds(), "ms")

	for rotation := 0; rotation < 4; rotation++ {
		must(tft.SetRotation(rotation)) // Orientation, (rotation 0..3) → error
		face(tft)
		oldX, oldY := 120, 120
		// 0 % is at -135 degrees from 12 o'clock, 100 % at +135 degrees
		for i := 0; i <= 180; i++ {
			step := i
			if i > 90 {
				step = 180 - i
			}
			x, y := point(225+3*step, 54)
			must(tft.DrawLine(120, 120, oldX, oldY, display.TFTBlack)) // Line, (x0, y0, x1, y1, color) → error
			must(tft.DrawLine(120, 120, x, y, display.TFTWhite))       // Line, (x0, y0, x1, y1, color) → error
			oldX, oldY = x, y
			disc(tft, 6, display.TFTRed)
			time.Sleep(10 * time.Millisecond)
		}
		time.Sleep(time.Second)
	}

	must(tft.Sleep()) // Sleep, () → error
}
