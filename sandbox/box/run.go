//go:build linux

package box

import (
	"context"
	"crypto/rand"
	"encoding/hex"
	"encoding/json"
	"errors"
	"fmt"
	"os"
	"os/exec"
	"runtime"
	"sync/atomic"
	"syscall"
	"time"
)

// initConfig is what the parent tells the box's init process (through an environment variable).
type initConfig struct {
	Rootfs       string
	Cmd          []string
	Env          []string
	Workdir      string
	Binds        []Bind
	UID, GID     uint32
	WritableRoot bool
}

const initEnv = "LUMENBOX_INIT"

// Run starts the command in a new box and waits for it. It must run as root (or with the matching
// capabilities). Cancelling ctx or exceeding Spec.Timeout kills everything in the box.
func Run(ctx context.Context, s Spec) (Result, error) {
	if err := s.validate(); err != nil {
		return Result{}, err
	}
	if s.UID == 0 && s.GID == 0 {
		s.UID, s.GID = 65534, 65534
	}
	if s.Workdir == "" {
		s.Workdir = "/"
	}
	if s.Timeout > 0 {
		var cancel context.CancelFunc
		ctx, cancel = context.WithTimeout(ctx, s.Timeout)
		defer cancel()
	}

	cg, err := newCgroup(randomName(), &s)
	if err != nil {
		return Result{}, err
	}
	if cg != nil {
		defer cg.remove()
	}

	config, err := json.Marshal(initConfig{
		Rootfs: s.Rootfs, Cmd: s.Cmd, Env: s.Env, Workdir: s.Workdir, Binds: s.Binds,
		UID: s.UID, GID: s.GID, WritableRoot: s.WritableRoot,
	})
	if err != nil {
		return Result{}, err
	}

	// The box's first process waits on this pipe until the limits are in place, so the command can never
	// run for even a moment without them.
	ready, release, err := os.Pipe()
	if err != nil {
		return Result{}, err
	}
	defer release.Close()

	cmd := exec.Command("/proc/self/exe", "__init__")
	cmd.Env = []string{initEnv + "=" + string(config)}
	cmd.ExtraFiles = []*os.File{ready} // becomes file descriptor 3 in the child
	cmd.Stdin, cmd.Stdout, cmd.Stderr = s.Stdin, s.Stdout, s.Stderr
	flags := uintptr(syscall.CLONE_NEWNS | syscall.CLONE_NEWPID | syscall.CLONE_NEWUTS | syscall.CLONE_NEWIPC)
	if !s.Network {
		flags |= syscall.CLONE_NEWNET
	}
	cmd.SysProcAttr = &syscall.SysProcAttr{Cloneflags: flags, Pdeathsig: syscall.SIGKILL}

	// Pdeathsig is tied to the operating-system thread that starts the child, so keep this goroutine on it.
	runtime.LockOSThread()
	defer runtime.UnlockOSThread()

	start := time.Now()
	if err := cmd.Start(); err != nil {
		ready.Close()
		return Result{}, fmt.Errorf("start box: %w", err)
	}
	ready.Close()
	if cg != nil {
		if err := cg.add(cmd.Process.Pid); err != nil {
			_ = cmd.Process.Kill()
			_ = cmd.Wait()
			return Result{}, err
		}
	}
	if _, err := release.Write([]byte{1}); err != nil {
		_ = cmd.Process.Kill()
		_ = cmd.Wait()
		return Result{}, fmt.Errorf("release box: %w", err)
	}

	var timedOut atomic.Bool
	done := make(chan struct{})
	go func() {
		select {
		case <-ctx.Done():
			timedOut.Store(errors.Is(ctx.Err(), context.DeadlineExceeded))
			// The box's first process is PID 1 of its own PID namespace: when it dies, the kernel
			// kills every other process in the box too.
			_ = cmd.Process.Kill()
		case <-done:
		}
	}()
	waitErr := cmd.Wait()
	close(done)

	result := Result{Duration: time.Since(start), TimedOut: timedOut.Load()}
	if cg != nil {
		result.OOMKilled = cg.oomKills() > 0
	}
	var exit *exec.ExitError
	switch {
	case waitErr == nil:
	case errors.As(waitErr, &exit):
		if ws, ok := exit.Sys().(syscall.WaitStatus); ok && ws.Signaled() {
			result.ExitCode = 128 + int(ws.Signal())
		} else {
			result.ExitCode = exit.ExitCode()
		}
	default:
		return result, waitErr
	}
	return result, nil
}

func randomName() string {
	b := make([]byte, 6)
	_, _ = rand.Read(b)
	return "box-" + hex.EncodeToString(b)
}
