//! Complete example for the VEML6070 — every VEML6070Full method once. (ESP32-S3: SDA GPIO1, SCL GPIO2).
#![no_std]
#![no_main]

use esp_backtrace as _;
use esp_bootloader_esp_idf::esp_app_desc;
use embedded_hal::delay::DelayNs;
use esp_hal::delay::Delay;
use esp_hal::i2c::master::{Config, I2c};
use esp_println::println;
use periph::chips::light::{VEML6070AckThreshold as AckThreshold, VEML6070Full, VEML6070IntegrationTime as IntegrationTime};

esp_app_desc!();

#[esp_hal::main]
fn main() -> ! {
    let peripherals = esp_hal::init(esp_hal::Config::default());

    let i2c = I2c::new(peripherals.I2C0, Config::default())
        .unwrap()
        .with_sda(peripherals.GPIO1)
        .with_scl(peripherals.GPIO2);
    #[allow(unused_mut)]
    let mut delay = Delay::new();
    #[allow(unused_macros)]
    macro_rules! sleep_ms { ($n:expr) => { delay.delay_ms($n) }; }

    // Create VEML6070 driver, (i2c) → VEML6070Full; uses addresses 0x38, 0x39 and the ARA 0x18
    let mut chip = VEML6070Full::new(i2c);
    // Clear ACK, start at 1T, () → Result<()>; reads the ARA, then writes command 0x06
    chip.init().expect("init");

    // Refresh time, (rset_kohm) → Result<f32 s>; RSET / 2.4 ms x IT factor
    println!("refresh time {:.3} s", chip.refresh_time(300.0).expect("refresh"));
    sleep_ms!(200);
    // Read UVA, () → Result<u16 steps>; MSB from 0x39, then LSB from 0x38
    println!("UVA {} steps", chip.read_uva().expect("uva"));
    // Read irradiance, (rset_kohm) → Result<f32 W/m²>; 0.05 W/m² per step at 100 ms refresh
    println!("irradiance {:.3} W/m2", chip.read_irradiance(300.0).expect("irradiance"));

    // Set integration time, (IntegrationTime::Half|T1|T2|T4) → Result<()>
    chip.set_integration_time(IntegrationTime::T2).expect("it");
    // Get integration time, () → IntegrationTime; from the shadow command (no read-back)
    println!("integration time {} T", chip.integration_time().factor());
    // Last command byte, () → u8; 0x0A at 2T
    println!("command 0x{:02X}", chip.command());

    // Enter shutdown, () → Result<()>; 1 µA, SD = 1
    chip.shutdown().expect("shutdown");
    // Leave shutdown, () → Result<()>; wait one refresh time before reading
    chip.wake().expect("wake");

    // Configure ACK, (enabled, AckThreshold::Steps102|Steps145) → Result<()>
    chip.set_ack(true, AckThreshold::Steps145).expect("ack");
    chip.set_ack(false, AckThreshold::Steps102).expect("ack");

    // Enable ACK, (threshold) → Result<()>
    chip.enable_interrupt(AckThreshold::Steps102).expect("enable");
    // Read the ARA, () → Result<u8>; 1 if the sensor was alerting (releases ACK), 0 otherwise
    println!("ARA {}", chip.poll_interrupt().expect("poll"));
    // Disable ACK, () → Result<()>; the threshold bit is kept
    chip.disable_interrupt().expect("disable");

    loop {
        sleep_ms!(1000);
    }
}
