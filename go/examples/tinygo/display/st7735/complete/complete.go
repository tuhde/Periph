//go:build tinygo

// ST7735 complete example — TinyGo / Raspberry Pi Pico W.
//
// 1.8" 128 x 160 TFT module. Every method of the Full driver.
// Wiring: SDA=GP19 (SPI0 TX), SCL=GP18, CS=GP17, DC=GP20, RES=GP21, BL=GP22.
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
		Frequency: 15_000_000,
		Mode:      0,
	}))
	dc := connection.NewGpioOutputPin(machine.GP20)                                                                               // Create D/C# pin, (pin=GP20) → *GpioOutputPin
	res := connection.NewGpioOutputPin(machine.GP21)                                                                              // Create RES# pin, (pin=GP21) → *GpioOutputPin
	bl := connection.NewGpioOutputPin(machine.GP22)                                                                               // Create backlight pin, (pin=GP22) → *GpioOutputPin
	conn, err := connection.NewDisplayConnectionHardwareSPI(machine.SPI0, machine.GP17, dc, res, nil, connection.WireModeSimplex) // Create display connection, (spi, cs, dc, res, busy=nil, wireMode)
	must(err)
	must(conn.SetBacklightPin(bl))                                   // Attach backlight, (pin) → error
	tft, err := display.NewST7735Full(conn, display.ST7735Options{}) // Create ST7735 driver, (conn, ST7735Options{Panel, Rotation, Width, Height, XOffset, YOffset, Invert, BGR}) → (*ST7735Full, error)
	must(err)

	fmt.Println(tft.Width(), "x", tft.Height())        // Logical size, () → int
	must(tft.Fill(display.TFTBlack))                   // Fill screen, (color) → error
	must(tft.FillRect(10, 10, 50, 30, display.TFTRed)) // Fill rectangle, (x, y, w, h, color) → error
	// clipped to the screen; fully off screen sends nothing
	must(tft.DrawPixel(5, 5, display.TFTWhite))          // Set one pixel, (x, y, color) → error
	must(tft.DrawHLine(0, 45, 128, display.TFTYellow))   // Horizontal line, (x, y, length, color) → error
	must(tft.DrawVLine(64, 0, 160, display.TFTCyan))     // Vertical line, (x, y, length, color) → error
	must(tft.DrawLine(0, 0, 127, 159, display.TFTGreen)) // Line, (x0, y0, x1, y1, color) → error
	// Bresenham, straight runs are sent as one window
	must(tft.DrawRect(40, 55, 48, 36, display.TFTMagenta, false)) // Rectangle, (x, y, w, h, color, fill) → error
	orange := display.TFTColor565(255, 128, 0)                    // Pack RGB888, (r, g, b) → uint16 RGB565
	must(tft.DrawRect(48, 62, 32, 22, orange, true))              // Filled rectangle, (x, y, w, h, color, fill) → error

	sprite := make([]uint16, 256)
	for i := range sprite {
		sprite[i] = display.TFTBlue
		if (i/16+i%16)&1 != 0 {
			sprite[i] = display.TFTWhite
		}
	}
	must(tft.Blit16(10, 100, 16, 16, sprite)) // Copy bitmap, (x, y, w, h, pixels) → error
	// Blit() takes big-endian bytes
	must(tft.Blit(30, 100, 2, 2, []byte{0xF8, 0x00, 0x07, 0xE0, 0x00, 0x1F, 0xFF, 0xFF})) // Copy bitmap, (x, y, w, h, data) → error

	row := make([]uint16, 100)
	for x := range row {
		row[x] = display.TFTColor565(uint8(x*2), uint8(x*2), uint8(x*2))
	}
	must(tft.BeginPixels(14, 130, 100, 16)) // Open memory write, (x, y, w, h) → error
	// window must lie inside the screen
	for i := 0; i < 15; i++ {
		must(tft.WritePixels16(row)) // Append pixels, (pixels) → error
	}
	must(tft.WritePixels(make([]byte, 200))) // Append pixels, (data) → error
	must(tft.EndPixels())                    // Close memory write, () → error
	time.Sleep(2 * time.Second)

	must(tft.SetRotation(1)) // Orientation, (rotation 0..3) → error
	// MADCTL; the screen is not redrawn
	must(tft.FillRect(0, 0, 40, 20, display.TFTRed)) // Fill rectangle, (x, y, w, h, color) → error
	must(tft.SetRotation(0))                         // Orientation, (rotation 0..3) → error
	must(tft.SetColorOrder(false))                   // Colour order, (bgr) → error
	time.Sleep(time.Second)
	must(tft.SetColorOrder(true)) // Colour order, (bgr) → error
	must(tft.SetInversion(true))  // Inversion, (on) → error
	time.Sleep(time.Second)
	must(tft.SetInversion(false)) // Inversion, (on) → error

	must(tft.SetScrollArea(20, 20)) // Scroll areas, (top, bottom) → error
	// fixed rows at top and bottom; rotation 0 only
	for offset := 0; offset <= 120; offset += 2 {
		must(tft.Scroll(offset)) // Scroll, (offset) → error
		time.Sleep(10 * time.Millisecond)
	}
	must(tft.ScrollOff()) // Leave scroll mode, () → error

	must(tft.SetPartialArea(40, 119)) // Partial area, (firstRow, lastRow) → error
	time.Sleep(time.Second)
	must(tft.PartialOff())  // Normal mode, () → error
	must(tft.SetIdle(true)) // Idle mode (8 colours), (on) → error
	time.Sleep(time.Second)
	must(tft.SetIdle(false))           // Idle mode (8 colours), (on) → error
	must(tft.SetTearing(true, false))  // TE output, (on, hblank) → error
	must(tft.SetTearing(false, false)) // TE output, (on, hblank) → error
	must(tft.SetGammaCurve(2))         // Gamma curve, (curve 1..4) → error
	must(tft.SetGammaCurve(1))         // Gamma curve, (curve 1..4) → error

	must(tft.SetFrameRate(1, 44, 45)) // Frame rate, (rtna 0..15, front, back) → error
	// 1 = about 80 Hz at 160 lines
	must(tft.SetInversionControl(true, true, true)) // Inversion type, (normal, idle, partial) → error
	// true = column inversion, false = dot inversion
	must(tft.SetPowerControl(5, 2, 2)) // Analog supply, (avdd 0..7, vrhp 0..31, vrhn 0..31) → error
	must(tft.SetGateVoltage(3, 1, 1))  // Gate voltages, (vgh25 0..3, vgl 0..3, vgh 0..2) → error
	must(tft.SetVCOM(14))              // VCOM, (code 0..63) → error
	positive := [16]byte{0x02, 0x1C, 0x07, 0x12, 0x37, 0x32, 0x29, 0x2D, 0x29, 0x25, 0x2B, 0x39, 0x00, 0x01, 0x03, 0x10}
	negative := [16]byte{0x03, 0x1D, 0x07, 0x06, 0x2E, 0x2C, 0x29, 0x2D, 0x2E, 0x2E, 0x37, 0x3F, 0x00, 0x00, 0x02, 0x10}
	must(tft.SetGammaTable(positive, negative)) // Gamma tables, (positive 16 B, negative 16 B) → error

	if id, err := tft.ReadID(); err == nil { // Read ID bytes, () → ([3]byte, error)
		fmt.Printf("ID % X\n", id)
	} else {
		fmt.Println("ReadID needs a half-duplex wire mode:", err)
	}

	must(tft.DisplayOff())           // Blank display, () → error
	must(tft.DisplayOn())            // Show display, () → error
	must(tft.SetBacklight(false))    // Backlight, (on) → error
	must(tft.SetBacklight(true))     // Backlight, (on) → error
	must(tft.SendCommand(0x13, nil)) // Raw command, (cmd, params) → error
	must(tft.Sleep())                // Sleep, () → error
	time.Sleep(time.Second)
	must(tft.Wake()) // Wake, () → error
}
