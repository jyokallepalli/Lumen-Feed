//go:build linux

package daemon

import (
	"bytes"
	"context"
	"io"
	"net/http"
	"net/http/httptest"
	"os"
	"path/filepath"
	"strings"
	"sync"
	"testing"
	"time"

	"github.com/jyokallepalli/lumen-feed/sandbox/box"
)

// fakeRunner stands in for the real box: it looks at what it was asked to run and writes a pretend result.
type fakeRunner struct {
	mu    sync.Mutex
	specs []box.Spec
	do    func(call int, spec box.Spec) (box.Result, error)
}

func (f *fakeRunner) Run(ctx context.Context, spec box.Spec) (box.Result, error) {
	f.mu.Lock()
	f.specs = append(f.specs, spec)
	call := len(f.specs)
	f.mu.Unlock()
	return f.do(call, spec)
}

func setup(t *testing.T, fake *fakeRunner, mutate func(*Config)) (*httptest.Server, string) {
	t.Helper()
	jobs := t.TempDir()
	cfg := Config{Rootfs: "/rootfs", JobDir: jobs, Token: "s3cret", MaxBytes: 1 << 20, Concurrency: 2,
		Memory: 512 << 20, Pids: 100, CPUs: 1.5, Timeout: time.Minute}
	if mutate != nil {
		mutate(&cfg)
	}
	server := httptest.NewServer(New(cfg, fake).Handler())
	t.Cleanup(server.Close)
	return server, jobs
}

func post(t *testing.T, url, token string, body []byte) *http.Response {
	t.Helper()
	req, _ := http.NewRequest(http.MethodPost, url, bytes.NewReader(body))
	if token != "" {
		req.Header.Set("Authorization", "Bearer "+token)
	}
	resp, err := http.DefaultClient.Do(req)
	if err != nil {
		t.Fatal(err)
	}
	return resp
}

func text(resp *http.Response) string {
	defer resp.Body.Close()
	data, _ := io.ReadAll(resp.Body)
	return string(data)
}

func writeOutput(spec box.Spec, name, content string) {
	_ = os.WriteFile(filepath.Join(spec.Binds[0].Source, name), []byte(content), 0o644)
}

func TestHealthz(t *testing.T) {
	server, _ := setup(t, &fakeRunner{}, nil)
	resp, err := http.Get(server.URL + "/healthz")
	if err != nil || resp.StatusCode != 200 {
		t.Fatalf("healthz: %v %v", resp, err)
	}
}

func TestACallWithoutTheRightTokenIsRefused(t *testing.T) {
	fake := &fakeRunner{do: func(int, box.Spec) (box.Result, error) { t.Error("must not run"); return box.Result{}, nil }}
	server, _ := setup(t, fake, nil)
	for _, token := range []string{"", "wrong", "s3cret2"} {
		if resp := post(t, server.URL+"/v1/jobs/thumbnail", token, []byte("x")); resp.StatusCode != 401 {
			t.Errorf("token %q: status %d", token, resp.StatusCode)
		}
	}
	// A server started without any token refuses everyone.
	open, _ := setup(t, fake, func(c *Config) { c.Token = "" })
	if resp := post(t, open.URL+"/v1/jobs/thumbnail", "", []byte("x")); resp.StatusCode != 401 {
		t.Errorf("empty token: status %d", resp.StatusCode)
	}
}

func TestOnlyKnownJobsRun(t *testing.T) {
	server, _ := setup(t, &fakeRunner{}, nil)
	if resp := post(t, server.URL+"/v1/jobs/rm-rf", "s3cret", []byte("x")); resp.StatusCode != 404 {
		t.Errorf("status %d", resp.StatusCode)
	}
}

func TestAThumbnailJobRunsFfmpegInABoxWithLimits(t *testing.T) {
	fake := &fakeRunner{do: func(call int, spec box.Spec) (box.Result, error) {
		in, _ := os.ReadFile(filepath.Join(spec.Binds[0].Source, "in"))
		if string(in) != "VIDEOBYTES" {
			t.Errorf("job saw input %q", in)
		}
		writeOutput(spec, "out.jpg", "JPEGDATA")
		return box.Result{}, nil
	}}
	server, jobs := setup(t, fake, nil)
	resp := post(t, server.URL+"/v1/jobs/thumbnail", "s3cret", []byte("VIDEOBYTES"))
	if resp.StatusCode != 200 || resp.Header.Get("Content-Type") != "image/jpeg" {
		t.Fatalf("status %d type %s", resp.StatusCode, resp.Header.Get("Content-Type"))
	}
	if body := text(resp); body != "JPEGDATA" {
		t.Errorf("body %q", body)
	}
	spec := fake.specs[0]
	if spec.Rootfs != "/rootfs" || spec.Cmd[0] != "ffmpeg" || spec.Binds[0].Target != "/work" || spec.Binds[0].ReadOnly ||
		spec.Memory != 512<<20 || spec.Pids != 100 || spec.CPUs != 1.5 || spec.Timeout != time.Minute || spec.Network {
		t.Errorf("unexpected spec %+v", spec)
	}
	if !strings.Contains(strings.Join(spec.Cmd, " "), "-ss 1") {
		t.Errorf("first attempt should seek to 1 s: %v", spec.Cmd)
	}
	if entries, _ := os.ReadDir(jobs); len(entries) != 0 {
		t.Errorf("job folder was not cleaned up: %v", entries)
	}
}

