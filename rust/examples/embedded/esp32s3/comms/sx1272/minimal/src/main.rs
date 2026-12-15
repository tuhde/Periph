#![no_std]
#![no_main]

use embedded_hal_bus::spi::ExclusiveDevice;
use esp_backtrace as _;
use esp_bootloader_esp_idf::esp_app_desc;
use esp_hal::delay::Delay;
use esp_hal::gpio::{Level, Output, OutputConfig};
use esp_hal::spi::master::{Config, Spi};
use esp_println::println;
use periph::chips::comms::Sx1272Minimal;

esp_app_desc!();

#[esp_hal::main]
fn main() -> ! {
    let peripherals = esp_hal::init(esp_hal::Config::default());

    let spi_bus = Spi::new(peripherals.SPI2, Config::default())
        .unwrap()
        .with_mosi(peripherals.GPIO3)
        .with_miso(peripherals.GPIO4)
        .with_sck(peripherals.GPIO5);
    let cs = Output::new(peripherals.GPIO6, Level::High, OutputConfig::default());
    let device = ExclusiveDevice::new_no_delay(spi_bus, cs).unwrap();

    let mut radio = Sx1272Minimal::new(device, Delay::new(), 868_000_000, true).expect("init SX1272");   // Create SX1272 driver, (spi, delay, frequency_hz=860e6–1020e6, pa_boost=true) → Result<Sx1272Minimal>
                                                                                                          // SF7, 125 kHz, CR 4/5, CRC on, +17 dBm on PA_BOOST

    radio.send(b"hello").expect("send");                                                                  // Send packet, (data=&[u8] 1–255 B) → Result<()>
    let mut buf = [0u8; 255];
    match radio.receive(&mut buf, 2000).expect("receive") {                                               // Receive single packet, (buf=&mut [u8] ≥255 B, timeout_ms=2000) → Result<Option<usize>>
        Some(n) => println!("received {:?}", &buf[..n]),
        None => println!("no packet"),
    }
    loop {}
}
