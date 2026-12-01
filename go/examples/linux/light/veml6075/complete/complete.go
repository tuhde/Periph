//go:build linux && !tinygo

// VEML6075 complete example — Linux host.
//
// Exercises every method of VEML6075Full — UV index and raw channels,
// compensation channels, irradiance, integration time, dynamic setting,
// shutdown, active force, coefficients and device ID.
package main

import (
	"fmt"
	"os"
	"strconv"
	"time"

	"github.com/tuhde/Periph/go/periph/chips/light"
	"github.com/tuhde/Periph/go/periph/connection"
)

func must(err error) {
	if err != nil {
		panic(err)
	}
}

func show(a ...interface{}) { fmt.Println(a...) }

func envOr(k, def string) string {
	if v, ok := os.LookupEnv(k); ok {
		return v
	}
	return def
}

func main() {
	bus, err := strconv.Atoi(envOr("I2C_BUS", "1"))
	must(err)

	conn, err := connection.NewI2CConnection(bus, light.VEML6075I2CAddress, nil, nil) // Create I2C connection, (bus=1, addr=0x10) → (*I2CConnection, error)
	must(err)
	defer conn.Close()

	sensor, err := light.NewVEML6075Full(conn) // Create VEML6075 Full driver, (conn) → (*VEML6075Full, error)
	must(err)
	// checks ID 0x0026 (mask 0x0FFF), 100 ms, continuous, powered on

	id, err := sensor.DeviceID() // Read the ID register, () → (uint16, error)
	must(err)
	// low byte 0x26 for the VEML6075
	show("id", id)
	r, err := sensor.Read() // Read UV, () → (VEML6075Reading, error)
	must(err)
	// raw UVA/UVB counts and the compensated UV index
	show("read", r.UVA, r.UVB, r.UVIndex)
	uva, err := sensor.ReadUVA() // Read raw UVA, () → (uint16 counts, error)
	must(err)
	// UVA_DATA, 0–65535
	uvb, err := sensor.ReadUVB() // Read raw UVB, () → (uint16 counts, error)
	must(err)
	// UVB_DATA, 0–65535
	show("uva", uva, "uvb", uvb)
	comp1, comp2, err := sensor.ReadComp() // Read compensation, () → (uvcomp1, uvcomp2 uint16, error)
	must(err)
	// visible and infrared response
	show("comp", comp1, comp2)
	all, err := sensor.ReadAll() // Read all channels, () → (VEML6075Channels, error)
	must(err)
	// the four raw counts
	show("all", all.UVA, all.UVB, all.UVComp1, all.UVComp2)
	uvi, err := sensor.ReadUVIndex() // Read UV index, () → (float32, error)
	must(err)
	// visible/IR contribution subtracted
	show("uv_index", uvi)
	uvaW, err := sensor.ReadUVAIrradiance() // Read UVA irradiance, () → (float32 W/m², error)
	must(err)
	// 0.93 counts per µW/cm² at 50 ms, uncompensated
	uvbW, err := sensor.ReadUVBIrradiance() // Read UVB irradiance, () → (float32 W/m², error)
	must(err)
	// 2.1 counts per µW/cm² at 50 ms, uncompensated
	show("uva_w_m2", uvaW, "uvb_w_m2", uvbW)

	must(sensor.SetIntegrationTime(200)) // Integration time, (milliseconds 50/100/200/400/800) → error
	// longer = more counts per µW/cm²; ErrVEML6075Argument for other values
	ms, err := sensor.GetIntegrationTime() // Integration time, () → (uint16 ms, error)
	must(err)
	// read back from UV_CONF
	show("integration_ms", ms)
	must(sensor.SetHighDynamic(true)) // Dynamic setting, (on) → error
	// HD = 1 extends the range
	must(sensor.SetHighDynamic(false)) // Dynamic setting, (on) → error
	// back to the normal dynamic setting
	time.Sleep(250 * time.Millisecond)

	must(sensor.Shutdown()) // Shut down, () → error
	// SD = 1, 0.8 µA, last results kept
	must(sensor.PowerOn()) // Power on, () → error
	// SD = 0; wait one integration time
	time.Sleep(250 * time.Millisecond)

	must(sensor.SetActiveForce(true)) // Active-force mode, (on) → error
	// measure only on trigger
	ch, err := sensor.Trigger() // Trigger, () → (VEML6075Channels, error)
	must(err)
	// one measurement, waits one integration time
	show("triggered", ch.UVA, ch.UVB, ch.UVComp1, ch.UVComp2)
	must(sensor.SetActiveForce(false)) // Active-force mode, (on) → error
	// back to continuous measurement

	sensor.SetCompensationCoefficients(2.22, 1.33, 2.95, 1.74, 0.001461, 0.002591)
	// UV-index coefficients, (a, b, c, d, uvaResponse, uvbResponse)
	// defaults for the open-air sensor at 100 ms
}
