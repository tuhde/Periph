#![no_std]
#![no_main]

use embedded_hal_bus::spi::ExclusiveDevice;
use esp_backtrace as _;
use esp_bootloader_esp_idf::esp_app_desc;
use esp_hal::delay::Delay;
use esp_hal::gpio::{Level, Output, OutputConfig};
use esp_hal::spi::master::{Config, Spi};
use esp_println::println;
use periph::chips::comms::Sx1272Full;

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

    let mut passed = 0u32;
    let mut failed = 0u32;

    let mut radio = Sx1272Full::new(device, Delay::new(), 868_000_000, true).expect("init SX1272");

    if radio.version().unwrap_or(0xFF) == 0x22 { println!("PASS version == 0x22"); passed += 1; }
    else { println!("FAIL version"); failed += 1; }

    radio.configure(7, 125, 5, true, 0).expect("configure");
    println!("PASS configure accepted"); passed += 1;

    radio.set_frequency(868_500_000).expect("frequency");
    println!("PASS frequency accepted"); passed += 1;

    radio.standby().expect("standby");
    println!("PASS standby accepted"); passed += 1;

    radio.send(b"test123").expect("send");
    println!("PASS send accepted"); passed += 1;

    let mut buf = [0u8; 255];
    let _ = radio.receive(&mut buf, 200).expect("receive");
    println!("PASS receive accepted"); passed += 1;

    if radio.channel_active().is_ok() { println!("PASS cad completes"); passed += 1; }
    else { println!("FAIL cad completes"); failed += 1; }

    radio.receive_continuous().expect("rx_cont");
    let _ = radio.read_packet(&mut buf).expect("read_packet");
    radio.stop_receive().expect("stop_receive");
    println!("PASS continuous rx accepted"); passed += 1;

    radio.sleep().expect("sleep");
    println!("PASS sleep accepted"); passed += 1;

    radio.standby().expect("wake");
    println!("PASS wake accepted"); passed += 1;

    println!("===DONE: {} passed, {} failed===", passed, failed);

    let delay = Delay::new();
    delay.delay_millis(250);
    loop {}
}
