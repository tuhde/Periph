//go:build linux && !tinygo

// SX1272 complete example — Linux host.
//
// Exercises every method of the SX1272Full API: identity, hardware reset,
// modem configuration, TX power, carrier frequency, preamble, sync word, IQ
// inversion, time on air, channel activity detection, send, single-packet
// receive (polling and DIO0 level), continuous receive with interrupts,
// link-quality readouts and power management.
package main

import (
	"fmt"
	"os"
	"strconv"
	"time"

	"github.com/tuhde/Periph/go/periph/chips/comms"
	"github.com/tuhde/Periph/go/periph/connection"
)

func main() {
	resetLine, err := strconv.Atoi(envOr("SX1272_RESET_LINE", "14"))
	if err != nil {
		panic(err)
	}
	dio0Line, err := strconv.ParseUint(envOr("SX1272_DIO0_LINE", "15"), 10, 32)
	if err != nil {
		panic(err)
	}
	resetPin, err := connection.NewGpioOutputPin(resetLine) // Reserve RESET line, (line=14, active high) → (*GpioOutputPin, error)
	if err != nil {
		panic(err)
	}
	dio0Pin, err := connection.NewGpioInputPin(uint32(dio0Line)) // Reserve DIO0 line, (line=15) → (*GpioInputPin, error)
	if err != nil {
		panic(err)
	}
	bus, err := strconv.Atoi(envOr("SPI_BUS", "0"))
	if err != nil {
		panic(err)
	}
	device, err := strconv.Atoi(envOr("SPI_DEVICE", "0"))
	if err != nil {
		panic(err)
	}
	freq, err := strconv.ParseUint(envOr("SX1272_FREQUENCY_HZ", "868000000"), 10, 32)
	if err != nil {
		panic(err)
	}

	conn, err := connection.NewSPIConnection(bus, device, 0, 5_000_000, dio0Pin, nil) // Create SPI connection, (bus=0, device=0, mode=0, max_speed=5 MHz, int_pin=dio0Pin) → (*SPIConnection, error)
	if err != nil {
		panic(err)
	}
	defer conn.Close()

	radio, err := comms.NewSX1272Full(conn, uint32(freq), true, resetPin) // Create SX1272 full driver, (connection, frequency_hz=860e6–1020e6, pa_boost=true, reset_pin) → (*SX1272Full, error)
	if err != nil {
		panic(err)
	}
	if err := radio.Reset(); err != nil { // Pulse RESET and re-run the init sequence, () → error
		panic(err)
	}
	// restores all defaults

	ver, err := radio.Version() // Read silicon revision, () → (uint8, error)
	if err != nil {
		panic(err)
	}
	fmt.Println("version:", ver)
	// expect 0x22 (34) for SX1272 and SX1273

	if err := radio.Configure(9, 125, 5, true, 0); err != nil { // Configure LoRa modem, (sf=6–12, bandwidth_khz=125|250|500, coding_rate=5–8, crc=true, implicit_length=0) → error
		panic(err)
	}
	// implicit_length > 0 selects implicit header; SF6 requires it
	if err := radio.SetFrequency(868_100_000); err != nil { // Change carrier frequency, (frequency_hz=860e6–1020e6) → error
		panic(err)
	}
	if err := radio.SetTxPower(14, nil); err != nil { // Set TX power, (power_dbm, pa_boost=nil) → error
		panic(err)
	}
	// PA_BOOST +2…+17 (or +20), RFO −1…+14; nil keeps the pin
	if err := radio.SetPreambleLength(8); err != nil { // Set preamble length, (symbols=6–65535) → error
		panic(err)
	}
	if err := radio.SetSyncWord(0x12); err != nil { // Set sync word, (sync_word) → error
		panic(err)
	}
	// 0x12 private network, 0x34 LoRaWAN
	if err := radio.SetInvertIQ(false, false); err != nil { // Invert IQ, (rx=false, tx=false) → error
		panic(err)
	}
	fmt.Println("time on air (10 B) in ms:", radio.TimeOnAir(10)*1000) // Time on air, (length) → float64 s

	busy, err := radio.ChannelActive() // Channel activity detection, () → (bool, error)
	if err != nil {
		panic(err)
	}
	// true if a LoRa preamble is on the channel
	if !busy {
		if err := radio.Send([]byte("hello sx1272")); err != nil { // Send packet, (data=bytes 1–255 B) → error
			panic(err)
		}
	}

	pkt, err := radio.Receive(2000, true) // Receive single packet, (timeout_ms=2000, use_interrupt=true) → ([]byte, error)
	if err != nil {
		panic(err)
	}
	// waits on the DIO0 level instead of polling RxDone
	if pkt != nil {
		rssi, _ := radio.LastPacketRSSI() // Last packet RSSI, () → (float64 dBm, error)
		snr, _ := radio.LastPacketSNR()   // Last packet SNR, () → (float64 dB, error)
		fmt.Println("packet:", len(pkt), "bytes rssi", rssi, "snr", snr)
	}

	radio.OnInterrupt(func(status uint8) { // Subscribe to DIO0, (callback(status uint8))
		if status&comms.SX1272SourceRxDone != 0 {
			p, _ := radio.ReadPacket() // Fetch continuous-mode packet, () → ([]byte, error)
			fmt.Println("rx:", len(p), "bytes")
		}
	})
	// rising edge on the connection's int pin; status is the RegIrqFlags value
	if err := radio.ReceiveContinuous(); err != nil { // Enter continuous RX, () → error
		panic(err)
	}
	for i := 0; i < 100; i++ {
		rssi, _ := radio.RSSI() // Current channel RSSI, () → (float64 dBm, error)
		fmt.Println("channel rssi:", rssi)
		time.Sleep(100 * time.Millisecond)
	}
	radio.OffInterrupt()                             // Unsubscribe, ()
	if _, err := radio.PollInterrupt(); err != nil { // Read and clear RegIrqFlags, () → (uint8, error)
		panic(err)
	}
	if err := radio.StopReceive(); err != nil { // Return to STDBY from RX_CONT, () → error
		panic(err)
	}

	if err := radio.Sleep(); err != nil { // Enter SLEEP mode, () → error
		panic(err)
	}
	// lowest power; FIFO contents are lost
	time.Sleep(250 * time.Millisecond)
	if err := radio.Standby(); err != nil { // Enter STANDBY mode, () → error
		panic(err)
	}
}

func envOr(k, def string) string {
	if v, ok := os.LookupEnv(k); ok {
		return v
	}
	return def
}
