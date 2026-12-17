package pressure

import (
	"errors"
	"testing"

	"github.com/tuhde/Periph/go/periph/connection"
)

type lps22dfStuck struct{ connection.RegisterConnection }

func (lps22dfStuck) ReadReg(reg uint32, n int) ([]byte, error) { return make([]byte, n), nil }

// STATUS stays 0: the data-ready wait gives up (#966).
func TestLPS22DFDataReadyTimeout(t *testing.T) {
	d := &LPS22DFMinimal{connection: lps22dfStuck{}}
	if _, err := d.Pressure(); !errors.Is(err, ErrLPS22DFTimeout) {
		t.Fatalf("Pressure: got %v, want ErrLPS22DFTimeout", err)
	}
}
