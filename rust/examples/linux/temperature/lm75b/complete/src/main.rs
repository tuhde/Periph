use linux_embedded_hal::I2cdev;
use periph::chips::temperature::{Lm75bFull, LM75B_I2C_ADDRESS};
use std::thread::sleep;
use std::time::Duration;

fn main() {
    let i2c_bus: u8 = std::env::var("I2C_BUS").ok().and_then(|v| v.parse().ok()).unwrap_or(1);

    let dev = I2cdev::new(format!("/dev/i2c-{}", i2c_bus)).expect("open i2c bus");
    let mut sensor = Lm75bFull::new(dev, LM75B_I2C_ADDRESS).expect("init"); // Create LM75B Full driver, (i2c, addr=0x48) → Result
                                                                            // reads Conf once into a shadow copy

    let t = sensor.read_temperature().expect("read_temperature");           // Read temperature, () → f32 °C
                                                                            // decodes Temp, 11 bits, 0.125 °C two's complement
    println!("temperature {:.3} °C", t);
    println!("raw {}", sensor.read_raw().expect("read_raw"));               // Read raw count, () → i16
                                                                            // signed 11-bit count, 0.125 °C per LSB

    println!("config 0x{:02X}", sensor.read_config().expect("read_config")); // Read Conf, () → u8
                                                                            // reset value 0x00
    sensor.write_config(0x00).expect("write_config");                       // Write Conf, (value) → ()
                                                                            // bits 7:5 are forced to 0

    sensor.set_tos(30.0).expect("set_tos");                                 // Set Tos, (celsius) → ()
                                                                            // rounded to 0.5 °C, clamped to -55..+125 °C
    sensor.set_thyst(28.0).expect("set_thyst");                             // Set Thyst, (celsius) → ()
                                                                            // rounded to 0.5 °C, clamped to -55..+125 °C
    println!("Tos {}", sensor.get_tos().expect("get_tos"));                 // Read Tos, () → f32 °C
                                                                            // 9 bits, 0.5 °C per LSB
    println!("Thyst {}", sensor.get_thyst().expect("get_thyst"));           // Read Thyst, () → f32 °C
                                                                            // 9 bits, 0.5 °C per LSB

    sensor.set_fault_queue(2).ok().expect("set_fault_queue");               // Set fault queue, (count) → Result<(), Lm75bError>
                                                                            // 1, 2, 4 or 6 consecutive conversions
    sensor.set_os_polarity(false).expect("set_os_polarity");                // Set OS polarity, (active_high) → ()
                                                                            // OS_POL bit, false = active low
    sensor.set_os_mode(true).expect("set_os_mode");                         // Set OS mode, (interrupt) → ()
                                                                            // OS_COMP_INT bit, true = interrupt mode

    sensor.shutdown().expect("shutdown");                                   // Shut down, () → ()
                                                                            // SHUTDOWN bit, Temp keeps its last value
    println!("shutdown {}", sensor.is_shutdown().expect("is_shutdown"));    // Read shutdown state, () → bool
                                                                            // Conf bit 0
    sensor.wake().expect("wake");                                           // Wake, () → ()
                                                                            // next result after <= 100 ms
    sleep(Duration::from_millis(100));

    println!("OS active {}", sensor.poll_interrupt().expect("poll"));       // Poll the OS model, () → bool
                                                                            // reads Temp (resets an interrupt-mode OS), Tos, Thyst

    sensor.write_config(0x00).expect("write_config");                       // Write Conf, (value) → ()
                                                                            // back to the power-on default
    sensor.set_tos(80.0).expect("set_tos");                                 // Set Tos, (celsius) → ()
    sensor.set_thyst(75.0).expect("set_thyst");                             // Set Thyst, (celsius) → ()
}
