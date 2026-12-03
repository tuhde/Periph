//! Thermal watchdog: Tos 30 °C, Thyst 28 °C, fault queue 2 and the OS output in
//! interrupt mode; prints the temperature and the OS state once per second —
//! warm the sensor with a finger to trigger it. Then shows shutdown()/wake()
//! and restores the defaults (Tos 80 °C, Thyst 75 °C).

use linux_embedded_hal::I2cdev;
use periph::chips::temperature::{Lm75bFull, LM75B_I2C_ADDRESS};
use std::thread::sleep;
use std::time::Duration;

fn main() {
    let i2c_bus: u8 = std::env::var("I2C_BUS").ok().and_then(|v| v.parse().ok()).unwrap_or(1);

    let dev = I2cdev::new(format!("/dev/i2c-{}", i2c_bus)).expect("open i2c bus");
    let mut sensor = Lm75bFull::new(dev, LM75B_I2C_ADDRESS).expect("init"); // Create LM75B Full driver, (i2c, addr=0x48) → Result

    // --- Thermal watchdog ---
    sensor.set_tos(30.0).expect("set_tos");                                 // Set Tos, (celsius) → ()
    sensor.set_thyst(28.0).expect("set_thyst");                             // Set Thyst, (celsius) → ()
    sensor.set_fault_queue(2).ok().expect("set_fault_queue");               // Set fault queue, (count) → Result<(), Lm75bError>
    sensor.set_os_mode(true).expect("set_os_mode");                         // Set OS mode, (interrupt) → ()
    println!("Tos {} °C, Thyst {} °C",
        sensor.get_tos().expect("get_tos"),                                 // Read Tos, () → f32 °C
        sensor.get_thyst().expect("get_thyst"));                            // Read Thyst, () → f32 °C
    println!("warm the sensor with a finger ...");
    for _ in 0..30 {
        let t = sensor.read_temperature().expect("read_temperature");       // Read temperature, () → f32 °C
        let os_active = sensor.poll_interrupt().expect("poll_interrupt");   // Poll the OS model, () → bool
        println!("{:.3} °C  OS {}", t, if os_active { "ACTIVE" } else { "inactive" });
        sleep(Duration::from_secs(1));
    }

    // --- Shutdown and wake ---
    sensor.shutdown().expect("shutdown");                                   // Shut down, () → ()
    println!("shutdown {}", sensor.is_shutdown().expect("is_shutdown"));    // Read shutdown state, () → bool
    sleep(Duration::from_secs(2));
    println!("frozen {:.3} °C", sensor.read_temperature().expect("read"));  // Read temperature, () → f32 °C
    sensor.wake().expect("wake");                                           // Wake, () → ()
    sleep(Duration::from_millis(100));
    println!("awake {:.3} °C", sensor.read_temperature().expect("read"));   // Read temperature, () → f32 °C

    // --- Restore the power-on defaults ---
    sensor.write_config(0x00).expect("write_config");                       // Write Conf, (value) → ()
    sensor.set_tos(80.0).expect("set_tos");                                 // Set Tos, (celsius) → ()
    sensor.set_thyst(75.0).expect("set_thyst");                             // Set Thyst, (celsius) → ()
}
