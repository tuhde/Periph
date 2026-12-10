//go:build linux && !tinygo

// SH1107 minimal example — Linux host.
//
// 1.5" 128 x 128 OLED module (SH1107) on /dev/i2c-N. Wiring: SDA=GPIO2, SCL=GPIO3 (Raspberry Pi), VCC = 3V3;
// address 0x3C (SA0 = VSS) or 0x3D (SA0 = VDD1). Minimal use: a border and a diagonal on the 128 x 128 panel.
package main

import (
	"os"
	"strconv"

	"github.com/tuhde/Periph/go/periph/chips/display"
	"github.com/tuhde/Periph/go/periph/connection"
)

func main() {
	bus, err := strconv.Atoi(envOr("I2C_BUS", "1"))
	if err != nil {
		panic(err)
	}
	addr, err := strconv.ParseUint(envOr("I2C_ADDR", "0x3C"), 0, 8)
	if err != nil {
		panic(err)
	}

	conn, err := connection.NewI2CConnection(bus, uint8(addr), nil, nil) // Create I2C connection, (bus=1, addr=0x3C) → (*I2CConnection, error)
	if err != nil {
		panic(err)
	}
	defer conn.Close()

	lcd, err := display.NewSH1107Minimal(conn, 0, 0, true) // Create SH1107 driver, (conn, width=128, height=128, internalDCDC=true) → (*SH1107Minimal, error)
	if err != nil {
		panic(err)
	}

	lcd.Clear() // Clear framebuffer, ()
	for x := 0; x < 128; x++ {
		lcd.SetPixel(x, 0, true)   // Set pixel, (x 0..127, y 0..127, on)
		lcd.SetPixel(x, 127, true) // Set pixel, (x 0..127, y 0..127, on)
		lcd.SetPixel(x, x/2, true) // Set pixel, (x 0..127, y 0..127, on)
	}
	for y := 0; y < 128; y++ {
		lcd.SetPixel(0, y, true)   // Set pixel, (x 0..127, y 0..127, on)
		lcd.SetPixel(127, y, true) // Set pixel, (x 0..127, y 0..127, on)
	}
	if err := lcd.Show(); err != nil { // Send framebuffer to the display, () → error
		panic(err)
	}
}

func envOr(k, def string) string {
	if v, ok := os.LookupEnv(k); ok {
		return v
	}
	return def
}
