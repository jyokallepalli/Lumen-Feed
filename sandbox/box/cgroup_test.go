//go:build linux

package box

import (
	"os"
	"path/filepath"
	"strings"
	"testing"
)

// fakeCgroupRoot makes a directory that looks enough like cgroup v2 to check what we would write to it.
func fakeCgroupRoot(t *testing.T, controllers string) {
	t.Helper()
	dir := t.TempDir()
	if err := os.WriteFile(filepath.Join(dir, "cgroup.controllers"), []byte(controllers+"\n"), 0o644); err != nil {
		t.Fatal(err)
	}
	old := cgroupRoot
	cgroupRoot = dir
	t.Cleanup(func() { cgroupRoot = old })
}

func read(t *testing.T, path string) string {
	t.Helper()
	data, err := os.ReadFile(path)
	if err != nil {
		t.Fatal(err)
	}
	return strings.TrimSpace(string(data))
}

func TestCgroupGetsTheRequestedLimits(t *testing.T) {
	fakeCgroupRoot(t, "cpuset cpu io memory hugetlb pids")
	cg, err := newCgroup("box-1", &Spec{Memory: 512 << 20, Pids: 64, CPUs: 1.5})
	if err != nil || cg == nil {
		t.Fatalf("newCgroup: %v", err)
	}
	if got := read(t, filepath.Join(cg.dir, "memory.max")); got != "536870912" {
		t.Errorf("memory.max = %q", got)
	}
	if got := read(t, filepath.Join(cg.dir, "memory.swap.max")); got != "0" {
		t.Errorf("memory.swap.max = %q", got)
	}
	if got := read(t, filepath.Join(cg.dir, "pids.max")); got != "64" {
		t.Errorf("pids.max = %q", got)
	}
	if got := read(t, filepath.Join(cg.dir, "cpu.max")); got != "150000 100000" {
		t.Errorf("cpu.max = %q", got)
	}
	if got := read(t, filepath.Join(cgroupRoot, "lumenbox", "cgroup.subtree_control")); got != "+cpu +memory +pids" {
		t.Errorf("subtree_control = %q", got)
	}
	if err := cg.add(4242); err != nil || read(t, filepath.Join(cg.dir, "cgroup.procs")) != "4242" {
		t.Errorf("add pid: %v", err)
	}
}

func TestNoLimitsMeansNoCgroup(t *testing.T) {
	fakeCgroupRoot(t, "")
	cg, err := newCgroup("box-2", &Spec{})
	if cg != nil || err != nil {
		t.Fatalf("got %v, %v", cg, err)
	}
}

func TestALimitIsRefusedWhenTheControllerIsMissing(t *testing.T) {
	fakeCgroupRoot(t, "cpu memory") // no pids
	if cg, err := newCgroup("box-3", &Spec{Pids: 10}); err == nil || cg != nil {
		t.Fatalf("expected an error, got %v, %v", cg, err)
	}
}

func TestOOMKillsAreReadFromMemoryEvents(t *testing.T) {
	dir := t.TempDir()
	_ = os.WriteFile(filepath.Join(dir, "memory.events"), []byte("low 0\nhigh 0\nmax 12\noom 3\noom_kill 2\n"), 0o644)
	if n := (&cgroup{dir: dir}).oomKills(); n != 2 {
		t.Errorf("oomKills = %d", n)
	}
	if n := (&cgroup{dir: t.TempDir()}).oomKills(); n != 0 {
		t.Errorf("missing file should count as 0, got %d", n)
	}
}
