//! Complete example for the VEML6070 — every VEML6070Full method once.

use linux_embedded_hal::I2cdev;
use periph::chips::light::{VEML6070AckThreshold as AckThreshold, VEML6070Full, VEML6070IntegrationTime as IntegrationTime};

fn main() {
    let i2c_bus: u8 = std::env::var("I2C_BUS").ok().and_then(|v| v.parse().ok()).unwrap_or(1);

    let i2c = I2cdev::new(format!("/dev/i2c-{}", i2c_bus)).expect("open i2c bus");
    #[allow(unused_macros)]
    macro_rules! sleep_ms { ($n:expr) => { std::thread::sleep(std::time::Duration::from_millis(($n) as u64)) }; }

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
}
