//! Demo for the VEML6070 — light meter: all modes, continuous mode, sensitivity, reset and power cycle.

use linux_embedded_hal::I2cdev;
use periph::chips::light::{VEML6070AckThreshold as AckThreshold, VEML6070Full, VEML6070IntegrationTime as IntegrationTime};

fn main() {
    let i2c_bus: u8 = std::env::var("I2C_BUS").ok().and_then(|v| v.parse().ok()).unwrap_or(1);

    let i2c = I2cdev::new(format!("/dev/i2c-{}", i2c_bus)).expect("open i2c bus");
    #[allow(unused_macros)]
    macro_rules! sleep_ms { ($n:expr) => { std::thread::sleep(std::time::Duration::from_millis(($n) as u64)) }; }

    const RSET_KOHM: f32 = 300.0; // resistor on the RSET pin of the board
    // Create VEML6070 driver, (i2c) → VEML6070Full
    let mut chip = VEML6070Full::new(i2c);
    // Clear ACK, start at 1T, () → Result<()>
    chip.init().expect("init");

    // --- UVA monitor -----------------------------------------------------
    // Refresh time for the configured RSET, (rset_kohm) → Result<f32 s>
    let period = chip.refresh_time(RSET_KOHM).expect("refresh");
    let period_ms = (period * 1000.0 + 0.5) as u32;
    println!("refresh time {} ms at RSET {} kOhm", period_ms, RSET_KOHM);

    // UVA steps and irradiance every refresh period for 20 s
    let mut t = 0;
    while t < 20_000 {
        sleep_ms!(period_ms);
        // Read UVA, () → Result<u16 steps>
        let steps = chip.read_uva().expect("uva");
        println!("{:5} steps  {:.3} W/m2", steps, steps as f32 * 0.05 * 100.0 / (period * 1000.0));
        t += period_ms;
    }
    sleep_ms!(period_ms);
    // Read irradiance, (rset_kohm) → Result<f32 W/m²>
    println!("irradiance {:.3} W/m2", chip.read_irradiance(RSET_KOHM).expect("irradiance"));

    // Step through the integration times: the count scales with the time
    for it in [IntegrationTime::Half, IntegrationTime::T1, IntegrationTime::T2, IntegrationTime::T4] {
        // Set integration time, (it) → Result<()>
        chip.set_integration_time(it).expect("it");
        sleep_ms!((2000.0 * chip.refresh_time(RSET_KOHM).expect("refresh")) as u32); // discard the sample in progress
        let steps = chip.read_uva().expect("uva");
        // Get integration time, () → IntegrationTime; last command byte, () → u8
        println!("IT {}T (cmd 0x{:02X}): {} steps", chip.integration_time().factor(), chip.command(), steps);
    }
    chip.set_integration_time(IntegrationTime::T1).expect("it");

    // Shutdown and wake
    // Enter shutdown, () → Result<()>
    chip.shutdown().expect("shutdown");
    println!("shut down, cmd 0x{:02X}", chip.command());
    sleep_ms!(1000);
    // Leave shutdown, () → Result<()>
    chip.wake().expect("wake");
    sleep_ms!(period_ms);
    println!("awake: {} steps", chip.read_uva().expect("uva"));

    // ACK output at 102 steps: hold a UV source near the sensor
    // Configure ACK, (enabled, threshold) → Result<()>
    chip.set_ack(true, AckThreshold::Steps145).expect("ack");
    // Enable ACK, (threshold) → Result<()>
    chip.enable_interrupt(AckThreshold::Steps102).expect("enable");
    for _ in 0..40 {
        sleep_ms!(500);
        let steps = chip.read_uva().expect("uva");
        // Read the ARA, () → Result<u8>; Rust exposes the polled interrupt API only
        println!("{:5} steps  ARA {}", steps, chip.poll_interrupt().expect("poll"));
    }
    // Disable ACK, () → Result<()>
    chip.disable_interrupt().expect("disable");
    println!("done");
}
