//go:build linux

// lumenboxd is the sandbox service: it receives a video over HTTP, runs ffmpeg on it inside a box, and
// sends back the result.
package main

import (
	"context"
	"flag"
	"log"
	"net/http"
	"os"
	"os/signal"
	"syscall"
	"time"

	"github.com/jyokallepalli/lumen-feed/sandbox/box"
	"github.com/jyokallepalli/lumen-feed/sandbox/daemon"
)

func main() {
	box.HandleChild()

	listen := flag.String("listen", "127.0.0.1:7070", "address to listen on")
	rootfs := flag.String("rootfs", "/var/lib/lumenbox/ffmpeg-rootfs", "root file system with ffmpeg installed")
	jobs := flag.String("jobs", "/var/lib/lumenbox/jobs", "where job folders are made")
	memory := flag.String("memory", "1G", "memory limit per job")
	pids := flag.Int64("pids", 512, "process limit per job")
	cpus := flag.Float64("cpus", 2, "CPU limit per job (cores)")
	timeout := flag.Duration("timeout", 5*time.Minute, "time limit per job")
	maxBytes := flag.String("max-upload", "200M", "largest accepted upload")
	concurrency := flag.Int("concurrency", 2, "jobs at once")
	flag.Parse()

	if os.Geteuid() != 0 {
		log.Fatal("lumenboxd needs root to build boxes: run it with sudo")
	}
	token := os.Getenv("LUMENBOX_TOKEN")
	if len(token) < 16 {
		log.Fatal("set LUMENBOX_TOKEN to a secret of at least 16 characters (callers must send it)")
	}
	mem, err := box.ParseSize(*memory)
	if err != nil {
		log.Fatal(err)
	}
	max, err := box.ParseSize(*maxBytes)
	if err != nil {
		log.Fatal(err)
	}
	if err := os.MkdirAll(*jobs, 0o755); err != nil {
		log.Fatal(err)
	}

	server := daemon.New(daemon.Config{
		Rootfs: *rootfs, JobDir: *jobs, Token: token, MaxBytes: max, Concurrency: *concurrency,
		Memory: mem, Pids: *pids, CPUs: *cpus, Timeout: *timeout,
	}, daemon.RunnerFunc(box.Run))
	httpServer := &http.Server{Addr: *listen, Handler: server.Handler(), ReadHeaderTimeout: 10 * time.Second}

	ctx, stop := signal.NotifyContext(context.Background(), os.Interrupt, syscall.SIGTERM)
	defer stop()
	go func() {
		<-ctx.Done()
		shutdown, cancel := context.WithTimeout(context.Background(), 30*time.Second)
		defer cancel()
		_ = httpServer.Shutdown(shutdown)
	}()
	log.Printf("lumenboxd listening on %s (rootfs %s)", *listen, *rootfs)
	if err := httpServer.ListenAndServe(); err != nil && err != http.ErrServerClosed {
		log.Fatal(err)
	}
}
