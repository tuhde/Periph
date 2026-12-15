// SX1272 demo: two-node round-trip link test.
//
// Hardware: two SX1272 boards, or one board and a second node that echoes every packet back.
// Both nodes use 868 MHz, SF7, 125 kHz, CR 4/5.
//
// The demo runs 10 exchanges: it checks that the channel is free, sends an incrementing 4-byte
// big-endian counter, then waits up to 1 s for the echo. It prints the round-trip time, RSSI and
// SNR of each exchange and the number of lost packets at the end.
//
// Regulation: +17 dBm exceeds the limit of some bands (14 dBm ERP in most of the EU 863-870 MHz
// band). Reduce the power and respect the duty cycle there.
use embedded_hal_bus::spi::ExclusiveDevice;
use linux_embedded_hal::{Delay, SpidevBus};
use spidev::{SpiModeFlags, Spidev, SpidevOptions};
use periph::chips::comms::Sx1272Full;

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

    let mut radio = Sx1272Full::new(device, Delay, 868_000_000, true).expect("init SX1272");   // Create SX1272 full driver, (spi, delay, frequency_hz, pa_boost=true) → Result<Sx1272Full>

    // SF7 / 125 kHz / 4/5 keeps the airtime low so the round trip fits in a 1 s window.
    radio.configure(7, 125, 5, true, 0).expect("configure");                                    // Configure LoRa modem, (sf=7, bandwidth_khz=125, coding_rate=5, crc=true, implicit_length=0) → Result<()>

    let total = 10u32;
    let mut lost = 0u32;
    let mut buf = [0u8; 255];
    for n in 0..total {
        // Listen before talk.
        if radio.channel_active().expect("cad") {                                               // Channel activity detection, () → Result<bool>
            println!("[{:2}] channel busy, skipping", n);
            lost += 1;
            continue;
        }

        let tx = n.to_be_bytes();
        let t0 = std::time::Instant::now();
        radio.send(&tx).expect("send");                                                         // Send packet, (data=&[u8] 1–255 B) → Result<()>

        let rx = radio.receive(&mut buf, 1000).expect("receive");                               // Receive single packet, (buf, timeout_ms=1000) → Result<Option<usize>>
        let rtt = t0.elapsed().as_millis();
        match rx {
            Some(len) if buf[..len] == tx => {
                let rssi = radio.last_packet_rssi().unwrap_or(0.0);                             // Last packet RSSI, () → Result<f32> dBm
                let snr = radio.last_packet_snr().unwrap_or(0.0);                               // Last packet SNR, () → Result<f32> dB
                println!("[{:2}] echo={} B  rtt={} ms  rssi={:.1} dBm  snr={:.1} dB", n, len, rtt, rssi, snr);
            }
            _ => {
                lost += 1;
                println!("[{:2}] no echo", n);
            }
        }
        std::thread::sleep(std::time::Duration::from_millis(200));
    }
    println!("done — {}/{} successful, {} lost", total - lost, total, lost);
}
