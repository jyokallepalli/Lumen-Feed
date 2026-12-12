//go:build linux

package box

import (
	"fmt"
	"io"
	"net"
	"os"
	"os/exec"
	"sort"
	"strconv"
	"strings"
	"syscall"
	"time"
)

// HandleChild must be the first thing main() (and TestMain) does. When this program was started as the
// first process of a box, or as a small test program inside one, it does that job and exits; otherwise it
// returns and the program carries on as usual.
func HandleChild() {
	if len(os.Args) < 2 {
		return
	}
	switch os.Args[1] {
	case "__init__":
		Init()
	case "__probe":
		os.Exit(probe(os.Args[2:]))
	}
}

// probe is a tiny test program that runs inside a box and reports what the box looks like from inside.
func probe(args []string) int {
	if len(args) == 0 {
		return 2
	}
	arg := func(i int, fallback string) string {
		if len(args) > i {
			return args[i]
		}
		return fallback
	}
	switch args[0] {
	case "whoami":
		host, _ := os.Hostname()
		fmt.Printf("uid=%d gid=%d pid=%d host=%s\n", os.Getuid(), os.Getgid(), os.Getpid(), host)
	case "ls":
		entries, err := os.ReadDir(arg(1, "/"))
		if err != nil {
			fmt.Println("error:", err)
			return 1
		}
		names := []string{}
		for _, e := range entries {
			names = append(names, e.Name())
		}
		sort.Strings(names)
		fmt.Println(strings.Join(names, " "))
	case "read":
		data, err := os.ReadFile(arg(1, ""))
		if err != nil {
			fmt.Println("error:", err)
			return 1
		}
		fmt.Print(string(data))
	case "write":
		if err := os.WriteFile(arg(1, "/x"), []byte(arg(2, "data")), 0o644); err != nil {
			fmt.Println("error:", err)
			return 1
		}
		fmt.Println("ok")
	case "net":
		ifaces, _ := net.Interfaces()
		names := []string{}
		for _, i := range ifaces {
			names = append(names, i.Name+"/up="+strconv.FormatBool(i.Flags&net.FlagUp != 0))
		}
		fmt.Println(strings.Join(names, " "))
	case "mount":
		if err := syscall.Mount("none", "/tmp", "tmpfs", 0, ""); err != nil {
			fmt.Println("error:", err)
			return 1
		}
		fmt.Println("mounted")
	case "capeff":
		status, _ := os.ReadFile("/proc/self/status")
		for _, line := range strings.Split(string(status), "\n") {
			if strings.HasPrefix(line, "CapEff:") || strings.HasPrefix(line, "NoNewPrivs:") {
				fmt.Println(line)
			}
		}
	case "mem":
		mb, _ := strconv.Atoi(arg(1, "1"))
		chunks := make([][]byte, 0, mb)
		for i := 0; i < mb; i++ {
			chunk := make([]byte, 1<<20)
			for j := 0; j < len(chunk); j += 4096 {
				chunk[j] = 1 // touch every page so the memory is really used
			}
			chunks = append(chunks, chunk)
		}
		fmt.Println("allocated", len(chunks), "MB")
	case "fork":
		count, _ := strconv.Atoi(arg(1, "1"))
		started := 0
		var children []*exec.Cmd
		for i := 0; i < count; i++ {
			c := exec.Command("/proc/self/exe", "__probe", "sleep", "3")
			if err := c.Start(); err != nil {
				break
			}
			children = append(children, c)
			started++
		}
		fmt.Println("started", started)
		for _, c := range children {
			_ = c.Process.Kill()
			_ = c.Wait()
		}
	case "sleep":
		secs, _ := strconv.ParseFloat(arg(1, "1"), 64)
		time.Sleep(time.Duration(secs * float64(time.Second)))
	case "exit":
		code, _ := strconv.Atoi(arg(1, "0"))
		return code
	case "cat":
		_, _ = io.Copy(os.Stdout, os.Stdin)
	case "spin":
		// Burn a fixed amount of CPU time (not wall time), so a CPU quota makes it take longer.
		want := time.Duration(func() float64 { f, _ := strconv.ParseFloat(arg(1, "1"), 64); return f }() * float64(time.Second))
		for cpuTime() < want {
		}
	default:
		return 2
	}
	return 0
}

// cpuTime is how much CPU time this process has used so far.
func cpuTime() time.Duration {
	var ru syscall.Rusage
	if err := syscall.Getrusage(syscall.RUSAGE_SELF, &ru); err != nil {
		return time.Hour
	}
	return time.Duration(ru.Utime.Nano() + ru.Stime.Nano())
}
