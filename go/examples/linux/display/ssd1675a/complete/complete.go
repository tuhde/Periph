//go:build linux && !tinygo

// SSD1675A complete example — Linux host (Raspberry Pi).
//
// SSD1675A / IL3897 e-paper panel (160 x 296). Each refresh blocks for several seconds.
// Wiring: DIN=GPIO10 (SPI0 MOSI), CLK=GPIO11, CS=GPIO8 (CE0), DC=GPIO25, RST=GPIO17, BUSY=GPIO24.
// CS# is framed by the kernel spidev driver, so it is released between a command and its data.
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
	busy, err := connection.NewGpioInputPin(24) // Create BUSY pin, (line=24) → (*GpioInputPin, error)
	must(err)
	conn, err := connection.NewDisplayConnectionHardwareSPI(0, 0, 4_000_000, dc, res, busy, connection.WireModeSimplex) // Create display connection, (bus, device, speedHz, dc, res, busy, wireMode)
	must(err)
	conn.SetResetTiming(10*time.Millisecond, 10*time.Millisecond)       // Set reset timing, (pulse, settle)
	epd, err := display.NewSSD1675AFull(conn, 160, 296, 30*time.Second) // Create SSD1675A driver, (conn, width=160, height=296, busyTimeout) → (*SSD1675AFull, error)
	must(err)
	epd.Clear(display.SSD1675AWhite) // Fill framebuffer, (color)
	// B/W plane white, red plane empty
	epd.SetPixel(5, 5, display.SSD1675ABlack) // Set one pixel, (x, y, color)
	// clears the B/W bit for that pixel
	epd.DrawRect(20, 20, 100, 60, display.SSD1675ARed, true) // Draw rectangle, (x, y, w, h, color, fill)
	// filled red block, allocates the red plane
	epd.DrawLine(0, 0, 159, 295, display.SSD1675ABlack) // Draw line, (x0, y0, x1, y1, color)
	// Bresenham diagonal
	epd.Blit(130, 20, []byte{0xFF, 0x81, 0x81, 0xFF}, 8, 4, display.SSD1675ABlack) // Copy 1-bpp bitmap, (x, y, data, w, h, color)
	// 8 x 4 box, MSB first
	colour := epd.GetPixel(30, 30) // Read framebuffer pixel, (x, y) → uint8
	// red here
	must(epd.SetFlip(false, false)) // Mirror output, (horizontal, vertical) → error
	// data entry X+/Y+, the default orientation
	epd.SetTemperature(25) // Set OTP waveform temperature, (celsius °C)
	// host value, written to the temperature register (0x1A) before each update
	must(epd.Show()) // Refresh panel, () → error
	// writes both planes, updates, waits for BUSY
	epd.DrawRect(40, 40, 80, 40, display.SSD1675ABlack, true) // Draw rectangle, (x, y, w, h, color, fill)
	// changes the framebuffer only
	must(epd.ShowRegion(40, 40, 80, 40)) // Write a RAM window and refresh, (x, y, w, h) → error
	// less SPI traffic, same refresh time
	must(epd.Refresh()) // Update from RAM, () → error
	// re-runs the update without writing RAM
	must(epd.WaitBusy(time.Second)) // Wait for BUSY low, (timeout) → error
	// error when BUSY stays high

	// The settings below are not followed by a refresh: voltages and waveforms are
	// panel specific, and Wake restores the initialisation values.
	must(epd.SetGateScan(false, false, false, 0)) // Set gate scan order, (gd, sm, tb, start) → error
	// driver output control B[2:0] = 0
	must(epd.SetGateVoltage(21)) // Set VGH, (volts 10–21 V) → error
	// 0.5 V steps
	must(epd.SetSourceVoltage(15, 5, -15)) // Set source voltages, (vsh1 V, vsh2 V, vsl V) → error
	// the power-on values
	must(epd.SetVcom(-2)) // Set VCOM, (volts -0.2 – -3.0 V) → error
	// 0.1 V steps
	must(epd.SetBorder(0x05)) // Set border waveform, (value) → error
	// border follows the white LUT
	must(epd.SetSoftStart(0x8B, 0x9C, 0x96, 0x0F)) // Set booster soft start, (a, b, c, d) → error
	// the power-on values
	epd.UseExternalSensor(false) // Select temperature source, (enabled)
	// false: host temperature; true: I2C sensor on TSCL/TSDA
	must(epd.SetFrameTiming(48, 10)) // Set frame timing, (dummyLines, gateWidth) → error
	// power-on values: 50 Hz at 296 lines
	epd.UseOTPWaveform() // Use the OTP waveform, ()
	// back to the waveform selected by the temperature
	must(epd.WriteLUT(make([]byte, 70))) // Load a user waveform, (lut 70 or 76 bytes) → error
	// placeholder: use the panel maker's table
	must(epd.SendCommand(0x7F, nil)) // Send raw command, (command, data) → error
	// NOP
	must(epd.Sleep(false)) // Enter deep sleep, (retainRAM) → error
	// mode 2: RAM content is lost
	must(epd.Wake()) // Reset and re-initialise, () → error
	// framebuffer kept, OTP waveform restored
	must(epd.Sleep(true)) // Enter deep sleep, (retainRAM) → error
	// leave the controller powered down
	fmt.Println("colour", colour, "size", epd.Width(), "x", epd.Height())
	must(conn.Close())
}
