package display

// Shared drawing code of the e-paper display drivers. The line, rectangle and bitmap routines only call
// the driver's SetPixel; the plane routines implement the 1 bit per pixel framebuffer (row-major, MSB
// first, 1 = white, an optional red plane that is allocated on the first red pixel) used by most drivers.

const (
	epdBlack uint8 = 0
	epdWhite uint8 = 1
	epdRed   uint8 = 2
)

func epdAbs(v int) int {
	if v < 0 {
		return -v
	}
	return v
}

// epdDrawLine draws a Bresenham line through set.
func epdDrawLine(set func(x, y int, color uint8), x0, y0, x1, y1 int, color uint8) {
	dx := epdAbs(x1 - x0)
	dy := -epdAbs(y1 - y0)
	sx, sy := 1, 1
	if x0 >= x1 {
		sx = -1
	}
	if y0 >= y1 {
		sy = -1
	}
	err := dx + dy
	for {
		set(x0, y0, color)
		if x0 == x1 && y0 == y1 {
			break
		}
		e2 := 2 * err
		if e2 >= dy {
			err += dy
			x0 += sx
		}
		if e2 <= dx {
			err += dx
			y0 += sy
		}
	}
}

// epdDrawRect draws a rectangle outline (with line) or a filled rectangle (with set).
func epdDrawRect(set func(x, y int, color uint8), line func(x0, y0, x1, y1 int, color uint8),
	x, y, w, h int, color uint8, fill bool) {
	if w <= 0 || h <= 0 {
		return
	}
	if fill {
		for j := 0; j < h; j++ {
			for i := 0; i < w; i++ {
				set(x+i, y+j, color)
			}
		}
		return
	}
	line(x, y, x+w-1, y, color)
	line(x, y+h-1, x+w-1, y+h-1, color)
	line(x, y, x, y+h-1, color)
	line(x+w-1, y, x+w-1, y+h-1, color)
}

// epdBlit copies a 1-bit-per-pixel bitmap (row-major, MSB-first, rows padded to whole bytes) through set.
func epdBlit(set func(x, y int, color uint8), x, y int, data []byte, w, h int, color uint8) {
	if w <= 0 || h <= 0 {
		return
	}
	rowBytes := (w + 7) / 8
	for j := 0; j < h; j++ {
		for i := 0; i < w; i++ {
			if data[j*rowBytes+(i>>3)]&(0x80>>uint(i&7)) != 0 {
				set(x+i, y+j, color)
			}
		}
	}
}

// epdClear fills the black/white plane with one colour; the red plane (allocated on demand) is filled
// when color is red and cleared otherwise.
func epdClear(bw []byte, red *[]byte, size int, color uint8) {
	fill := byte(0x00)
	if color == epdWhite {
		fill = 0xFF
	}
	for i := range bw {
		bw[i] = fill
	}
	if color == epdRed {
		if *red == nil {
			*red = make([]byte, size)
		}
		for i := range *red {
			(*red)[i] = 0xFF
		}
	} else if *red != nil {
		for i := range *red {
			(*red)[i] = 0
		}
	}
}

// epdSetPixel sets one pixel of the planes; out-of-range coordinates are ignored.
func epdSetPixel(bw []byte, red *[]byte, size, width, height, rowBytes, x, y int, color uint8) {
	if x < 0 || y < 0 || x >= width || y >= height {
		return
	}
	index := y*rowBytes + (x >> 3)
	mask := byte(0x80 >> uint(x&7))
	if color == epdWhite {
		bw[index] |= mask
	} else {
		bw[index] &^= mask
	}
	if color == epdRed {
		if *red == nil {
			*red = make([]byte, size)
		}
		(*red)[index] |= mask
	} else if *red != nil {
		(*red)[index] &^= mask
	}
}

// epdGetPixel returns the colour of one pixel of the planes (black when out of range).
func epdGetPixel(bw, red []byte, width, height, rowBytes, x, y int) uint8 {
	if x < 0 || y < 0 || x >= width || y >= height {
		return epdBlack
	}
	index := y*rowBytes + (x >> 3)
	mask := byte(0x80 >> uint(x&7))
	if red != nil && red[index]&mask != 0 {
		return epdRed
	}
	if bw[index]&mask != 0 {
		return epdWhite
	}
	return epdBlack
}
