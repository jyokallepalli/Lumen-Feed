//go:build linux

// lumenbox runs one command in a small isolated box. Run "lumenbox selftest" to check that this computer
// can do everything it promises.
package main

import (
	"context"
	"flag"
	"fmt"
	"os"
	"os/signal"
	"strconv"
	"strings"
	"syscall"

	"github.com/jyokallepalli/lumen-feed/sandbox/box"
)

type list []string

func (l *list) String() string     { return strings.Join(*l, ",") }
func (l *list) Set(v string) error { *l = append(*l, v); return nil }

const usage = `usage:
  lumenbox run --rootfs DIR [options] -- COMMAND [ARGS...]
  lumenbox selftest

options for run:
  --bind HOST:TARGET[:ro]   show a host directory inside the box (repeatable)
  --env KEY=VALUE           set an environment variable (repeatable)
  --memory 512M             memory limit            --pids 128   process limit
  --cpus 1.5                CPU limit (cores)       --timeout 60s
  --user UID:GID            run as this user (default 65534:65534, "nobody")
  --network                 keep the network (default: none)
  --rw-root                 make the root directory writable (default: read-only)
  --workdir DIR             working directory inside the box
`

func main() {
	box.HandleChild() // when started as a box's first process, this does that job and exits

	if len(os.Args) < 2 {
		fmt.Fprint(os.Stderr, usage)
		os.Exit(2)
	}
	switch os.Args[1] {
	case "run":
		os.Exit(runCommand(os.Args[2:]))
	case "selftest":
		os.Exit(selftest())
	default:
		fmt.Fprint(os.Stderr, usage)
		os.Exit(2)
	}
}

func fail(format string, args ...any) int {
	fmt.Fprintf(os.Stderr, "lumenbox: "+format+"\n", args...)
	return 2
}

func runCommand(args []string) int {
	fs := flag.NewFlagSet("run", flag.ContinueOnError)
	rootfs := fs.String("rootfs", "", "")
	memory := fs.String("memory", "", "")
	pids := fs.Int64("pids", 0, "")
	cpus := fs.Float64("cpus", 0, "")
	timeout := fs.Duration("timeout", 0, "")
	user := fs.String("user", "65534:65534", "")
	network := fs.Bool("network", false, "")
	rwRoot := fs.Bool("rw-root", false, "")
	workdir := fs.String("workdir", "/", "")
	var binds, env list
	fs.Var(&binds, "bind", "")
	fs.Var(&env, "env", "")
	fs.Usage = func() { fmt.Fprint(os.Stderr, usage) }
	if err := fs.Parse(args); err != nil {
		return 2
	}
	if os.Geteuid() != 0 {
		return fail("boxes need root: run it with sudo")
	}
	spec := box.Spec{Rootfs: *rootfs, Cmd: fs.Args(), Env: env, Workdir: *workdir, Pids: *pids, CPUs: *cpus,
		Timeout: *timeout, Network: *network, WritableRoot: *rwRoot,
		Stdin: os.Stdin, Stdout: os.Stdout, Stderr: os.Stderr}
	if *memory != "" {
		n, err := box.ParseSize(*memory)
		if err != nil {
			return fail("%v", err)
		}
		spec.Memory = n
	}
	for _, b := range binds {
		parsed, err := box.ParseBind(b)
		if err != nil {
			return fail("%v", err)
		}
		spec.Binds = append(spec.Binds, parsed)
	}
	uid, gid, ok := strings.Cut(*user, ":")
	u, err1 := strconv.ParseUint(uid, 10, 32)
	g, err2 := strconv.ParseUint(gid, 10, 32)
	if !ok || err1 != nil || err2 != nil {
		return fail("--user must look like 1000:1000")
	}
	spec.UID, spec.GID = uint32(u), uint32(g)

	ctx, stop := signal.NotifyContext(context.Background(), os.Interrupt, syscall.SIGTERM)
	defer stop()
	res, err := box.Run(ctx, spec)
	if err != nil {
		return fail("%v", err)
	}
	switch {
	case res.TimedOut:
		fmt.Fprintf(os.Stderr, "lumenbox: stopped after the %v timeout\n", *timeout)
	case res.OOMKilled:
		fmt.Fprintln(os.Stderr, "lumenbox: killed for using more memory than allowed")
	}
	return res.ExitCode
}

func selftest() int {
	if os.Geteuid() != 0 {
		return fail("the selftest needs root: run it with sudo")
	}
	failures := 0
	for _, c := range box.Selftest() {
		fmt.Printf("%-4s  %s", c.Status, c.Name)
		if c.Status != "PASS" {
			fmt.Printf("  (%s)", c.Detail)
		}
		fmt.Println()
		if c.Status == "FAIL" {
			failures++
		}
	}
	fmt.Println()
	if failures > 0 {
		fmt.Printf("%d check(s) failed\n", failures)
		return 1
	}
	fmt.Println("all checks passed")
	return 0
}
