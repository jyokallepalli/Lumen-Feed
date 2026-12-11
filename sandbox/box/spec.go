//go:build linux

// Package box runs one command inside a small, isolated "box": its own process tree, hostname, network
// and view of the file system, with limits on memory, processes and CPU. It is a learning-sized container
// runtime: it uses the same Linux features Docker uses (namespaces, pivot_root, cgroups v2) and nothing else.
package box

import (
	"errors"
	"fmt"
	"io"
	"strconv"
	"strings"
	"time"
)

// Bind makes a directory of the host visible inside the box.
type Bind struct {
	Source   string // path on the host
	Target   string // path inside the box
	ReadOnly bool
}

// Spec describes one run.
type Spec struct {
	Rootfs  string   // directory that becomes "/" inside the box
	Cmd     []string // program and arguments, resolved inside the box
	Env     []string // KEY=value; PATH defaults to the usual directories
	Workdir string   // working directory inside the box ("/" by default)
	Binds   []Bind
	UID     uint32 // user the command runs as (default 65534, "nobody")
	GID     uint32

	WritableRoot bool          // by default "/" is read-only; /tmp and binds are what a command may write to
	Network      bool          // by default the box has no network at all, not even a working loopback
	Memory       int64         // bytes, 0 = no limit
	Pids         int64         // maximum processes, 0 = no limit
	CPUs         float64       // 1.5 = a core and a half, 0 = no limit
	Timeout      time.Duration // 0 = no limit

	Stdin          io.Reader
	Stdout, Stderr io.Writer
}

// Result says how the run ended.
type Result struct {
	ExitCode  int // 128+n if the command was killed by signal n
	TimedOut  bool
	OOMKilled bool // the kernel killed something for using more than Memory
	Duration  time.Duration
}

// setupFailedExit is what the box's init process exits with when it could not build the box.
const setupFailedExit = 125

func (s *Spec) validate() error {
	switch {
	case s.Rootfs == "":
		return errors.New("rootfs is required")
	case len(s.Cmd) == 0:
		return errors.New("a command is required")
	case s.Memory < 0 || s.Pids < 0 || s.CPUs < 0 || s.Timeout < 0:
		return errors.New("limits must not be negative")
	}
	for _, b := range s.Binds {
		if b.Source == "" || !strings.HasPrefix(b.Target, "/") || strings.Contains(b.Target, "..") {
			return fmt.Errorf("bad bind %q -> %q: the target must be an absolute path without '..'", b.Source, b.Target)
		}
	}
	return nil
}

// ParseSize reads "512M", "2G", "64K" or plain bytes.
func ParseSize(text string) (int64, error) {
	t := strings.TrimSpace(strings.ToUpper(text))
	if t == "" {
		return 0, errors.New("empty size")
	}
	mult := int64(1)
	switch t[len(t)-1] {
	case 'K':
		mult = 1 << 10
	case 'M':
		mult = 1 << 20
	case 'G':
		mult = 1 << 30
	}
	if mult != 1 {
		t = t[:len(t)-1]
	}
	n, err := strconv.ParseInt(t, 10, 64)
	if err != nil || n < 0 {
		return 0, fmt.Errorf("bad size %q", text)
	}
	return n * mult, nil
}

// ParseBind reads "host:target" or "host:target:ro".
func ParseBind(text string) (Bind, error) {
	parts := strings.Split(text, ":")
	if len(parts) < 2 || len(parts) > 3 || (len(parts) == 3 && parts[2] != "ro" && parts[2] != "rw") {
		return Bind{}, fmt.Errorf("bad bind %q: use host:target or host:target:ro", text)
	}
	b := Bind{Source: parts[0], Target: parts[1], ReadOnly: len(parts) == 3 && parts[2] == "ro"}
	if b.Source == "" || !strings.HasPrefix(b.Target, "/") || strings.Contains(b.Target, "..") {
		return Bind{}, fmt.Errorf("bad bind %q: the target must be an absolute path without '..'", text)
	}
	return b, nil
}
