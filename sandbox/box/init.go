//go:build linux

package box

import (
	"encoding/json"
	"fmt"
	"os"
	"path/filepath"
	"strconv"
	"strings"
	"syscall"
	"unsafe"
)

// Init is the first process inside a new box. It builds the box's world (mounts, root directory, user,
// privileges) and then replaces itself with the command, which therefore runs as PID 1 of the box.
func Init() {
	if err := setup(); err != nil {
		fmt.Fprintln(os.Stderr, "lumenbox: setup failed:", err)
		os.Exit(setupFailedExit)
	}
}

func setup() error {
	var cfg initConfig
	if err := json.Unmarshal([]byte(os.Getenv(initEnv)), &cfg); err != nil {
		return fmt.Errorf("read config: %w", err)
	}
	// Wait until the parent says the limits are in place (file descriptor 3).
	gate := os.NewFile(3, "gate")
	if n, err := gate.Read(make([]byte, 1)); n != 1 || err != nil {
		return fmt.Errorf("parent did not release the box")
	}
	gate.Close()

	if err := syscall.Sethostname([]byte("lumenbox")); err != nil {
		return fmt.Errorf("hostname: %w", err)
	}
	// Mount changes made in here must never leak out to the host.
	if err := syscall.Mount("", "/", "", syscall.MS_REC|syscall.MS_PRIVATE, ""); err != nil {
		return fmt.Errorf("make mounts private: %w", err)
	}
	root, err := filepath.Abs(cfg.Rootfs)
	if err != nil {
		return err
	}
	// pivot_root needs the new root to be a mount point, so bind it onto itself.
	if err := syscall.Mount(root, root, "", syscall.MS_BIND|syscall.MS_REC, ""); err != nil {
		return fmt.Errorf("bind rootfs: %w", err)
	}

	for _, b := range cfg.Binds {
		if err := bindMount(root, b); err != nil {
			return err
		}
	}
	if err := mountAt(root, "/proc", "proc", "proc", syscall.MS_NOSUID|syscall.MS_NODEV|syscall.MS_NOEXEC, ""); err != nil {
		return err
	}
	if err := mountAt(root, "/tmp", "tmpfs", "tmpfs", syscall.MS_NOSUID|syscall.MS_NODEV, "size=256m,mode=1777"); err != nil {
		return err
	}
	if err := setupDev(root); err != nil {
		return err
	}

	// Swap the root: the box's directory becomes "/", and the host's old root is detached and removed.
	old := filepath.Join(root, ".old_root")
	if err := os.MkdirAll(old, 0o700); err != nil {
		return err
	}
	if err := syscall.PivotRoot(root, old); err != nil {
		return fmt.Errorf("pivot_root: %w", err)
	}
	if err := os.Chdir("/"); err != nil {
		return err
	}
	if err := syscall.Unmount("/.old_root", syscall.MNT_DETACH); err != nil {
		return fmt.Errorf("unmount old root: %w", err)
	}
	_ = os.Remove("/.old_root")
	if !cfg.WritableRoot {
		if err := syscall.Mount("", "/", "", syscall.MS_REMOUNT|syscall.MS_BIND|syscall.MS_RDONLY, ""); err != nil {
			return fmt.Errorf("make root read-only: %w", err)
		}
	}

	if err := dropPrivileges(cfg.UID, cfg.GID); err != nil {
		return err
	}
	if err := os.Chdir(cfg.Workdir); err != nil {
		return fmt.Errorf("workdir %s: %w", cfg.Workdir, err)
	}

	env := cfg.Env
	if !hasKey(env, "PATH") {
		env = append(env, "PATH=/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin")
	}
	if !hasKey(env, "HOME") {
		env = append(env, "HOME=/tmp")
	}
	path, err := lookPath(cfg.Cmd[0], env)
	if err != nil {
		return err
	}
	return syscall.Exec(path, cfg.Cmd, env)
}

func hasKey(env []string, key string) bool {
	for _, e := range env {
		if strings.HasPrefix(e, key+"=") {
			return true
		}
	}
	return false
}

func lookPath(name string, env []string) (string, error) {
	if strings.Contains(name, "/") {
		return name, nil
	}
	pathValue := ""
	for _, e := range env {
		if v, ok := strings.CutPrefix(e, "PATH="); ok {
			pathValue = v
		}
	}
	for _, dir := range strings.Split(pathValue, ":") {
		candidate := filepath.Join(dir, name)
		if info, err := os.Stat(candidate); err == nil && !info.IsDir() && info.Mode()&0o111 != 0 {
			return candidate, nil
		}
	}
	return "", fmt.Errorf("command %q not found in the box", name)
}

