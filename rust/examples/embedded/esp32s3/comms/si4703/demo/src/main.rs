#![no_std]
#![no_main]

use embedded_hal::delay::DelayNs;
use esp_backtrace as _;
use esp_bootloader_esp_idf::esp_app_desc;
use esp_hal::delay::Delay;
use esp_hal::i2c::master::{Config, I2c};
use esp_println::println;
use periph::chips::comms::{Si4703Full};

esp_app_desc!();

#[esp_hal::main]
fn main() -> ! {
    let peripherals = esp_hal::init(esp_hal::Config::default());

    let i2c = I2c::new(peripherals.I2C0, Config::default())
        .unwrap()
        .with_sda(peripherals.GPIO1)
        .with_scl(peripherals.GPIO2);
    let mut delay = Delay::new();

    let mut fm = Si4703Full::new(i2c, Delay::new(), 87.5, 10, false).expect("init Si4703");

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
        println!("{} kHz  RSSI={} dBuV  {}  {}", (freq * 1000.0) as u32, rssi, stereo, core::str::from_utf8(&name).unwrap_or("?").trim());
        if best.map_or(true, |(_, r)| rssi > r) { best = Some((freq, rssi)); }
    }

    if let Some((freq, _)) = best {
        fm.set_volume(0).unwrap();                                         // Set volume, (level 0-15) → Result<()>
        fm.set_frequency(freq).unwrap();
        for level in 0..=10 {                                       // fade in the strongest station
            fm.set_volume(level).unwrap();
            delay.delay_ms(200);
        }
        println!("Strongest: {} kHz", (freq * 1000.0) as u32);
    }
    fm.standby(true, false).unwrap();                                      // Power down, (enable, audio_high_impedance=false) → Result<()>

    loop {
        delay.delay_ms(1000);
    }
}
