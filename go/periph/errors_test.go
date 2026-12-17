package periph

import (
	"errors"
	"fmt"
	"testing"
)

func TestTimeoutErrors(t *testing.T) {
	for _, err := range []error{
		NewTimeoutError("x: timeout"),
		TimeoutErrorf("x: not set within %d ms", 5),
		fmt.Errorf("outer: %w", NewTimeoutError("inner")),
	} {
		if !errors.Is(err, ErrTimeout) {
			t.Errorf("%v does not match ErrTimeout", err)
		}
	}
	if errors.Is(errors.New("bus failed"), ErrTimeout) {
		t.Error("unrelated error matches ErrTimeout")
	}
}
