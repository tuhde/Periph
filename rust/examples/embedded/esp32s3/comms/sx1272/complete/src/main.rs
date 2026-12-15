#![no_std]
#![no_main]

use embedded_hal_bus::spi::ExclusiveDevice;
use esp_backtrace as _;
use esp_bootloader_esp_idf::esp_app_desc;
use esp_hal::delay::Delay;
use esp_hal::gpio::{Input, InputConfig, Level, Output, OutputConfig};
use esp_hal::spi::master::{Config, Spi};
use esp_println::println;
use periph::chips::comms::sx1272::SOURCE_RX_DONE;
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
    let mut reset = Output::new(peripherals.GPIO7, Level::Low, OutputConfig::default());   // RESET pin (GPIO7), active high → OutputPin
    let mut dio0 = Input::new(peripherals.GPIO8, InputConfig::default());                   // DIO0 pin (GPIO8), active high → InputPin

    let mut radio = Sx1272Full::new(device, Delay::new(), 868_000_000, true).expect("init SX1272");   // Create SX1272 full driver, (spi, delay, frequency_hz, pa_boost=true) → Result<Sx1272Full>
    radio.reset(&mut reset).expect("reset");                                                  // Pulse RESET and re-run init, (pin=&mut impl OutputPin) → Result<()>
    println!("version: {}", radio.version().expect("version"));                               // Read silicon revision, () → Result<u8> (0x22 = 34)

    radio.configure(9, 125, 5, true, 0).expect("configure");                                  // Configure LoRa modem, (sf=6–12, bandwidth_khz=125|250|500, coding_rate=5–8, crc=true, implicit_length=0) → Result<()>
    radio.set_frequency(868_100_000).expect("frequency");                                     // Change carrier frequency, (frequency_hz=860e6–1020e6) → Result<()>
    radio.set_tx_power(14, None).expect("tx power");                                          // Set TX power, (power_dbm, pa_boost=None) → Result<()>
    radio.set_preamble_length(8).expect("preamble");                                          // Set preamble length, (symbols=6–65535) → Result<()>
    radio.set_sync_word(0x12).expect("sync word");                                            // Set sync word, (sync_word) → Result<()>
    radio.set_invert_iq(false, false).expect("invert iq");                                    // Invert IQ, (rx=false, tx=false) → Result<()>
    println!("time on air (10 B): {} us", (radio.time_on_air(10) * 1_000_000.0) as u32);       // Time on air, (length) → f64 s

    if !radio.channel_active().expect("cad") {                                                // Channel activity detection, () → Result<bool>
        radio.send(b"hello sx1272").expect("send");                                           // Send packet, (data=&[u8] 1–255 B) → Result<()>
    }

    let mut buf = [0u8; 255];
    if let Some(n) = radio.receive_with_pin(&mut buf, 2000, &mut dio0).expect("receive") {     // Receive single packet on the DIO0 level, (buf, timeout_ms=2000, pin) → Result<Option<usize>>
        println!("packet of {} bytes, rssi {} dBm, snr {} dB", n,
            radio.last_packet_rssi().expect("rssi") as i32,                                   // Last packet RSSI, () → Result<f32> dBm
            radio.last_packet_snr().expect("snr") as i32);                                    // Last packet SNR, () → Result<f32> dB
    }
    let _ = radio.receive(&mut buf, 500).expect("receive");                                   // Receive single packet by polling, (buf, timeout_ms) → Result<Option<usize>>

    radio.receive_continuous().expect("rx continuous");                                       // Enter continuous RX, () → Result<()>
    let delay = Delay::new();
    for _ in 0..100 {
        let flags = radio.poll_interrupt().expect("flags");                                   // Read and clear RegIrqFlags, () → Result<u8>
        if flags & SOURCE_RX_DONE != 0 {
            if let Some(n) = radio.read_packet(&mut buf).expect("read packet") {              // Fetch continuous-mode packet, (buf) → Result<Option<usize>>
                println!("rx {} bytes", n);
            }
        }
        println!("channel rssi: {} dBm", radio.rssi().expect("rssi") as i32);                 // Current channel RSSI, () → Result<f32> dBm
        delay.delay_millis(100);
    }
    radio.stop_receive().expect("stop");                                                      // Return to STDBY, () → Result<()>
    radio.sleep().expect("sleep");                                                            // Enter SLEEP mode, () → Result<()>
    delay.delay_millis(250);
    radio.standby().expect("standby");                                                        // Enter STANDBY mode, () → Result<()>
    loop {}
}
