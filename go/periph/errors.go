package periph

import (
	"errors"
	"fmt"
)

// ErrTimeout is matched, with errors.Is, by every error a driver or connection
// returns because a chip did not respond or finish in time. It distinguishes
// "too slow" from a failed bus transfer.
var ErrTimeout = errors.New("periph: timeout")

type timeoutError struct{ msg string }

func (e *timeoutError) Error() string        { return e.msg }
func (e *timeoutError) Is(target error) bool { return target == ErrTimeout }

// Timeout reports true, following the net.Error convention.
func (e *timeoutError) Timeout() bool { return true }

// NewTimeoutError returns an error with the given message that matches ErrTimeout.
func NewTimeoutError(msg string) error { return &timeoutError{msg} }

// TimeoutErrorf is NewTimeoutError with a format string.
func TimeoutErrorf(format string, args ...any) error {
	return &timeoutError{fmt.Sprintf(format, args...)}
}
