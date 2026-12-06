use linux_embedded_hal::I2cdev;
use periph::chips::temperature::{Stds75Full, STDS75_I2C_ADDRESS};
use std::thread::sleep;
use std::time::Duration;

fn main() {
    let i2c_bus: u8 = std::env::var("I2C_BUS").ok().and_then(|v| v.parse().ok()).unwrap_or(1);

    let dev = I2cdev::new(format!("/dev/i2c-{}", i2c_bus)).expect("open i2c bus");
    let mut sensor = Stds75Full::new(dev, STDS75_I2C_ADDRESS).expect("init"); // Create STDS75 Full driver, (i2c, addr=0x48) → Result
                                                                            // reads CONF once into a shadow copy

    let t = sensor.read_temperature().expect("read_temperature");           // Read temperature, () → f32 °C
                                                                            // decodes TEMP, two's-complement word / 256
    println!("temperature {:.3} °C", t);
    println!("raw {}", sensor.read_raw().expect("read_raw"));               // Read raw count, () → i16
                                                                            // signed 16-bit value, raw / 256 = °C

    println!("config 0x{:02X}", sensor.read_config().expect("read_config")); // Read CONF, () → u8
                                                                            // reset value 0x00
    sensor.write_config(0x00).expect("write_config");                       // Write CONF, (value) → ()
                                                                            // bit 7 is forced to 0

    sensor.set_tos(30.0).expect("set_tos");                                 // Set TOS, (celsius) → ()
                                                                            // rounded to 0.0625 °C, clamped to -55..+125 °C
    sensor.set_thys(28.0).expect("set_thys");                             // Set THYS, (celsius) → ()
                                                                            // rounded to 0.0625 °C, clamped to -55..+125 °C
    println!("TOS {}", sensor.get_tos().expect("get_tos"));                 // Read TOS, () → f32 °C
                                                                            // 12 bits, 0.0625 °C per LSB
    println!("THYS {}", sensor.get_thys().expect("get_thys"));           // Read THYS, () → f32 °C
                                                                            // 12 bits, 0.0625 °C per LSB

    sensor.set_resolution(12).ok().expect("set_resolution");                // Set resolution, (bits) → Result<(), Stds75Error>
                                                                            // RC1:RC0, 9..12 bits (LSB 0.5 .. 0.0625 °C)
    println!("resolution {}", sensor.get_resolution().expect("get_resolution")); // Read resolution, () → u8
    println!("conversion time {}", sensor.conversion_time());                // Read conversion time, () → f32 s
                                                                            // 0.15 / 0.3 / 0.6 / 1.2 s for 9 / 10 / 11 / 12 bit
    sensor.set_resolution(9).ok().expect("set_resolution");                 // Set resolution, (bits) → Result<(), Stds75Error>

    sensor.set_fault_tolerance(2).ok().expect("set_fault_tolerance");               // Set fault tolerance, (count) → Result<(), Stds75Error>
                                                                            // 1, 2, 4 or 6 consecutive conversions
    sensor.set_polarity(false).expect("set_polarity");                // Set OS/INT polarity, (active_high) → ()
                                                                            // POL bit, false = active low
    sensor.set_thermostat_mode(true).expect("set_thermostat_mode");                         // Set thermostat mode, (interrupt) → ()
                                                                            // M bit, true = interrupt mode

    sensor.shutdown().expect("shutdown");                                   // Shut down, () → ()
                                                                            // SD bit, TEMP keeps its last value
    println!("shutdown {}", sensor.is_shutdown().expect("is_shutdown"));    // Read shutdown state, () → bool
                                                                            // CONF bit 0
    sensor.wake().expect("wake");                                           // Wake, () → ()
                                                                            // first result after one conversion time
    sleep(Duration::from_millis(200));

    println!("OS active {}", sensor.poll_interrupt().expect("poll"));       // Poll the alert model, () → bool
                                                                            // reads TEMP (resets an interrupt-mode OS), TOS, THYS

    sensor.write_config(0x00).expect("write_config");                       // Write CONF, (value) → ()
                                                                            // back to the power-on default
    sensor.set_tos(80.0).expect("set_tos");                                 // Set TOS, (celsius) → ()
    sensor.set_thys(75.0).expect("set_thys");                             // Set THYS, (celsius) → ()
}
