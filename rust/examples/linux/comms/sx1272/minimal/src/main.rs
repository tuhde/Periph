use embedded_hal_bus::spi::ExclusiveDevice;
use linux_embedded_hal::{Delay, SpidevBus};
use spidev::{SpiModeFlags, Spidev, SpidevOptions};
use periph::chips::comms::Sx1272Minimal;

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

    let mut radio = Sx1272Minimal::new(device, Delay, 868_000_000, true).expect("init SX1272");   // Create SX1272 driver, (spi, delay, frequency_hz=860e6–1020e6, pa_boost=true) → Result<Sx1272Minimal>
                                                                                                   // SF7, 125 kHz, CR 4/5, CRC on, +17 dBm on PA_BOOST

    radio.send(b"hello").expect("send");                                                           // Send packet, (data=&[u8] 1–255 B) → Result<()>
                                                                                                   // STDBY → fill FIFO → TX → wait TxDone → STDBY
    let mut buf = [0u8; 255];
    match radio.receive(&mut buf, 2000).expect("receive") {                                        // Receive single packet, (buf=&mut [u8] ≥255 B, timeout_ms=2000) → Result<Option<usize>>
        Some(n) => println!("received {:?}", &buf[..n]),                                           // None on timeout or payload CRC error
        None => println!("no packet"),
    }
}
