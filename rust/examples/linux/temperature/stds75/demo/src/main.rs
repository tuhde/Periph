//! Resolution sweep (9-12 bit, one reading per conversion time), then thermal watchdog: TOS 30 °C, THYS 28 °C, fault tolerance 2 and the OS output in
//! interrupt mode; prints the temperature and the alert state once per second —
//! warm the sensor with a finger to trigger it. Then shows shutdown()/wake()
//! and restores the defaults (TOS 80 °C, THYS 75 °C).

use linux_embedded_hal::I2cdev;
use periph::chips::temperature::{Stds75Full, STDS75_I2C_ADDRESS};
use std::thread::sleep;
use std::time::Duration;

fn main() {
    let i2c_bus: u8 = std::env::var("I2C_BUS").ok().and_then(|v| v.parse().ok()).unwrap_or(1);

    let dev = I2cdev::new(format!("/dev/i2c-{}", i2c_bus)).expect("open i2c bus");
    let mut sensor = Stds75Full::new(dev, STDS75_I2C_ADDRESS).expect("init"); // Create STDS75 Full driver, (i2c, addr=0x48) → Result

    // --- Power-on configuration ---
    println!("config 0x{:02X}", sensor.read_config().expect("read_config")); // Read CONF, () → u8
    println!("TOS {} °C, THYS {} °C",
        sensor.get_tos().expect("get_tos"),                                 // Read TOS, () → f32 °C
        sensor.get_thys().expect("get_thys"));                              // Read THYS, () → f32 °C

    // --- One reading per conversion time at 9, 10, 11 and 12 bit ---
    for bits in [9u8, 10, 11, 12] {
        sensor.set_resolution(bits).ok().expect("set_resolution");          // Set resolution, (bits) → Result<(), Stds75Error>
        let wait = sensor.conversion_time();                                // Read conversion time, () → f32 s
        let start = std::time::Instant::now();
        sleep(Duration::from_secs_f32(wait));
        let t = sensor.read_temperature().expect("read_temperature");       // Read temperature, () → f32 °C
        println!("{} bit  {:.4} °C  after {:.2} s",
            sensor.get_resolution().expect("get_resolution"), t,            // Read resolution, () → u8
            start.elapsed().as_secs_f32());
    }
    println!("raw {}", sensor.read_raw().expect("read_raw"));               // Read raw value, () → i16
    sensor.set_resolution(9).ok().expect("set_resolution");                 // Set resolution, (bits) → Result<(), Stds75Error>
    // --- Thermal watchdog ---
    sensor.set_tos(30.0).expect("set_tos");                                 // Set TOS, (celsius) → ()
    sensor.set_thys(28.0).expect("set_thys");                             // Set THYS, (celsius) → ()
    sensor.set_fault_tolerance(2).ok().expect("set_fault_tolerance");               // Set fault tolerance, (count) → Result<(), Stds75Error>
    sensor.set_thermostat_mode(true).expect("set_thermostat_mode");                         // Set thermostat mode, (interrupt) → ()
    println!("TOS {} °C, THYS {} °C",
        sensor.get_tos().expect("get_tos"),                                 // Read TOS, () → f32 °C
        sensor.get_thys().expect("get_thys"));                            // Read THYS, () → f32 °C
    println!("warm the sensor with a finger ...");
    for _ in 0..30 {
        let t = sensor.read_temperature().expect("read_temperature");       // Read temperature, () → f32 °C
        let alert_active = sensor.poll_interrupt().expect("poll_interrupt");   // Poll the alert model, () → bool
        println!("{:.3} °C  OS {}", t, if alert_active { "ACTIVE" } else { "inactive" });
        sleep(Duration::from_secs(1));
    }

    // --- Shutdown and wake ---
    sensor.shutdown().expect("shutdown");                                   // Shut down, () → ()
    println!("shutdown {}", sensor.is_shutdown().expect("is_shutdown"));    // Read shutdown state, () → bool
    sleep(Duration::from_secs(2));
    println!("frozen {:.3} °C", sensor.read_temperature().expect("read"));  // Read temperature, () → f32 °C
    sensor.wake().expect("wake");                                           // Wake, () → ()
    sleep(Duration::from_millis(200));
    println!("awake {:.3} °C", sensor.read_temperature().expect("read"));   // Read temperature, () → f32 °C

    // --- Restore the power-on defaults ---
    sensor.write_config(0x00).expect("write_config");                       // Write CONF, (value) → ()
    sensor.set_tos(80.0).expect("set_tos");                                 // Set TOS, (celsius) → ()
    sensor.set_thys(75.0).expect("set_thys");                             // Set THYS, (celsius) → ()
}
