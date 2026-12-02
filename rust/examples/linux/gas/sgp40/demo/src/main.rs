//! Demo example for the SGP40 — VOC index monitor with live compensation, a VOC event, heater control and algorithm reset.

use linux_embedded_hal::{Delay, I2cdev};
use periph::chips::gas::Sgp40Full;

fn main() {
    let i2c_bus: u8 = std::env::var("I2C_BUS").ok().and_then(|v| v.parse().ok()).unwrap_or(1);
    let addr: u8 = std::env::var("I2C_ADDR")
        .ok()
        .and_then(|v| u8::from_str_radix(v.trim_start_matches("0x"), 16).ok())
        .unwrap_or(0x59);

    let bus = I2cdev::new(format!("/dev/i2c-{}", i2c_bus)).expect("open i2c bus");
    #[allow(unused_mut)]
    let mut delay = Delay;
    #[allow(unused_macros)]
    macro_rules! sleep_ms { ($n:expr) => { std::thread::sleep(std::time::Duration::from_millis($n)) }; }

    const DEDICATED_BUS: bool = false;

    // Create SGP40 driver, (i2c, delay, addr=0x59) → Sgp40Full
    let mut chip = Sgp40Full::new(bus, delay, addr);
    // Read serial number, () → Result<()>
    chip.init().expect("init");

    // --- Identity and self-test ---
    // Serial number, () → Result<u64>
    println!("serial {:012x}", chip.serial_number().unwrap_or(0));
    // Self-test (320 ms), () → Result<bool>
    println!("self-test passed: {}", chip.self_test().unwrap_or(false));

    // Sample once per second; the Gas Index Algorithm assumes that cadence.
    macro_rules! run {
        ($seconds:expr, $note:expr) => {
            println!("--- {} ---", $note);
            for second in 0..$seconds {
                // Measure VOC signal, () → Result<Measurement {voc_raw, voc_index}>
                match chip.read() {
                    Ok(m) if second % 5 == 0 => println!("{:3} s  raw {:5}  VOC index {:3}", second, m.voc_raw, m.voc_index),
                    Ok(_) => {}
                    Err(e) => println!("read failed: {:?}", e),
                }
                sleep_ms!(1000);
            }
        };
    }

    // --- VOC index monitor ---
    // The VOC Index stays 0 during the 45 s blackout, then settles around 100 in clean indoor air.
    run!(90, "default compensation (50 %RH, 25 C)");

    // --- Live compensation ---
    // Feed the values of a humidity sensor (fixed numbers here) for accurate results.
    // Store compensation, (humidity_rh, temperature_c) → ()
    chip.set_compensation(40.0, 22.0);
    // Raw signal, () → Result<u16>
    println!("raw with live compensation: {:?}", chip.read_raw());
    // Raw signal with explicit values, (humidity_rh, temperature_c) → Result<u16>
    println!("raw with explicit values: {:?}", chip.read_raw_compensated(60.0, 24.0));
    // VOC Index, () → Result<i32>
    println!("index: {:?}", chip.read_voc_index());

    // --- VOC event ---
    // Hold a marker pen or an alcohol wipe near the sensor: the raw signal drops and the VOC Index rises above 100.
    run!(30, "VOC event: bring a marker pen near the sensor");

    // --- Back to defaults, heater off and on ---
    // Default compensation, () → ()
    chip.clear_compensation();
    // Heater off, () → Result<()>
    chip.heater_off().expect("heater_off");
    sleep_ms!(2000);
    // Measure VOC signal (restarts the hotplate), () → Result<Measurement>
    println!("after heater off: {:?}", chip.read());

    // --- Algorithm reset ---
    // Reset the algorithm, () → ()
    chip.reset_algorithm();
    run!(50, "after reset_algorithm: the blackout restarts (index 0 for 45 s)");

    // --- Raw command access ---
    // Raw read, (command) → Result<u16>
    println!("serial word 0 via read_word: 0x{:04x}", chip.read_word(0x3682).unwrap_or(0));
    // Raw write, (command, data) → Result<()>
    chip.write_command(0x3615, &[]).expect("write_command");
    println!("heater switched off via write_command");

    // --- Soft reset ---
    // The general-call reset reaches every device on the bus that supports the general call, so it is
    // skipped unless the SGP40 has its own bus.
    if DEDICATED_BUS {
        // General-call soft reset, () → Result<()>
        chip.soft_reset().expect("soft_reset");
        println!("soft reset done, algorithm cleared");
    } else {
        println!("soft reset skipped (shared bus)");
    }
}
