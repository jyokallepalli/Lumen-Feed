//go:build linux

// Package daemon turns the box runtime into a small HTTP service that runs a fixed set of video jobs.
// Callers send the video's bytes and get the result's bytes back; they cannot choose the command, so the
// service never runs anything a caller invents.
package daemon

import (
	"context"
	"crypto/subtle"
	"encoding/json"
	"errors"
	"io"
	"net/http"
	"os"
	"path/filepath"
	"strings"
	"time"

	"github.com/jyokallepalli/lumen-feed/sandbox/box"
)

// Runner runs a box. box.Run is the real one; tests use a fake.
type Runner interface {
	Run(ctx context.Context, spec box.Spec) (box.Result, error)
}

// RunnerFunc adapts a function (such as box.Run) to Runner.
type RunnerFunc func(ctx context.Context, spec box.Spec) (box.Result, error)

func (f RunnerFunc) Run(ctx context.Context, spec box.Spec) (box.Result, error) { return f(ctx, spec) }

// Config is everything the service needs to know.
type Config struct {
	Rootfs      string        // root file system with ffmpeg installed
	JobDir      string        // where each job gets a temporary folder
	Token       string        // callers must send this as a Bearer token
	MaxBytes    int64         // largest accepted upload
	Concurrency int           // jobs running at once; more get "503 busy"
	Memory      int64         // per job
	Pids        int64         // per job
	CPUs        float64       // per job
	Timeout     time.Duration // per job
}

// profile is one kind of job: which ffmpeg commands to try and what file they produce.
type profile struct {
	output      string // file name inside the job folder
	contentType string
	attempts    [][]string // tried in order until one produces output
}

const scale = "scale=-2:'min(480,ih)'"

var profiles = map[string]profile{
	"thumbnail": {
		output:      "out.jpg",
		contentType: "image/jpeg",
		attempts: [][]string{
			// The frame at 1 second; clips shorter than that fall back to the first frame.
			{"ffmpeg", "-nostdin", "-loglevel", "error", "-y", "-ss", "1", "-i", "/work/in", "-frames:v", "1", "-vf", scale, "-f", "image2", "/work/out.jpg"},
			{"ffmpeg", "-nostdin", "-loglevel", "error", "-y", "-i", "/work/in", "-frames:v", "1", "-vf", scale, "-f", "image2", "/work/out.jpg"},
		},
	},
	"small": {
		output:      "out.mp4",
		contentType: "video/mp4",
		attempts: [][]string{
			{"ffmpeg", "-nostdin", "-loglevel", "error", "-y", "-i", "/work/in", "-map", "0:v:0", "-map", "0:a:0?", "-vf", scale,
				"-c:v", "libx264", "-preset", "veryfast", "-crf", "28", "-pix_fmt", "yuv420p", "-c:a", "aac", "-b:a", "96k",
				"-movflags", "+faststart", "-f", "mp4", "/work/out.mp4"},
		},
	},
}

// Server answers HTTP requests.
type Server struct {
	cfg    Config
	runner Runner
	slots  chan struct{}
}

func New(cfg Config, runner Runner) *Server {
	if cfg.Concurrency < 1 {
		cfg.Concurrency = 1
	}
	return &Server{cfg: cfg, runner: runner, slots: make(chan struct{}, cfg.Concurrency)}
}

func (s *Server) Handler() http.Handler {
	mux := http.NewServeMux()
	mux.HandleFunc("GET /healthz", func(w http.ResponseWriter, r *http.Request) { _, _ = io.WriteString(w, "ok\n") })
	mux.HandleFunc("POST /v1/jobs/{profile}", s.job)
	return mux
}

func (s *Server) authorized(r *http.Request) bool {
	want := "Bearer " + s.cfg.Token
	got := r.Header.Get("Authorization")
	return s.cfg.Token != "" && subtle.ConstantTimeCompare([]byte(got), []byte(want)) == 1
}

func reply(w http.ResponseWriter, status int, message, detail string) {
	w.Header().Set("Content-Type", "application/json")
	w.WriteHeader(status)
	_ = json.NewEncoder(w).Encode(map[string]string{"error": message, "detail": detail})
}

