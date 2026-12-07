//! Every operation of `Hub75PanelFull` on one 64x32 panel.
#![no_std]
#![no_main]

use core::ptr::addr_of_mut;

use esp_backtrace as _;
use esp_bootloader_esp_idf::esp_app_desc;
use esp_hal::delay::Delay;
use esp_hal::dma::DmaDescriptor;
use esp_hal::gpio::Pin;
use esp_println::println;
use periph::chips::led::hub75_panel::{frame_len, Arrangement, ChainOrder, ChainStart, Hub75PanelFull, PanelError, Rotation};
use periph::connection::hub75::esp32s3::{Esp32S3Engine, Pins};
use periph::connection::hub75::{Dither, Hub75Connection, PanelConfig, TABLE_WORDS};

esp_app_desc!();

// One 64x32 panel, 8 bit planes: 2 x 16 x 8 x 64 words and, with the default
// timing, 2 x 1040 descriptors. Larger arrangements need larger buffers.
const PLANE_WORDS: usize = 2 * 16 * 8 * 64;
const DESCRIPTORS: usize = 2 * 1100;
const FRAME_BYTES: usize = frame_len(64, 32, 1, 1);

static mut PLANES: [u16; PLANE_WORDS] = [0; PLANE_WORDS];
static mut RING: [DmaDescriptor; DESCRIPTORS] = [DmaDescriptor::EMPTY; DESCRIPTORS];
static mut TABLES: [u16; TABLE_WORDS] = [0; TABLE_WORDS];
static mut FRAME: [u8; FRAME_BYTES] = [0; FRAME_BYTES];

/// HUB75 connection on GPIO4-7/15/16 (R1..B2), 18/8/3/42/17 (A..E), 41 (CLK),
/// 40 (LAT) and 2 (OE). A macro, so that the peripherals can be borrowed again
/// after the previous connection has been dropped.
macro_rules! connection {
    ($p:ident) => {{
        let pins = Pins {
            data: [
                $p.GPIO4.reborrow().degrade(),
                $p.GPIO5.reborrow().degrade(),
                $p.GPIO6.reborrow().degrade(),
                $p.GPIO7.reborrow().degrade(),
                $p.GPIO15.reborrow().degrade(),
                $p.GPIO16.reborrow().degrade(),
            ],
            address: [
                Some($p.GPIO18.reborrow().degrade()),
                Some($p.GPIO8.reborrow().degrade()),
                Some($p.GPIO3.reborrow().degrade()),
                Some($p.GPIO42.reborrow().degrade()),
                Some($p.GPIO17.reborrow().degrade()),
            ],
            clk: $p.GPIO41.reborrow().degrade(),
            lat: $p.GPIO40.reborrow().degrade(),
            oe: $p.GPIO2.reborrow().degrade(),
        };
        // SAFETY: only one connection and panel exist at a time.
        let (planes, ring, tables) = unsafe {
            (
                &mut *addr_of_mut!(PLANES),
                &mut *addr_of_mut!(RING),
                &mut *addr_of_mut!(TABLES),
            )
        };
        let engine = Esp32S3Engine::new(
            $p.LCD_CAM.reborrow(),
            $p.DMA_CH0.reborrow(),
            pins,
            planes,
            ring,
        );
        Hub75Connection::new(engine, 10_000_000, tables)
    }};
}

/// The frame buffer; call only when no panel is using it.
macro_rules! frame {
    () => {
        // SAFETY: only one panel exists at a time.
        unsafe { &mut *addr_of_mut!(FRAME) }
    };
}

#[esp_hal::main]
fn main() -> ! {
    let mut p = esp_hal::init(esp_hal::Config::default());
    if let Err(error) = run(&mut p) {
        println!("panel error: {:?}", error);
    }
    loop {}
}

fn run(p: &mut esp_hal::peripherals::Peripherals) -> Result<(), PanelError> {
    let delay = Delay::new();
    let arrangement = Arrangement {                      // Describe the grid, (panels_x, panels_y, chain_start,
        panels_x: 1,                                     //  chain_order, rotation, pixel_map)
        panels_y: 1,
        chain_start: ChainStart::TopRight,
        chain_order: ChainOrder::Progressive,
        rotation: Rotation::Deg0,
        pixel_map: None,
    };
    let settings = PanelConfig {                         // Panel settings, (scan, driver_init, invert_clk, blanking_ns,
        gain: [1.0, 0.9, 0.8],                           //  max_clock_hz, bit_depth, gamma, gain, panel_correction,
        dither: Dither::Ordered,                         //  dither, brightness, min_refresh_hz)
        brightness: 128,
        ..PanelConfig::default()
    };
    let connection = connection!(p);                     // Create HUB75 connection, (engine, clock_hz Hz, tables)
    let mut panel = Hub75PanelFull::new(connection, frame!(), 64, 32, arrangement, &settings)?; // Create panel driver, (connection, buffer, width px, height px, arrangement, settings)
                                                         // configures the panel and starts the refresh
    let w = panel.width() as i32;                        // Read canvas width, () → u32 px
                                                         // width of the whole grid after rotation
    let h = panel.height() as i32;                       // Read canvas height, () → u32 px
                                                         // height of the whole grid after rotation
    println!("canvas {} x {}", w, h);

    panel.fill(0, 0, 40)?;                               // Fill and show, (r, g, b) → Result<()>
                                                         // the only drawing call that shows at once
    delay.delay_millis(1000);
    panel.set_pixel(0, 0, 255, 255, 255);                // Set one pixel, (x px, y px, r, g, b)
                                                         // changes only the buffer
    let (r, _, _) = panel.get_pixel(0, 0);               // Read one pixel, (x px, y px) → (u8, u8, u8)
                                                         // returns what the buffer holds
    panel.fill_rect(8, 8, 16, 8, r, 0, 0);               // Fill a rectangle, (x, y, w, h px, r, g, b)
                                                         // clipped to the canvas
    let mut image = [0u8; 8 * 8 * 3];
    image.chunks_exact_mut(3).for_each(|pixel| pixel[1] = 255);
    panel.blit(32, 8, 8, 8, &image)?;                    // Copy an image, (x, y, w, h px, data RGB888) → Result<()>
                                                         // data holds w * h * 3 bytes, row by row
    panel.show()?;                                       // Show the buffer, () → Result<()>
                                                         // the connection swaps without tearing
    panel.wait_frame()?;                                 // Wait for the swap, () → Result<()>
                                                         // returns when the new frame is on the panel
    delay.delay_millis(1000);

    for _ in 0..w {
        panel.scroll(1, 0);                              // Shift the picture, (dx px, dy px)
                                                         // wraps around the edges
        panel.show()?;                                   // Show the buffer, () → Result<()>
        panel.wait_frame()?;                             // Wait for the swap, () → Result<()>
    }

    panel.set_brightness(32)?;                           // Dim the panel, (level 0–255) → Result<()>
                                                         // acts without show()
    delay.delay_millis(1000);
    panel.off()?;                                        // Show black, () → Result<()>
                                                         // fills the whole canvas
    panel.close();                                       // Release the connection, ()
                                                         // stops the refresh and darkens the panel
    Ok(())
}
