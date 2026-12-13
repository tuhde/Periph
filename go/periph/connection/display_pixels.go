// Pixel formats and conversion for the DisplayConnection pixel-stream mode.
// See specs/transport_display.md.
package connection

import "fmt"

// PixelFormat is the wire format of the pixels sent by SendPixels,
// SendPixels16 and SendFill; it must match what the chip driver programmed
// (COLMOD).
type PixelFormat int

const (
	// PixelFormatRGB565 is 2 bytes per pixel, big-endian.
	PixelFormatRGB565 PixelFormat = iota
	// PixelFormatRGB666 is 3 bytes per pixel: R, G, B with the 6 bits in the
	// upper bits of each byte.
	PixelFormatRGB666
)

// displayScratchSize is the conversion and fill buffer size (a multiple of 2 and 3).
const displayScratchSize = 480

func (f PixelFormat) bytesPerPixel() (int, error) {
	switch f {
	case PixelFormatRGB565:
		return 2, nil
	case PixelFormatRGB666:
		return 3, nil
	}
	return 0, fmt.Errorf("display: unknown pixel format %d", int(f))
}

// putPixel stores the wire bytes of the RGB565 value v at the start of out.
func putPixel(out []byte, v uint16, f PixelFormat) {
	if f == PixelFormatRGB565 {
		out[0], out[1] = byte(v>>8), byte(v)
		return
	}
	out[0] = byte((v>>8)&0xF8 | (v>>13)&0x04)
	out[1] = byte((v >> 3) & 0xFC)
	out[2] = byte((v<<3)&0xF8 | (v>>2)&0x04)
}

// encodePixels converts count pixels to wire bytes and hands them to write in
// scratch-sized pieces.
func encodePixels(scratch []byte, count int, f PixelFormat, pixel func(int) uint16, write func([]byte) error) error {
	bpp, err := f.bytesPerPixel()
	if err != nil {
		return err
	}
	perChunk := len(scratch) / bpp
	for start := 0; start < count; start += perChunk {
		n := min(perChunk, count-start)
		for i := 0; i < n; i++ {
			putPixel(scratch[i*bpp:], pixel(start+i), f)
		}
		if err := write(scratch[:n*bpp]); err != nil {
			return err
		}
	}
	return nil
}

// encodeFill hands the wire bytes of count pixels of one colour to write,
// filling scratch once.
func encodeFill(scratch []byte, color uint16, count int, f PixelFormat, write func([]byte) error) error {
	bpp, err := f.bytesPerPixel()
	if err != nil {
		return err
	}
	if count <= 0 {
		return nil
	}
	n := min(len(scratch)/bpp, count)
	for i := 0; i < n; i++ {
		putPixel(scratch[i*bpp:], color, f)
	}
	for left := count; left > 0; left -= n {
		if err := write(scratch[:min(left, n)*bpp]); err != nil {
			return err
		}
	}
	return nil
}