func TestAShortClipFallsBackToItsFirstFrame(t *testing.T) {
	fake := &fakeRunner{do: func(call int, spec box.Spec) (box.Result, error) {
		if call == 1 {
			return box.Result{ExitCode: 1}, nil // seeking past the end produces nothing
		}
		writeOutput(spec, "out.jpg", "FIRSTFRAME")
		return box.Result{}, nil
	}}
	server, _ := setup(t, fake, nil)
	resp := post(t, server.URL+"/v1/jobs/thumbnail", "s3cret", []byte("v"))
	if body := text(resp); resp.StatusCode != 200 || body != "FIRSTFRAME" {
		t.Fatalf("status %d body %q", resp.StatusCode, body)
	}
	if strings.Contains(strings.Join(fake.specs[1].Cmd, " "), "-ss") {
		t.Errorf("second attempt should not seek: %v", fake.specs[1].Cmd)
	}
}

func TestTheSmallCopyIsAnMp4(t *testing.T) {
	fake := &fakeRunner{do: func(call int, spec box.Spec) (box.Result, error) {
		writeOutput(spec, "out.mp4", "MP4DATA")
		return box.Result{}, nil
	}}
	server, _ := setup(t, fake, nil)
	resp := post(t, server.URL+"/v1/jobs/small", "s3cret", []byte("v"))
	if resp.Header.Get("Content-Type") != "video/mp4" || text(resp) != "MP4DATA" {
		t.Fatal("expected the mp4")
	}
	if !strings.Contains(strings.Join(fake.specs[0].Cmd, " "), "libx264") {
		t.Errorf("unexpected command %v", fake.specs[0].Cmd)
	}
}

func TestAFailedJobReportsTheEndOfFfmpegsMessage(t *testing.T) {
	fake := &fakeRunner{do: func(call int, spec box.Spec) (box.Result, error) {
		_, _ = spec.Stderr.Write([]byte("Invalid data found when processing input"))
		return box.Result{ExitCode: 1}, nil
	}}
	server, _ := setup(t, fake, nil)
	resp := post(t, server.URL+"/v1/jobs/small", "s3cret", []byte("not a video"))
	body := text(resp)
	if resp.StatusCode != 422 || !strings.Contains(body, "Invalid data found") {
		t.Fatalf("status %d body %s", resp.StatusCode, body)
	}
}

func TestTimeoutsAndMemoryKillsHaveTheirOwnAnswers(t *testing.T) {
	timeout := &fakeRunner{do: func(int, box.Spec) (box.Result, error) { return box.Result{TimedOut: true, ExitCode: 137}, nil }}
	server, _ := setup(t, timeout, nil)
	if resp := post(t, server.URL+"/v1/jobs/small", "s3cret", []byte("v")); resp.StatusCode != 504 {
		t.Errorf("timeout: status %d", resp.StatusCode)
	}
	oom := &fakeRunner{do: func(int, box.Spec) (box.Result, error) { return box.Result{OOMKilled: true, ExitCode: 137}, nil }}
	server2, _ := setup(t, oom, nil)
	resp := post(t, server2.URL+"/v1/jobs/small", "s3cret", []byte("v"))
	if body := text(resp); resp.StatusCode != 422 || !strings.Contains(body, "out of memory") {
		t.Errorf("oom: status %d %s", resp.StatusCode, body)
	}
}

func TestTooLargeAnUploadIsRefused(t *testing.T) {
	server, jobs := setup(t, &fakeRunner{do: func(int, box.Spec) (box.Result, error) { t.Error("must not run"); return box.Result{}, nil }},
		func(c *Config) { c.MaxBytes = 10 })
	if resp := post(t, server.URL+"/v1/jobs/small", "s3cret", bytes.Repeat([]byte("x"), 100)); resp.StatusCode != 413 {
		t.Errorf("status %d", resp.StatusCode)
	}
	if entries, _ := os.ReadDir(jobs); len(entries) != 0 {
		t.Errorf("job folder was not cleaned up: %v", entries)
	}
}

func TestWhenAllSlotsAreBusyTheAnswerIsTryAgainLater(t *testing.T) {
	started := make(chan struct{})
	release := make(chan struct{})
	fake := &fakeRunner{do: func(call int, spec box.Spec) (box.Result, error) {
		close(started)
		<-release
		writeOutput(spec, "out.mp4", "M")
		return box.Result{}, nil
	}}
	server, _ := setup(t, fake, func(c *Config) { c.Concurrency = 1 })
	first := make(chan int, 1)
	go func() { first <- post(t, server.URL+"/v1/jobs/small", "s3cret", []byte("v")).StatusCode }()
	<-started
	resp := post(t, server.URL+"/v1/jobs/small", "s3cret", []byte("v"))
	if resp.StatusCode != 503 || resp.Header.Get("Retry-After") == "" {
		t.Errorf("second job: status %d", resp.StatusCode)
	}
	close(release)
	if code := <-first; code != 200 {
		t.Errorf("first job: status %d", code)
	}
}

func TestTailBufferKeepsOnlyTheEnd(t *testing.T) {
	b := &tailBuffer{max: 5}
	_, _ = b.Write([]byte("abc"))
	_, _ = b.Write([]byte("defgh"))
	if b.String() != "defgh" {
		t.Errorf("got %q", b.String())
	}
}
