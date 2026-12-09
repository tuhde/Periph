//! Shared drawing code of the e-paper display drivers.
//!
//! [`epd_draw_methods!`] expands to `draw_line`, `draw_rect` and `blit` inside an `impl` block of a driver
//! whose `inner` field provides `set_pixel(x, y, color)`. The routines are the same for every driver because
//! they only call `set_pixel`, so each driver keeps its inherent methods (and its documentation) without
//! repeating the code.

/// Expand to the shared `draw_line`, `draw_rect` and `blit` methods (see the module documentation).
macro_rules! epd_draw_methods {
    () => {
        /// Bresenham line into the framebuffer.
        pub fn draw_line(&mut self, mut x0: i32, mut y0: i32, x1: i32, y1: i32, color: u8) {
            let dx = (x1 - x0).abs();
            let dy = -(y1 - y0).abs();
            let sx = if x0 < x1 { 1 } else { -1 };
            let sy = if y0 < y1 { 1 } else { -1 };
            let mut err = dx + dy;
            loop {
                self.inner.set_pixel(x0, y0, color);
                if x0 == x1 && y0 == y1 {
                    break;
                }
                let e2 = 2 * err;
                if e2 >= dy {
                    err += dy;
                    x0 += sx;
                }
                if e2 <= dx {
                    err += dx;
                    y0 += sy;
                }
            }
        }

        /// Rectangle outline or filled rectangle into the framebuffer.
        pub fn draw_rect(&mut self, x: i32, y: i32, w: i32, h: i32, color: u8, fill: bool) {
            if w <= 0 || h <= 0 {
                return;
            }
            if fill {
                for j in 0..h {
                    for i in 0..w {
                        self.inner.set_pixel(x + i, y + j, color);
                    }
                }
                return;
            }
            self.draw_line(x, y, x + w - 1, y, color);
            self.draw_line(x, y + h - 1, x + w - 1, y + h - 1, color);
            self.draw_line(x, y, x, y + h - 1, color);
            self.draw_line(x + w - 1, y, x + w - 1, y + h - 1, color);
        }

        /// Copy a 1-bit-per-pixel bitmap into the framebuffer.
        ///
        /// Row-major, MSB-first, rows padded to whole bytes. Set bits are drawn in
        /// `color`, clear bits leave the framebuffer unchanged.
        pub fn blit(&mut self, x: i32, y: i32, data: &[u8], w: i32, h: i32, color: u8) {
            if w <= 0 || h <= 0 {
                return;
            }
            let row_bytes = ((w + 7) / 8) as usize;
            for j in 0..h {
                for i in 0..w {
                    let byte = data[j as usize * row_bytes + (i as usize >> 3)];
                    if byte & (0x80 >> (i & 7)) != 0 {
                        self.inner.set_pixel(x + i, y + j, color);
                    }
                }
            }
        }
    };
}

pub(crate) use epd_draw_methods;