func mountAt(root, target, source, fstype string, flags uintptr, data string) error {
	dir := filepath.Join(root, target)
	if err := os.MkdirAll(dir, 0o755); err != nil {
		return err
	}
	if err := syscall.Mount(source, dir, fstype, flags, data); err != nil {
		return fmt.Errorf("mount %s: %w", target, err)
	}
	return nil
}

func bindMount(root string, b Bind) error {
	info, err := os.Stat(b.Source)
	if err != nil {
		return fmt.Errorf("bind source: %w", err)
	}
	target := filepath.Join(root, b.Target)
	if info.IsDir() {
		err = os.MkdirAll(target, 0o755)
	} else {
		if err = os.MkdirAll(filepath.Dir(target), 0o755); err == nil {
			var f *os.File
			f, err = os.OpenFile(target, os.O_CREATE|os.O_WRONLY, 0o644)
			if err == nil {
				f.Close()
			}
		}
	}
	if err != nil {
		return err
	}
	if err := syscall.Mount(b.Source, target, "", syscall.MS_BIND|syscall.MS_REC, ""); err != nil {
		return fmt.Errorf("bind %s: %w", b.Source, err)
	}
	if b.ReadOnly {
		// A bind mount only becomes read-only through a second, "remount" call.
		if err := syscall.Mount("", target, "", syscall.MS_REMOUNT|syscall.MS_BIND|syscall.MS_RDONLY, ""); err != nil {
			return fmt.Errorf("make %s read-only: %w", b.Target, err)
		}
	}
	return nil
}

// setupDev gives the box a /dev holding only the harmless devices programs expect.
func setupDev(root string) error {
	if err := mountAt(root, "/dev", "tmpfs", "tmpfs", syscall.MS_NOSUID|syscall.MS_NOEXEC, "size=64k,mode=755"); err != nil {
		return err
	}
	for _, name := range []string{"null", "zero", "full", "random", "urandom"} {
		target := filepath.Join(root, "dev", name)
		f, err := os.OpenFile(target, os.O_CREATE|os.O_WRONLY, 0o666)
		if err != nil {
			return err
		}
		f.Close()
		if err := syscall.Mount("/dev/"+name, target, "", syscall.MS_BIND, ""); err != nil {
			return fmt.Errorf("device %s: %w", name, err)
		}
	}
	return nil
}

const (
	prCapbsetDrop   = 24
	prSetNoNewPrivs = 38
	linuxCapV3      = 0x20080522
)

// dropPrivileges makes the command an ordinary user with no special powers: it can no longer mount,
// change the network, load modules or gain privileges through set-uid programs.
func dropPrivileges(uid, gid uint32) error {
	last := 40
	if data, err := os.ReadFile("/proc/sys/kernel/cap_last_cap"); err == nil {
		if n, err := strconv.Atoi(strings.TrimSpace(string(data))); err == nil {
			last = n
		}
	}
	for c := 0; c <= last; c++ {
		if _, _, e := syscall.RawSyscall(syscall.SYS_PRCTL, prCapbsetDrop, uintptr(c), 0); e != 0 && e != syscall.EINVAL {
			return fmt.Errorf("drop capability %d: %w", c, e)
		}
	}
	if _, _, e := syscall.RawSyscall(syscall.SYS_PRCTL, prSetNoNewPrivs, 1, 0); e != 0 {
		return fmt.Errorf("no_new_privs: %w", e)
	}
	if err := syscall.Setgroups([]int{}); err != nil {
		return fmt.Errorf("setgroups: %w", err)
	}
	if err := syscall.Setgid(int(gid)); err != nil {
		return fmt.Errorf("setgid: %w", err)
	}
	if err := syscall.Setuid(int(uid)); err != nil {
		return fmt.Errorf("setuid: %w", err)
	}
	return clearCapabilities()
}

// clearCapabilities empties the permitted, effective and inheritable sets (changing user already does this
// for non-root users; this makes it true for a command that runs as root with --user 0:0 as well).
func clearCapabilities() error {
	header := struct {
		version uint32
		pid     int32
	}{linuxCapV3, 0}
	var data [2]struct{ effective, permitted, inheritable uint32 }
	if _, _, e := syscall.RawSyscall(capsetNumber(), uintptr(unsafe.Pointer(&header)), uintptr(unsafe.Pointer(&data[0])), 0); e != 0 {
		return fmt.Errorf("capset: %w", e)
	}
	return nil
}
