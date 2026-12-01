//go:build linux && !tinygo

// BU9796 hardware test — Linux host.
package main

import (
	"fmt"
	"os"
	"strconv"

	"github.com/tuhde/Periph/go/periph/chips/display"
	"github.com/tuhde/Periph/go/periph/connection"
)

func envOr(k, def string) string {
	if v := os.Getenv(k); v != "" {
		return v
	}
	return def
}

var passed, failed int

func check(label string, cond bool) {
	if cond {
		fmt.Println("PASS", label)
		passed++
	} else {
		fmt.Println("FAIL", label)
		failed++
	}
}

func must(err error) {
	if err != nil {
		fmt.Fprintln(os.Stderr, "error:", err)
		os.Exit(2)
	}
}

func done() {
	fmt.Printf("===DONE: %d passed, %d failed===\n", passed, failed)
	if failed > 0 {
		os.Exit(1)
	}
}

func main() {
	bus, err := strconv.Atoi(envOr("I2C_BUS", "1"))
	must(err)

	addr, err := strconv.ParseUint(envOr("I2C_ADDR", "0x3E"), 0, 8)
	must(err)

	conn, err := connection.NewI2CConnection(bus, uint8(addr), nil, nil)
	must(err)
	defer conn.Close()

	lcd := display.NewBU9796Minimal(conn)
	check("init", lcd.Init() == nil)
	ok := lcd.SetSegment(0, 0, true) == nil && lcd.SetSegment(14, 7, true) == nil &&
		lcd.WriteRaw(5, []byte{0xFF, 0x81}) == nil && lcd.Update() == nil && lcd.Clear() == nil
	check("write_segments", ok)

	full := display.NewBU9796Full(conn)
	must(full.Init())
	reg := func(which int) uint8 {
		v, err := full.ReadRegister(which)
		must(err)
		return v
	}
	check("reg2_display_on", reg(2)&0x04 != 0)
	check("reg2_fixed_bits", reg(2)&0x30 == 0x20)

	must(full.SetContrast(17))
	check("reg1_evr", reg(1)&0x1F == 17)
	must(full.SetContrast(0))
	check("reg1_evr_zero", reg(1)&0x1F == 0)

	must(full.SetDuty(false))
	dutyQuarter := reg(1)&0x40 != 0
	must(full.SetDuty(true))
	check("reg1_duty", dutyQuarter && reg(1)&0x40 == 0)

	must(full.SetFrameRate(233))
	check("reg1_frsel", reg(1)&0x80 != 0)
	must(full.SetFrameRate(50))
	check("reg2_frame_frequency", reg(2)>>6 == 3 && reg(1)&0x80 == 0)
	must(full.SetFrameRate(80))

	must(full.AllPixels(display.BU9796PixelsOn))
	check("reg2_apon", reg(2)&0x03 == 0x02)
	must(full.AllPixels(display.BU9796PixelsOff))
	check("reg2_apoff", reg(2)&0x03 == 0x01)
	must(full.AllPixels(display.BU9796PixelsNormal))
	check("reg2_normal", reg(2)&0x03 == 0)

	must(full.SetInversion(true))
	line := reg(2) & 0x08
	must(full.SetInversion(false))
	check("reg2_waveform_toggles", line != reg(2)&0x08)

	must(full.DisplayOff())
	check("reg2_display_off", reg(2)&0x04 == 0)
	must(full.DisplayOn())

	must(full.SetSegment(4, 3, true))
	on, _ := full.GetPixel(4, 3)
	off, _ := full.GetPixel(4, 2)
	check("get_pixel", on && !off)

	must(full.SoftwareReset())
	check("software_reset_display_off", reg(2)&0x04 == 0)
	must(full.Update())
	must(full.DisplayOn())
	check("display_on_after_reset", reg(2)&0x04 != 0)
	must(full.DisplayOff())

	done()
}
