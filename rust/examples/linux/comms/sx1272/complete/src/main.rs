use embedded_hal_bus::spi::ExclusiveDevice;
use gpio_cdev::{Chip, LineRequestFlags};
use linux_embedded_hal::{CdevPin, Delay, SpidevBus};
use periph::chips::comms::sx1272::SOURCE_RX_DONE;
use periph::chips::comms::Sx1272Full;
use spidev::{SpiModeFlags, Spidev, SpidevOptions};

struct NullCs;
impl embedded_hal::digital::ErrorType for NullCs {
    type Error = core::convert::Infallible;
}
impl embedded_hal::digital::OutputPin for NullCs {
    fn set_low(&mut self) -> Result<(), Self::Error> { Ok(()) }
    fn set_high(&mut self) -> Result<(), Self::Error> { Ok(()) }
}

fn main() {
    let dev_path = std::env::var("SPI_DEV").unwrap_or_else(|_| "/dev/spidev0.0".to_string());
    let mut spi = Spidev::open(dev_path).expect("open spi");
    spi.configure(&SpidevOptions::new()
        .max_speed_hz(5_000_000)
        .mode(SpiModeFlags::SPI_MODE_0)
        .build()).expect("configure spi");
    let bus = SpidevBus(spi);
    let device = ExclusiveDevice::new_no_delay(bus, NullCs).expect("spi device");

    let mut chip = Chip::new("/dev/gpiochip0").expect("open gpio chip");
    let mut reset = CdevPin::new(chip.get_line(17).expect("RESET line")
        .request(LineRequestFlags::OUTPUT, 0, "sx1272_reset").expect("request RESET")).expect("RESET pin");   // RESET pin (GPIO17), active high → OutputPin
    let mut dio0 = CdevPin::new(chip.get_line(27).expect("DIO0 line")
        .request(LineRequestFlags::INPUT, 0, "sx1272_dio0").expect("request DIO0")).expect("DIO0 pin");       // DIO0 pin (GPIO27), active high → InputPin

    let mut radio = Sx1272Full::new(device, Delay, 868_000_000, true).expect("init SX1272");                   // Create SX1272 full driver, (spi, delay, frequency_hz, pa_boost=true) → Result<Sx1272Full>
    radio.reset(&mut reset).expect("reset");                                                                   // Pulse RESET and re-run init, (pin=&mut impl OutputPin) → Result<()>
                                                                                                               // restores all defaults

    println!("version: {:#04x}", radio.version().expect("version"));                                           // Read silicon revision, () → Result<u8>
                                                                                                               // 0x22 for SX1272 and SX1273

    radio.configure(9, 125, 5, true, 0).expect("configure");                                                   // Configure LoRa modem, (sf=6–12, bandwidth_khz=125|250|500, coding_rate=5–8, crc=true, implicit_length=0) → Result<()>
                                                                                                               // implicit_length > 0 selects implicit header; SF6 requires it
    radio.set_frequency(868_100_000).expect("frequency");                                                      // Change carrier frequency, (frequency_hz=860e6–1020e6) → Result<()>
    radio.set_tx_power(14, None).expect("tx power");                                                           // Set TX power, (power_dbm, pa_boost=None) → Result<()>
                                                                                                               // PA_BOOST +2…+17 (or +20), RFO −1…+14; None keeps the pin
    radio.set_preamble_length(8).expect("preamble");                                                           // Set preamble length, (symbols=6–65535) → Result<()>
    radio.set_sync_word(0x12).expect("sync word");                                                             // Set sync word, (sync_word) → Result<()>
                                                                                                               // 0x12 private network, 0x34 LoRaWAN
    radio.set_invert_iq(false, false).expect("invert iq");                                                     // Invert IQ, (rx=false, tx=false) → Result<()>

    println!("time on air (10 B): {:.1} ms", radio.time_on_air(10) * 1000.0);                                    // Time on air, (length) → f64 s

    if !radio.channel_active().expect("cad") {                                                                 // Channel activity detection, () → Result<bool>
                                                                                                               // true if a LoRa preamble is on the channel
        radio.send(b"hello sx1272").expect("send");                                                            // Send packet, (data=&[u8] 1–255 B) → Result<()>
    }

    let mut buf = [0u8; 255];
    if let Some(n) = radio.receive_with_pin(&mut buf, 2000, &mut dio0).expect("receive") {                      // Receive single packet on the DIO0 level, (buf, timeout_ms=2000, pin) → Result<Option<usize>>
        println!("packet {:?} rssi={:.1} snr={:.1}", &buf[..n],
            radio.last_packet_rssi().expect("rssi"),                                                            // Last packet RSSI, () → Result<f32> dBm
            radio.last_packet_snr().expect("snr"));                                                             // Last packet SNR, () → Result<f32> dB
    }
    if let Some(n) = radio.receive(&mut buf, 500).expect("receive") {                                           // Receive single packet by polling, (buf, timeout_ms) → Result<Option<usize>>
        println!("polled packet of {} bytes", n);
    }

    radio.receive_continuous().expect("rx continuous");                                                        // Enter continuous RX, () → Result<()>
    for _ in 0..100 {
        let flags = radio.poll_interrupt().expect("flags");                                                    // Read and clear RegIrqFlags, () → Result<u8>
                                                                                                               // test against the SOURCE_* constants
        if flags & SOURCE_RX_DONE != 0 {
            if let Some(n) = radio.read_packet(&mut buf).expect("read packet") {                               // Fetch continuous-mode packet, (buf) → Result<Option<usize>>
                println!("rx {:?}", &buf[..n]);
            }
        }
        println!("channel rssi: {:.1} dBm", radio.rssi().expect("rssi"));                                       // Current channel RSSI, () → Result<f32> dBm
        std::thread::sleep(std::time::Duration::from_millis(100));
    }
    radio.stop_receive().expect("stop");                                                                       // Return to STDBY, () → Result<()>

    radio.sleep().expect("sleep");                                                                             // Enter SLEEP mode, () → Result<()>
                                                                                                               // lowest power; FIFO contents are lost
    std::thread::sleep(std::time::Duration::from_millis(250));
    radio.standby().expect("standby");                                                                         // Enter STANDBY mode, () → Result<()>
}
