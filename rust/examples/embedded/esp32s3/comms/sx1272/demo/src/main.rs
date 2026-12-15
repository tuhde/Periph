// SX1272 demo: two-node round-trip link test.
//
// Hardware: two SX1272 boards, or one board and a second node that echoes every packet back.
// Both nodes use 868 MHz, SF7, 125 kHz, CR 4/5.
//
// The demo runs 10 exchanges: it checks that the channel is free, sends an incrementing 4-byte
// big-endian counter, then waits up to 1 s for the echo. It prints RSSI and SNR of each exchange
// and the number of lost packets at the end.
//
// Regulation: +17 dBm exceeds the limit of some bands (14 dBm ERP in most of the EU 863-870 MHz
// band). Reduce the power and respect the duty cycle there.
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

    let mut radio = Sx1272Full::new(device, Delay::new(), 868_000_000, true).expect("init SX1272");   // Create SX1272 full driver, (spi, delay, frequency_hz, pa_boost=true) → Result<Sx1272Full>
    radio.configure(7, 125, 5, true, 0).expect("configure");                                  // Configure LoRa modem, (sf=7, bandwidth_khz=125, coding_rate=5, crc=true, implicit_length=0) → Result<()>

    let delay = Delay::new();
    let total = 10u32;
    let mut lost = 0u32;
    let mut buf = [0u8; 255];
    for n in 0..total {
        if radio.channel_active().expect("cad") {                                             // Channel activity detection, () → Result<bool>
            println!("[{}] channel busy, skipping", n);
            lost += 1;
            continue;
        }
        let tx = n.to_be_bytes();
        radio.send(&tx).expect("send");                                                       // Send packet, (data=&[u8] 1–255 B) → Result<()>
        match radio.receive(&mut buf, 1000).expect("receive") {                               // Receive single packet, (buf, timeout_ms=1000) → Result<Option<usize>>
            Some(len) if buf[..len] == tx => {
                let rssi = radio.last_packet_rssi().unwrap_or(0.0) as i32;                    // Last packet RSSI, () → Result<f32> dBm
                let snr = radio.last_packet_snr().unwrap_or(0.0) as i32;                      // Last packet SNR, () → Result<f32> dB
                println!("[{}] echo={} B  rssi={} dBm  snr={} dB", n, len, rssi, snr);
            }
            _ => {
                lost += 1;
                println!("[{}] no echo", n);
            }
        }
        delay.delay_millis(200);
    }
    println!("done: {}/{} successful, {} lost", total - lost, total, lost);
    loop {}
}
