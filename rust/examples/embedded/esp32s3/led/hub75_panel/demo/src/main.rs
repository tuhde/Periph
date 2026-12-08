//! Bring up a single panel or a chain: orientation, dark gradient, animation.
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
use periph::connection::hub75::{Dither, Engine, Hub75Connection, PanelConfig, TABLE_WORDS};

esp_app_desc!();

// Size of one panel and the arrangement of the grid, as seen from the front.
const WIDTH: u16 = 64;
const HEIGHT: u16 = 32;
const PANELS_X: u16 = 1;
const PANELS_Y: u16 = 1;
const CHAIN_START: ChainStart = ChainStart::TopRight;
const CHAIN_ORDER: ChainOrder = ChainOrder::Progressive;
const ROTATION: Rotation = Rotation::Deg0;

// Buffers for 8 bit planes; 1100 descriptors per ring cover the default timing.
const PLANE_WORDS: usize =
    2 * (HEIGHT as usize / 2) * 8 * WIDTH as usize * PANELS_X as usize * PANELS_Y as usize;
const DESCRIPTORS: usize = 2 * 1100;
const FRAME_BYTES: usize = frame_len(WIDTH, HEIGHT, PANELS_X, PANELS_Y);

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

fn arrangement() -> Arrangement {
    Arrangement {
        panels_x: PANELS_X,
        panels_y: PANELS_Y,
        chain_start: CHAIN_START,
        chain_order: CHAIN_ORDER,
        rotation: ROTATION,
        pixel_map: None,
    }
}

fn settings(dither: Dither) -> PanelConfig<'static> {
    PanelConfig { dither, brightness: 128, ..PanelConfig::default() }
}

/// Chain position of the panel that shows canvas pixel `(x, y)`.
fn chain_position(x: i32, y: i32) -> i32 {
    let (panels_x, panels_y) = (PANELS_X as i32, PANELS_Y as i32);
    let (width, height) = (WIDTH as i32, HEIGHT as i32);
    let (grid_width, grid_height) = (panels_x * width, panels_y * height);
    let (gx, gy) = match ROTATION {
        Rotation::Deg0 => (x, y),
        Rotation::Deg90 => (grid_width - 1 - y, x),
        Rotation::Deg180 => (grid_width - 1 - x, grid_height - 1 - y),
        Rotation::Deg270 => (y, grid_height - 1 - x),
    };
    let column = gx / width;
    let mut row = gy / height;
    if matches!(CHAIN_START, ChainStart::BottomRight | ChainStart::BottomLeft) {
        row = panels_y - 1 - row;
    }
    let mut from_right = matches!(CHAIN_START, ChainStart::TopRight | ChainStart::BottomRight);
    if CHAIN_ORDER == ChainOrder::Serpentine && row % 2 == 1 {
        from_right = !from_right;
    }
    row * panels_x + if from_right { panels_x - 1 - column } else { column }
}

/// A red marker and `n + 1` white squares on each panel.
fn orientation<E: Engine>(panel: &mut Hub75PanelFull<'_, '_, E>) -> Result<(), PanelError> {
    let turned = matches!(ROTATION, Rotation::Deg90 | Rotation::Deg270);
    let (cell_width, cell_height) = if turned {
        (HEIGHT as i32, WIDTH as i32)
    } else {
        (WIDTH as i32, HEIGHT as i32)
    };
    for top in (0..panel.height() as i32).step_by(cell_height as usize) {  // Read canvas height, () → u32 px
        for left in (0..panel.width() as i32).step_by(cell_width as usize) {  // Read canvas width, () → u32 px
            panel.fill_rect(left, top, 4, 4, 255, 0, 0);   // Fill a rectangle, (x, y, w, h px, r, g, b)
            let per_line = cell_width / 4;
            for i in 0..=chain_position(left, top) {
                panel.fill_rect(left + 4 * (i % per_line), // Fill a rectangle, (x, y, w, h px, r, g, b)
                                top + 6 + 4 * (i / per_line), 2, 2, 255, 255, 255);
            }
        }
    }
    panel.show()                                           // Show the buffer, () → Result<()>
}

