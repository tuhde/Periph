//go:build tinygo

// IL3820 complete example — TinyGo / Raspberry Pi Pico W.
//
// IL3820 e-paper panel (128 x 296, believed). Each refresh blocks for several seconds.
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
		Frequency: 4_000_000,
		Mode:      0,
	}))
	dc := connection.NewGpioOutputPin(machine.GP20)                                                                                // Create D/C# pin, (pin=GP20) → *GpioOutputPin
	res := connection.NewGpioOutputPin(machine.GP21)                                                                               // Create RES# pin, (pin=GP21) → *GpioOutputPin
	busy := connection.NewGpioInputPin(machine.GP22)                                                                               // Create BUSY pin, (pin=GP22) → *GpioInputPin
	conn, err := connection.NewDisplayConnectionHardwareSPI(machine.SPI0, machine.GP17, dc, res, busy, connection.WireModeSimplex) // Create display connection, (spi, cs, dc, res, busy, wireMode)
	must(err)
	conn.SetResetTiming(10*time.Millisecond, 10*time.Millisecond)     // Set reset timing, (pulse, settle)
	epd, err := display.NewIL3820Full(conn, 128, 296, 30*time.Second) // Create IL3820 driver, (conn, width=240, height=320, busyTimeout) → (*IL3820Full, error)
	must(err)
	epd.Clear(display.IL3820White) // Fill framebuffer, (color)
	// whole framebuffer white
	epd.SetPixel(5, 5, display.IL3820Black) // Set one pixel, (x, y, color)
	// clears the bit for that pixel
	epd.DrawRect(20, 20, 80, 60, display.IL3820Black, true) // Draw rectangle, (x, y, w, h, color, fill)
	// filled black block
	epd.DrawLine(0, 0, 127, 295, display.IL3820Black) // Draw line, (x0, y0, x1, y1, color)
	// Bresenham diagonal
	epd.Blit(100, 20, []byte{0xFF, 0x81, 0x81, 0xFF}, 8, 4, display.IL3820Black) // Copy 1-bpp bitmap, (x, y, data, w, h, color)
	// 8 x 4 box, MSB first
	colour := epd.GetPixel(30, 30) // Read framebuffer pixel, (x, y) → uint8
	// black here
	must(epd.SetFlip(false, false)) // Mirror output, (horizontal, vertical) → error
	// data entry X+/Y+, the default orientation
	epd.SetTemperature(25) // Set OTP waveform temperature, (celsius °C)
	// host value, written to the temperature register (0x1A) before each update
	must(epd.Show()) // Refresh panel, () → error
	// writes the RAM, updates, waits for BUSY, syncs the history buffer
	epd.DrawRect(40, 40, 80, 40, display.IL3820Black, true) // Draw rectangle, (x, y, w, h, color, fill)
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
	must(epd.SetGateVoltage(22, -20)) // Set VGH and VGL, (vgh 15–22 V, vgl -15 – -20 V) → error
	// the power-on values, 0.5 V steps
	must(epd.SetSourceVoltage(15)) // Set VSH = -VSL, (volts 10–17 V) → error
	// the power-on value
	must(epd.SetVcom(0x55)) // Set VCOM, (code) → error
	// raw register value, the datasheet has no code table
	must(epd.SetBorder(0x33)) // Set border waveform, (value) → error
	// border stays in the white state
	must(epd.SetSoftStart(0xCF, 0xCE, 0x8D)) // Set booster soft start, (a, b, c) → error
	// the power-on values
	epd.UseExternalSensor(false) // Select temperature source, (enabled)
	// false: host temperature; true: I2C sensor on TSCL/TSDA (0x1D)
	epd.SetInitialDisplay(true) // Include the initial display stage, (enabled)
	// true: full-screen flash first (0xFF); false: differential update (0xF7)
	must(epd.SetInitialUpdate(1, false, 0)) // Display update control 1, (option 0–3, bypass, bypassValue) → error
	// power-on value: GS0 -> GS1
	must(epd.SetFrameTiming(2, 8)) // Set frame timing, (dummyLines, gateWidth) → error
	// power-on values
	must(epd.SetNonOverlap(10)) // Set gate/source non-overlap, (clocks 4–28) → error
	// power-on value
	epd.UseOTPWaveform() // Use the OTP waveform, ()
	// back to the waveform selected by the temperature
	must(epd.WriteLUT(make([]byte, 30))) // Load a user waveform, (lut 30 bytes) → error
	// placeholder: use the panel maker's table
	must(epd.SendCommand(0xFF, nil)) // Send raw command, (command, data) → error
	// NOP
	must(epd.Sleep()) // Enter deep sleep (RAM lost), () → error
	// RAM content is lost
	must(epd.Wake()) // Reset and re-initialise, () → error
	// framebuffer kept, OTP waveform restored
	must(epd.Sleep()) // Enter deep sleep (RAM lost), () → error
	// leave the controller powered down
	fmt.Println("colour", colour, "size", epd.Width(), "x", epd.Height())
	must(conn.Close())
}
