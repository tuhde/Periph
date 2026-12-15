use linux_embedded_hal::{Delay, I2cdev};
use periph::chips::comms::{Si4703Full};
use embedded_hal::delay::DelayNs;

fn main() {
    let i2c_bus: u8 = std::env::var("I2C_BUS").ok().and_then(|v| v.parse().ok()).unwrap_or(1);
    let dev = I2cdev::new(format!("/dev/i2c-{}", i2c_bus)).expect("open i2c bus");
    let mut delay = Delay;

    let mut fm = Si4703Full::new(dev, Delay, 87.5, 10, false).expect("init Si4703");

    // --- FM band scanner ---
    // Tune to the bottom of the band, then seek upward until the band limit
    // (SKMODE=1, the default, makes seek() return None there).
    fm.set_frequency(87.5).unwrap();                                       // Tune to the bottom of the band, (frequency_mhz) → Result<()>
    if fm.has_rds() { fm.enable_rds(true).unwrap(); }                      // Enable RDS on a Si4703, (enable) → Result<()>

    let mut best: Option<(f32, u8)> = None;
    while let Some(freq) = fm.seek(true).unwrap() {                        // Seek next station, (up=true) → Option<f32> — None at the band limit
        let rssi = fm.signal_strength().unwrap();                          // Read RSSI, () → u8 dBuV
        let stereo = if fm.is_stereo().unwrap() { "stereo" } else { "mono" }; // Stereo indicator, () → bool
        let mut name = [b' '; 8];
        if fm.has_rds() {
            // Program service name: group 0A/0B, two characters per segment (block B bits 1:0)
            let mut waited = 0;
            while waited < 3000 {
                if let Some([_, b, _, d]) = fm.read_rds_group(2).unwrap() { // Read raw RDS blocks, (max_errors=2) → Option<[u16; 4]>
                    if b >> 12 == 0 {
                        let seg = (b & 0x03) as usize;
                        name[seg * 2] = (d >> 8) as u8;
                        name[seg * 2 + 1] = (d & 0xFF) as u8;
                    }
                }
                delay.delay_ms(40);
                waited += 40;
            }
        }
        println!("{:6.2} MHz  RSSI={:3} dBuV  {}  {}", freq, rssi, stereo, core::str::from_utf8(&name).unwrap_or("?").trim());
        if best.map_or(true, |(_, r)| rssi > r) { best = Some((freq, rssi)); }
    }

    if let Some((freq, _)) = best {
        fm.set_volume(0).unwrap();                                         // Set volume, (level 0-15) → Result<()>
        fm.set_frequency(freq).unwrap();
        for level in 0..=10 {                                       // fade in the strongest station
            fm.set_volume(level).unwrap();
            delay.delay_ms(200);
        }
        println!("Strongest: {:.2} MHz", freq);
    }
    fm.standby(true, false).unwrap();                                      // Power down, (enable, audio_high_impedance=false) → Result<()>
}
