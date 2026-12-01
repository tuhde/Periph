//go:build linux && !tinygo

// VEML6075 demo example — Linux host.
//
// UV-index monitor: prints the device ID and settings, reads UVA, UVB, the
// compensation channels and the UV index every second for 20 s with a risk
// band, steps through the integration times 50–800 ms, toggles the
// high-dynamic setting, shows shutdown and wake-up, takes on-demand
// measurements in active-force mode, prints the UVA/UVB irradiance in W/m²
// and overrides the UV-index coefficients.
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

func riskBand(uvIndex float32) string {
	switch {
	case uvIndex < 3:
		return "low"
	case uvIndex < 6:
		return "moderate"
	case uvIndex < 8:
		return "high"
	case uvIndex < 11:
		return "very high"
	default:
		return "extreme"
	}
}

func main() {
	bus, err := strconv.Atoi(envOr("I2C_BUS", "1"))
	must(err)

	conn, err := connection.NewI2CConnection(bus, light.VEML6075I2CAddress, nil, nil) // Create I2C connection, (bus=1, addr=0x10) → (*I2CConnection, error)
	must(err)
	defer conn.Close()

	sensor, err := light.NewVEML6075Full(conn) // Create VEML6075 Full driver, (conn) → (*VEML6075Full, error)
	must(err)

	id, err := sensor.DeviceID() // Read the ID register, () → (uint16, error)
	must(err)
	ms, err := sensor.GetIntegrationTime() // Integration time, () → (uint16 ms, error)
	must(err)
	show("id", id, "integration_ms", ms)

	// --- UV-index monitor ---
	// Take the sensor outside or hold it under a UV lamp: UVA and UVB rise
	// with the UV light, the compensation channels follow visible and
	// infrared light and are subtracted before the UV index is computed.
	for i := 0; i < 20; i++ {
		r, err := sensor.Read() // Read UV, () → (VEML6075Reading, error)
		must(err)
		comp1, comp2, err := sensor.ReadComp() // Read compensation, () → (uvcomp1, uvcomp2, error)
		must(err)
		show("uva", r.UVA, "uvb", r.UVB, "comp", comp1, comp2, "uv_index", r.UVIndex, riskBand(r.UVIndex))
		time.Sleep(time.Second)
	}

	// --- Integration times ---
	// The counts scale with the integration time; the UV index stays the
	// same because the driver scales the responses with it.
	for _, it := range []uint16{50, 100, 200, 400, 800} {
		must(sensor.SetIntegrationTime(it)) // Integration time, (milliseconds) → error
		time.Sleep(time.Duration(it) * 6 / 5 * time.Millisecond)
		all, err := sensor.ReadAll() // Read all channels, () → (VEML6075Channels, error)
		must(err)
		uvi, err := sensor.ReadUVIndex() // Read UV index, () → (float32, error)
		must(err)
		show("integration_ms", it, "uva", all.UVA, "uvb", all.UVB, "uv_index", uvi)
	}
	must(sensor.SetIntegrationTime(100))

	// --- Dynamic setting ---
	// The high dynamic setting extends the range for bright sunlight.
	for _, hd := range []bool{true, false} {
		must(sensor.SetHighDynamic(hd)) // Dynamic setting, (on) → error
		time.Sleep(150 * time.Millisecond)
		uva, err := sensor.ReadUVA() // Read raw UVA, () → (uint16 counts, error)
		must(err)
		uvb, err := sensor.ReadUVB() // Read raw UVB, () → (uint16 counts, error)
		must(err)
		show("hd", hd, "uva", uva, "uvb", uvb)
	}

	// --- Shutdown and wake-up ---
	// In shutdown the sensor draws 0.8 µA and keeps the last results.
	must(sensor.Shutdown()) // Shut down, () → error
	uva, err := sensor.ReadUVA()
	must(err)
	show("shut down, last uva", uva)
	time.Sleep(time.Second)
	must(sensor.PowerOn()) // Power on, () → error
	time.Sleep(150 * time.Millisecond)
	uva, err = sensor.ReadUVA()
	must(err)
	show("awake, uva", uva)

	// --- Active force ---
	// In active-force mode the sensor measures only when triggered, which
	// saves power between readings.
	must(sensor.SetActiveForce(true)) // Active-force mode, (on) → error
	for i := 0; i < 3; i++ {
		ch, err := sensor.Trigger() // Trigger, () → (VEML6075Channels, error)
		must(err)
		show("triggered", ch.UVA, ch.UVB, ch.UVComp1, ch.UVComp2)
		time.Sleep(time.Second)
	}
	must(sensor.SetActiveForce(false)) // Active-force mode, (on) → error
	time.Sleep(150 * time.Millisecond)

	// --- Irradiance ---
	uvaW, err := sensor.ReadUVAIrradiance() // Read UVA irradiance, () → (float32 W/m², error)
	must(err)
	uvbW, err := sensor.ReadUVBIrradiance() // Read UVB irradiance, () → (float32 W/m², error)
	must(err)
	show("uva_w_m2", uvaW, "uvb_w_m2", uvbW)

	// --- Coefficients ---
	// A cover glass changes the coefficients; calibrate against a reference
	// meter and set your own.
	uvi, err := sensor.ReadUVIndex()
	must(err)
	show("default uv_index", uvi)
	sensor.SetCompensationCoefficients(2.0, 1.2, 2.7, 1.6, 0.0016, 0.0028) // UV-index coefficients, (a, b, c, d, uvaResponse, uvbResponse)
	uvi, err = sensor.ReadUVIndex()
	must(err)
	show("custom uv_index", uvi)
}
