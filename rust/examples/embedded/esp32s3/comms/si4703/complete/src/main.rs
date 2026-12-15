#![no_std]
#![no_main]

use embedded_hal::delay::DelayNs;
use esp_backtrace as _;
use esp_bootloader_esp_idf::esp_app_desc;
use esp_hal::delay::Delay;
use esp_hal::i2c::master::{Config, I2c};
use esp_println::println;
use periph::chips::comms::{si4703::{BAND_US_EUROPE, GPIO_HIGH_Z, SOURCE_SEEK_TUNE_COMPLETE, SPACE_100K}, Si4703Full};

esp_app_desc!();

#[esp_hal::main]
fn main() -> ! {
    let peripherals = esp_hal::init(esp_hal::Config::default());

    let i2c = I2c::new(peripherals.I2C0, Config::default())
        .unwrap()
        .with_sda(peripherals.GPIO1)
        .with_scl(peripherals.GPIO2);
    let mut delay = Delay::new();

    // The chip must have been reset into 2-wire mode since power-on (see si4703::reset_2wire:
    // pass an esp_hal::gpio::Output wired to RST before creating the I2C bus).
    let mut fm = Si4703Full::new(i2c, Delay::new(), 100.0, 8, false).expect("init Si4703");      // Create Si4703 driver, (i2c, delay, frequency_mhz, volume, crystal_oscillator) → Result<Si4703Full>

    fm.set_frequency(97.5).unwrap();                                       // Tune to frequency, (frequency_mhz) → Result<()> — nearest channel; blocks until STC
    println!("{} kHz", (fm.frequency().unwrap() * 1000.0) as u32);                        // Read tuned frequency, () → f32 MHz
    fm.set_volume(10).unwrap();                                            // Set volume, (level 0-15) → Result<()>
    fm.mute(false).unwrap();                                               // Mute/unmute, (enable) → Result<()>
    println!("{:?}", fm.seek(true).unwrap());                              // Seek next station, (up=true) → Option<f32> MHz

    fm.configure(BAND_US_EUROPE, SPACE_100K, 50, false).unwrap();          // Configure tuner, (band, space, de_emphasis_us=50, seek_wrap=false) → Result<()> — re-tunes
    fm.configure_seek(25, 4, 8).unwrap();                                  // Set seek qualifiers, (threshold 0-127, snr 0-7, impulse 0-15) → Result<()>
    fm.set_mono(false).unwrap();                                           // Force mono/allow stereo, (enable) → Result<()>
    fm.set_softmute(true, 0, 0).unwrap();                                  // Configure soft mute, (enable, rate 0-3, attenuation 0-3) → Result<()>
    fm.set_extended_volume_range(false).unwrap();                          // Lower the volume range by 30 dB, (enable) → Result<()>
    fm.set_stereo_blend(0).unwrap();                                       // Stereo/mono blend range, (range 0-3) → Result<()>
    fm.set_agc(true).unwrap();                                             // Enable the AGC, (enable) → Result<()>
    fm.set_gpio(1, GPIO_HIGH_Z).unwrap();                                  // Configure GPIO1..3, (pin, mode) → Result<()>

    println!("rssi {} dBuV", fm.signal_strength().unwrap());               // Read RSSI, () → u8 dBuV 0-75
    println!("stereo {}", fm.is_stereo().unwrap());                        // Stereo indicator, () → bool
    println!("station {}", fm.is_station().unwrap());                      // Real station?, () → bool
    println!("{:?}", fm.part_info());                                      // Part identification, () → (device, revision, firmware)

    if fm.has_rds() {                                                      // Si4703 only, () → bool
        fm.enable_rds(true).unwrap();                                      // Enable RDS, (enable) → Result<()>
        delay.delay_ms(1000);
        println!("sync {}", fm.rds_synchronized().unwrap());               // RDS synchronised, () → bool
        println!("ready {}", fm.rds_ready().unwrap());                     // RDS group ready, () → bool
        println!("{:?}", fm.read_rds_group(2).unwrap());                   // Read raw RDS blocks, (max_errors=2) → Option<[u16; 4]>
    }

    fm.enable_interrupt(SOURCE_SEEK_TUNE_COMPLETE).unwrap();               // Enable GPIO2 interrupt, (source) → Result<()> — no callback in this port: read the pin yourself
    println!("{}", fm.poll_interrupt().unwrap());                          // Pending sources, () → u8 SOURCE_* bits
    fm.disable_interrupt(SOURCE_SEEK_TUNE_COMPLETE).unwrap();              // Disable interrupt, (source) → Result<()>

    fm.standby(true, false).unwrap();                                      // Power down, (enable, audio_high_impedance=false) → Result<()>
    delay.delay_ms(10);
    fm.standby(false, false).unwrap();                                     // Power up and re-tune

    loop {
        delay.delay_ms(1000);
    }
}