func (s *Server) job(w http.ResponseWriter, r *http.Request) {
	if !s.authorized(r) {
		reply(w, http.StatusUnauthorized, "unauthorized", "")
		return
	}
	p, ok := profiles[r.PathValue("profile")]
	if !ok {
		reply(w, http.StatusNotFound, "unknown job profile", "")
		return
	}
	select {
	case s.slots <- struct{}{}:
		defer func() { <-s.slots }()
	default:
		w.Header().Set("Retry-After", "5")
		reply(w, http.StatusServiceUnavailable, "busy", "all job slots are in use")
		return
	}

	dir, err := os.MkdirTemp(s.cfg.JobDir, "job-")
	if err != nil {
		reply(w, http.StatusInternalServerError, "could not create the job folder", "")
		return
	}
	defer os.RemoveAll(dir)
	// The command runs as "nobody", so it needs a folder it may write to.
	if err := os.Chmod(dir, 0o777); err != nil {
		reply(w, http.StatusInternalServerError, "could not prepare the job folder", "")
		return
	}
	if err := saveBody(w, r, filepath.Join(dir, "in"), s.cfg.MaxBytes); err != nil {
		var tooBig *http.MaxBytesError
		if errors.As(err, &tooBig) {
			reply(w, http.StatusRequestEntityTooLarge, "upload too large", "")
		} else {
			reply(w, http.StatusBadRequest, "could not read the upload", "")
		}
		return
	}

	out := filepath.Join(dir, p.output)
	var lastTail string
	for _, cmd := range p.attempts {
		tail := &tailBuffer{max: 1024}
		res, err := s.runner.Run(r.Context(), box.Spec{
			Rootfs:  s.cfg.Rootfs,
			Cmd:     cmd,
			Binds:   []box.Bind{{Source: dir, Target: "/work"}},
			Memory:  s.cfg.Memory,
			Pids:    s.cfg.Pids,
			CPUs:    s.cfg.CPUs,
			Timeout: s.cfg.Timeout,
			Stdout:  tail,
			Stderr:  tail,
		})
		if err != nil {
			reply(w, http.StatusInternalServerError, "could not run the job", err.Error())
			return
		}
		if res.TimedOut {
			reply(w, http.StatusGatewayTimeout, "job took too long", "")
			return
		}
		if res.OOMKilled {
			reply(w, http.StatusUnprocessableEntity, "job ran out of memory", "")
			return
		}
		lastTail = tail.String()
		if info, err := os.Stat(out); err == nil && info.Size() > 0 && res.ExitCode == 0 {
			serve(w, r, out, p.contentType)
			return
		}
		_ = os.Remove(out)
	}
	reply(w, http.StatusUnprocessableEntity, "the job produced no output", lastTail)
}

func saveBody(w http.ResponseWriter, r *http.Request, path string, max int64) error {
	f, err := os.OpenFile(path, os.O_CREATE|os.O_WRONLY|os.O_EXCL, 0o644)
	if err != nil {
		return err
	}
	defer f.Close()
	body := io.Reader(r.Body)
	if max > 0 {
		body = http.MaxBytesReader(w, r.Body, max)
	}
	_, err = io.Copy(f, body)
	return err
}

func serve(w http.ResponseWriter, r *http.Request, path, contentType string) {
	f, err := os.Open(path)
	if err != nil {
		reply(w, http.StatusInternalServerError, "could not read the result", "")
		return
	}
	defer f.Close()
	info, _ := f.Stat()
	w.Header().Set("Content-Type", contentType)
	http.ServeContent(w, r, "", info.ModTime(), f)
}

// tailBuffer keeps only the last few bytes written to it: enough to show why ffmpeg failed.
type tailBuffer struct {
	max int
	buf []byte
}

func (t *tailBuffer) Write(p []byte) (int, error) {
	t.buf = append(t.buf, p...)
	if len(t.buf) > t.max {
		t.buf = t.buf[len(t.buf)-t.max:]
	}
	return len(p), nil
}

func (t *tailBuffer) String() string { return strings.TrimSpace(string(t.buf)) }