/// A horizontal ramp over the lowest quarter of the input range.
fn dark_gradient<E: Engine>(panel: &mut Hub75PanelFull<'_, '_, E>) -> Result<(), PanelError> {
    let (width, height) = (panel.width() as i32, panel.height() as i32);  // Read canvas size, () → u32 px
    for x in 0..width {
        let value = (x * 63 / (width - 1)) as u8;
        panel.fill_rect(x, 0, 1, height, value, value, value);  // Fill a rectangle, (x, y, w, h px, r, g, b)
    }
    panel.show()                                           // Show the buffer, () → Result<()>
}

fn run(p: &mut esp_hal::peripherals::Peripherals) -> Result<(), PanelError> {
    let delay = Delay::new();
    {
        let connection = connection!(p);                   // Create HUB75 connection, (engine, clock_hz Hz, tables)
        let mut panel = Hub75PanelFull::new(connection, frame!(), WIDTH, HEIGHT, arrangement(), &settings(Dither::None))?; // Create panel driver, (connection, buffer, width px, height px, arrangement, settings)

        // --- Orientation check ---
        // A marker outside the top left corner or a wrong number of squares shows
        // a wrong arrangement or a panel mounted the wrong way round.
        orientation(&mut panel)?;
        delay.delay_millis(5000);

        // --- Dark gradient without dithering ---
        // The lowest quarter of the input range is where gamma 2.2 rounds many
        // values to black.
        panel.off()?;                                      // Show black, () → Result<()>
        dark_gradient(&mut panel)?;
        delay.delay_millis(5000);
        panel.close();                                     // Release the connection, ()
    }

    // --- Dark gradient with ordered dithering ---
    // Dithering is fixed at start, so this needs a new connection and driver.
    let connection = connection!(p);                       // Create HUB75 connection, (engine, clock_hz Hz, tables)
    let mut panel = Hub75PanelFull::new(connection, frame!(), WIDTH, HEIGHT, arrangement(), &settings(Dither::Ordered))?; // Create panel driver, (connection, buffer, width px, height px, arrangement, settings)
    dark_gradient(&mut panel)?;
    delay.delay_millis(5000);

    // --- Bouncing square ---
    // The square crosses every panel border; wait_frame() paces the animation to
    // the panel refresh, so no frame is skipped.
    panel.fill(0, 0, 0)?;                                  // Fill and show, (r, g, b) → Result<()>
    let size = 8;
    let (mut x, mut y, mut dx, mut dy) = (0i32, 0i32, 1i32, 1i32);
    for _ in 0..1000 {
        panel.fill_rect(x, y, size, size, 0, 0, 0);        // Fill a rectangle, (x, y, w, h px, r, g, b)
        if x + dx < 0 || x + dx > panel.width() as i32 - size {   // Read canvas width, () → u32 px
            dx = -dx;
        }
        if y + dy < 0 || y + dy > panel.height() as i32 - size {  // Read canvas height, () → u32 px
            dy = -dy;
        }
        x += dx;
        y += dy;
        panel.fill_rect(x, y, size, size, 0, 160, 255);    // Fill a rectangle, (x, y, w, h px, r, g, b)
        panel.show()?;                                     // Show the buffer, () → Result<()>
        panel.wait_frame()?;                               // Wait for the swap, () → Result<()>
    }

    panel.off()?;                                          // Show black, () → Result<()>
    panel.close();                                         // Release the connection, ()
    Ok(())
}

#[esp_hal::main]
fn main() -> ! {
    let mut p = esp_hal::init(esp_hal::Config::default());
    if let Err(error) = run(&mut p) {
        println!("panel error: {:?}", error);
    }
    loop {}
}
