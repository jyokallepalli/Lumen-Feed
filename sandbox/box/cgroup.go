//go:build linux

package box

import (
	"errors"
	"fmt"
	"os"
	"path/filepath"
	"strconv"
	"strings"
	"time"
)

// cgroupRoot is where the cgroup v2 file system is mounted (a variable so tests can point it elsewhere).
var cgroupRoot = "/sys/fs/cgroup"

// cgroup is one directory of the cgroup v2 file system. Writing numbers into its files is how the kernel
// is told to limit the processes inside it.
type cgroup struct{ dir string }

// cgroupsAvailable reports whether memory, pids and cpu can be limited (cgroup v2 with those controllers).
func cgroupsAvailable() bool {
	data, err := os.ReadFile(filepath.Join(cgroupRoot, "cgroup.controllers"))
	if err != nil {
		return false
	}
	have := " " + strings.TrimSpace(string(data)) + " "
	for _, c := range []string{"cpu", "memory", "pids"} {
		if !strings.Contains(have, " "+c+" ") {
			return false
		}
	}
	return true
}

func writeFile(path, value string) error {
	if err := os.WriteFile(path, []byte(value), 0o644); err != nil {
		return fmt.Errorf("write %s to %s: %w", strings.TrimSpace(value), path, err)
	}
	return nil
}

// newCgroup creates /sys/fs/cgroup/lumenbox/<name> and applies the limits. A limit that cannot be applied
// is an error: running a box without the limit that was asked for would be worse than not running it.
func newCgroup(name string, s *Spec) (*cgroup, error) {
	if s.Memory == 0 && s.Pids == 0 && s.CPUs == 0 {
		return nil, nil
	}
	if !cgroupsAvailable() {
		return nil, errors.New("cgroup v2 with the cpu, memory and pids controllers is not available (see README)")
	}
	base := filepath.Join(cgroupRoot, "lumenbox")
	if err := os.MkdirAll(base, 0o755); err != nil {
		return nil, err
	}
	// Controllers must be switched on in each parent before a child directory can use them.
	_ = writeFile(filepath.Join(cgroupRoot, "cgroup.subtree_control"), "+cpu +memory +pids")
	if err := writeFile(filepath.Join(base, "cgroup.subtree_control"), "+cpu +memory +pids"); err != nil {
		return nil, err
	}
	dir := filepath.Join(base, name)
	if err := os.Mkdir(dir, 0o755); err != nil {
		return nil, err
	}
	cg := &cgroup{dir: dir}
	fail := func(err error) (*cgroup, error) {
		cg.remove()
		return nil, err
	}
	if s.Memory > 0 {
		if err := writeFile(filepath.Join(dir, "memory.max"), strconv.FormatInt(s.Memory, 10)); err != nil {
			return fail(err)
		}
		// No swap: a box that is over its memory must be stopped, not slowed down by the disk.
		_ = writeFile(filepath.Join(dir, "memory.swap.max"), "0")
	}
	if s.Pids > 0 {
		if err := writeFile(filepath.Join(dir, "pids.max"), strconv.FormatInt(s.Pids, 10)); err != nil {
			return fail(err)
		}
	}
	if s.CPUs > 0 {
		const period = 100000 // microseconds
		if err := writeFile(filepath.Join(dir, "cpu.max"), fmt.Sprintf("%d %d", int64(s.CPUs*period), period)); err != nil {
			return fail(err)
		}
	}
	return cg, nil
}

func (c *cgroup) add(pid int) error {
	return writeFile(filepath.Join(c.dir, "cgroup.procs"), strconv.Itoa(pid))
}

// oomKills is how many processes the kernel killed here for running out of memory.
func (c *cgroup) oomKills() int {
	data, err := os.ReadFile(filepath.Join(c.dir, "memory.events"))
	if err != nil {
		return 0
	}
	for _, line := range strings.Split(string(data), "\n") {
		if rest, ok := strings.CutPrefix(line, "oom_kill "); ok {
			n, _ := strconv.Atoi(strings.TrimSpace(rest))
			return n
		}
	}
	return 0
}

// remove deletes the directory once its processes are gone (the kernel refuses while any remain).
func (c *cgroup) remove() {
	for i := 0; i < 40; i++ {
		if err := os.Remove(c.dir); err == nil || os.IsNotExist(err) {
			return
		}
		_ = writeFile(filepath.Join(c.dir, "cgroup.kill"), "1")
		time.Sleep(25 * time.Millisecond)
	}
}
