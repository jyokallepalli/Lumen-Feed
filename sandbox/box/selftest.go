//go:build linux

package box

import (
	"bytes"
	"context"
	"fmt"
	"io"
	"os"
	"path/filepath"
	"strings"
	"time"
)

// Check is one thing the selftest looks at.
type Check struct {
	Name   string
	Status string // "PASS", "FAIL" or "SKIP"
	Detail string
}

// Selftest builds a tiny root file system (just this program) and checks, from inside boxes, that each
// promise holds: separate processes, hostname, files, network and privileges, and that the limits bite.
// Checks that need cgroup v2 are skipped, with the reason, where it is not available.
func Selftest() []Check {
	dir, err := os.MkdirTemp("", "lumenbox-selftest")
	if err != nil {
		return []Check{{"prepare", "FAIL", err.Error()}}
	}
	defer removeAll(dir)
	self, err := os.Executable()
	if err != nil {
		return []Check{{"prepare", "FAIL", err.Error()}}
	}
	rootfs := filepath.Join(dir, "rootfs")
	if err := os.MkdirAll(rootfs, 0o755); err != nil {
		return []Check{{"prepare", "FAIL", err.Error()}}
	}
	if err := copyFile(self, filepath.Join(rootfs, "probe"), 0o755); err != nil {
		return []Check{{"prepare", "FAIL", err.Error()}}
	}
	hostSecret := filepath.Join(dir, "host-secret.txt")
	_ = os.WriteFile(hostSecret, []byte("secret"), 0o644)
	shared := filepath.Join(dir, "shared")
	_ = os.MkdirAll(shared, 0o777)
	_ = os.Chmod(shared, 0o777)
	_ = os.WriteFile(filepath.Join(shared, "in.txt"), []byte("hello from the host"), 0o644)

	run := func(spec Spec, probeArgs ...string) (string, Result, error) {
		var out bytes.Buffer
		spec.Rootfs = rootfs
		spec.Cmd = append([]string{"/probe", "__probe"}, probeArgs...)
		spec.Stdout, spec.Stderr = &out, &out
		res, err := Run(context.Background(), spec)
		return strings.TrimSpace(out.String()), res, err
	}
	var checks []Check
	add := func(name string, ok bool, detail string) {
		status := "PASS"
		if !ok {
			status = "FAIL"
		}
		checks = append(checks, Check{name, status, detail})
	}
	skip := func(name, why string) { checks = append(checks, Check{name, "SKIP", why}) }

	out, _, err := run(Spec{}, "whoami")
	add("runs as PID 1 in its own hostname, as nobody", err == nil && strings.Contains(out, "pid=1 ") &&
		strings.Contains(out, "host=lumenbox") && strings.Contains(out, "uid=65534"), out+errText(err))

	out, _, _ = run(Spec{}, "ls", "/")
	add("sees only its own root directory", out == "dev probe proc tmp", out)

	out, _, _ = run(Spec{}, "read", hostSecret)
	add("cannot read host files", strings.HasPrefix(out, "error:"), out)

	out, _, _ = run(Spec{}, "write", "/x")
	add("root directory is read-only", strings.Contains(out, "read-only"), out)

	out, _, _ = run(Spec{}, "write", "/tmp/x")
	add("/tmp is writable", out == "ok", out)

	out, _, _ = run(Spec{}, "net")
	add("has no network", !strings.Contains(out, "eth") && !strings.Contains(out, "up=true"), out)

	out, _, _ = run(Spec{}, "mount")
	add("cannot mount (privileges dropped)", strings.Contains(out, "error:"), out)

	out, _, _ = run(Spec{}, "capeff")
	add("has no capabilities and no_new_privs", strings.Contains(out, "CapEff:\t0000000000000000") &&
		strings.Contains(out, "NoNewPrivs:\t1"), strings.ReplaceAll(out, "\n", " "))

	out, _, _ = run(Spec{Binds: []Bind{{Source: shared, Target: "/work", ReadOnly: true}}}, "read", "/work/in.txt")
	add("bind mount shows a host directory", out == "hello from the host", out)

	out, _, _ = run(Spec{Binds: []Bind{{Source: shared, Target: "/work", ReadOnly: true}}}, "write", "/work/out.txt")
	add("read-only bind mount cannot be written", strings.Contains(out, "read-only"), out)

	out, _, _ = run(Spec{UID: 0, GID: 0, Binds: []Bind{{Source: shared, Target: "/work"}}}, "write", "/work/out.txt", "from the box")
	data, _ := os.ReadFile(filepath.Join(shared, "out.txt"))
	// uid 0 and gid 0 mean "use the default", so this runs as nobody; a writable directory still works.
	add("writable bind mount carries results out", out == "ok" && string(data) == "from the box", out)

	_, res, _ := run(Spec{}, "exit", "7")
	add("reports the command's exit code", res.ExitCode == 7, fmt.Sprint(res.ExitCode))

	start := time.Now()
	_, res, _ = run(Spec{Timeout: 400 * time.Millisecond}, "sleep", "30")
	add("timeout kills the box", res.TimedOut && time.Since(start) < 5*time.Second, fmt.Sprintf("timedOut=%v after %v", res.TimedOut, time.Since(start).Round(time.Millisecond)))

	if !cgroupsAvailable() {
		why := "cgroup v2 with cpu, memory and pids controllers not available here"
		skip("memory limit stops a greedy command", why)
		skip("process limit stops a fork bomb", why)
		skip("cpu limit slows a busy loop", why)
		return checks
	}

	out, res, _ = run(Spec{Memory: 64 << 20}, "mem", "400")
	add("memory limit stops a greedy command", res.OOMKilled && res.ExitCode != 0 && !strings.Contains(out, "allocated 400"),
		fmt.Sprintf("oom=%v exit=%d %s", res.OOMKilled, res.ExitCode, out))

	out, _, _ = run(Spec{Pids: 20}, "fork", "200")
	started := strings.TrimPrefix(out, "started ")
	add("process limit stops a fork bomb", started != "200" && started != "", out)

	startSpin := time.Now()
	_, _, _ = run(Spec{CPUs: 0.2}, "spin", "0.3")
	took := time.Since(startSpin)
	// 0.3 s of work at a 20% CPU quota needs about 1.5 s of wall time (a loose check: just clearly slower).
	add("cpu limit slows a busy loop", took > 800*time.Millisecond, took.Round(time.Millisecond).String())
	return checks
}

func errText(err error) string {
	if err == nil {
		return ""
	}
	return " (" + err.Error() + ")"
}

func copyFile(from, to string, mode os.FileMode) error {
	in, err := os.Open(from)
	if err != nil {
		return err
	}
	defer in.Close()
	out, err := os.OpenFile(to, os.O_CREATE|os.O_WRONLY|os.O_TRUNC, mode)
	if err != nil {
		return err
	}
	if _, err := io.Copy(out, in); err != nil {
		out.Close()
		return err
	}
	return out.Close()
}

// removeAll deletes a directory tree, ignoring errors (boxes have already gone, so nothing is mounted).
func removeAll(dir string) { _ = os.RemoveAll(dir) }
