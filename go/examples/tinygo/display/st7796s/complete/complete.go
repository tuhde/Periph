//go:build tinygo

// ST7796S complete example — TinyGo / Raspberry Pi Pico W.
//
// 320 x 480 TFT module. Every method of the Full driver.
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
	must(conn.SetBacklightPin(bl))                                 // Attach backlight, (pin) → error
	tft, err := display.NewST7796SFull(conn, 0, true, false, true) // Create ST7796S driver, (conn, rotation, mirrorX, invert, bgr) → (*ST7796SFull, error)
	must(err)

	fmt.Println(tft.Width(), "x", tft.Height())        // Logical size, () → int
	must(tft.Fill(display.TFTBlack))                   // Fill screen, (color) → error
	must(tft.FillRect(10, 10, 60, 40, display.TFTRed)) // Fill rectangle, (x, y, w, h, color) → error
	// clipped to the screen; fully off screen sends nothing
	must(tft.DrawPixel(5, 5, display.TFTWhite))          // Set one pixel, (x, y, color) → error
	must(tft.DrawHLine(0, 60, 320, display.TFTYellow))   // Horizontal line, (x, y, length, color) → error
	must(tft.DrawVLine(160, 0, 480, display.TFTCyan))    // Vertical line, (x, y, length, color) → error
	must(tft.DrawLine(0, 0, 319, 479, display.TFTGreen)) // Line, (x0, y0, x1, y1, color) → error
	// Bresenham, straight runs are sent as one window
	must(tft.DrawRect(80, 80, 80, 60, display.TFTMagenta, false)) // Rectangle, (x, y, w, h, color, fill) → error
	orange := display.TFTColor565(255, 128, 0)                    // Pack RGB888, (r, g, b) → uint16 RGB565
	must(tft.DrawRect(90, 90, 60, 40, orange, true))              // Filled rectangle, (x, y, w, h, color, fill) → error

	sprite := make([]uint16, 256)
	for i := range sprite {
		sprite[i] = display.TFTBlue
		if (i/16+i%16)&1 != 0 {
			sprite[i] = display.TFTWhite
		}
	}
	must(tft.Blit16(20, 200, 16, 16, sprite)) // Copy bitmap, (x, y, w, h, pixels) → error
	// Blit() takes big-endian bytes
	must(tft.Blit(40, 200, 2, 2, []byte{0xF8, 0x00, 0x07, 0xE0, 0x00, 0x1F, 0xFF, 0xFF})) // Copy bitmap, (x, y, w, h, data) → error

	row := make([]uint16, 120)
	for x := range row {
		row[x] = display.TFTColor565(uint8(x*2), uint8(x*2), uint8(x*2))
	}
	must(tft.BeginPixels(60, 240, 120, 16)) // Open memory write, (x, y, w, h) → error
	// window must lie inside the screen
	for i := 0; i < 15; i++ {
		must(tft.WritePixels16(row)) // Append pixels, (pixels) → error
	}
	must(tft.WritePixels(make([]byte, 240))) // Append pixels, (data) → error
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
	for offset := 0; offset <= 440; offset += 4 {
		must(tft.Scroll(offset)) // Scroll, (offset) → error
		time.Sleep(10 * time.Millisecond)
	}
	must(tft.ScrollOff()) // Leave scroll mode, () → error

	must(tft.SetPartialArea(120, 359)) // Partial area, (firstRow, lastRow) → error
	time.Sleep(time.Second)
	must(tft.PartialOff())  // Normal mode, () → error
	must(tft.SetIdle(true)) // Idle mode (8 colours), (on) → error
	time.Sleep(time.Second)
	must(tft.SetIdle(false))                     // Idle mode (8 colours), (on) → error
	must(tft.SetTearing(true, false))            // TE output, (on, hblank) → error
	must(tft.SetTearing(false, false))           // TE output, (on, hblank) → error
	if err := tft.SetGammaCurve(1); err != nil { // Gamma curve, (curve) → error
		println(err.Error()) // not supported: the ST7796S has no gamma curves
	}

	must(tft.SetBrightness(128)) // Display brightness, (value 0..255) → error
	// only visible if the backlight is driven from the PWM output
	must(tft.SetContentAdaptive(1))   // Adaptive brightness, (mode 0..3) → error
	must(tft.SetFrameRate(10, 16, 0)) // Frame rate, (frs 0..15, rtna 0..31, diva 0..3) → error
	// 60 Hz; unlocks and locks the command set
	must(tft.SetDotInversion(1))    // Drive inversion, (dots 0, 1, 2) → error
	must(tft.SetPowerControl(6))    // Grayscale voltage, (vrh 0..39) → error
	must(tft.SetGateVoltages(2, 5)) // Gate voltages, (vghs 0..7, vgls 0..7) → error
	must(tft.SetVCOM(24))           // VCOM level, (vcmp 0..63) → error
	must(tft.SetVCOMOffset(0))      // VCOM offset, (offset -32..31) → error
	positive := [14]byte{0xF0, 0x09, 0x0B, 0x06, 0x04, 0x15, 0x2F, 0x54, 0x42, 0x3C, 0x17, 0x14, 0x18, 0x1B}
	negative := [14]byte{0xE0, 0x09, 0x0B, 0x06, 0x04, 0x03, 0x2B, 0x43, 0x42, 0x3B, 0x16, 0x14, 0x17, 0x1B}
	must(tft.SetGammaTable(positive, negative)) // Gamma tables, (positive 14 B, negative 14 B) → error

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
