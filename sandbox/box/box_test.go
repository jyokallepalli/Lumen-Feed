//go:build linux

package box

import (
	"os"
	"testing"
)

func TestMain(m *testing.M) {
	HandleChild()
	os.Exit(m.Run())
}

func TestSelftest(t *testing.T) {
	if os.Geteuid() != 0 {
		t.Skip("boxes need root (run with sudo)")
	}
	for _, c := range Selftest() {
		switch c.Status {
		case "FAIL":
			t.Errorf("%s: %s", c.Name, c.Detail)
		case "SKIP":
			t.Logf("SKIP %s: %s", c.Name, c.Detail)
		default:
			t.Logf("PASS %s", c.Name)
		}
	}
}

func TestParseSize(t *testing.T) {
	for in, want := range map[string]int64{"512": 512, "64K": 64 << 10, "512m": 512 << 20, "2G": 2 << 30, " 1g ": 1 << 30} {
		got, err := ParseSize(in)
		if err != nil || got != want {
			t.Errorf("ParseSize(%q) = %d, %v; want %d", in, got, err, want)
		}
	}
	for _, bad := range []string{"", "x", "-5", "1T", "M"} {
		if _, err := ParseSize(bad); err == nil {
			t.Errorf("ParseSize(%q) should fail", bad)
		}
	}
}

func TestParseBind(t *testing.T) {
	b, err := ParseBind("/data/in:/work:ro")
	if err != nil || b.Source != "/data/in" || b.Target != "/work" || !b.ReadOnly {
		t.Fatalf("got %+v, %v", b, err)
	}
	b, err = ParseBind("/a:/b")
	if err != nil || b.ReadOnly {
		t.Fatalf("got %+v, %v", b, err)
	}
	for _, bad := range []string{"", "/a", "/a:b", "/a:/b/../c", "/a:/b:xx", ":/b", "/a:/b:ro:extra"} {
		if _, err := ParseBind(bad); err == nil {
			t.Errorf("ParseBind(%q) should fail", bad)
		}
	}
}

func TestSpecValidation(t *testing.T) {
	bad := []Spec{{}, {Rootfs: "/r"}, {Rootfs: "/r", Cmd: []string{"x"}, Memory: -1},
		{Rootfs: "/r", Cmd: []string{"x"}, Binds: []Bind{{Source: "/a", Target: "relative"}}}}
	for i, s := range bad {
		if err := s.validate(); err == nil {
			t.Errorf("spec %d should be invalid", i)
		}
	}
	ok := Spec{Rootfs: "/r", Cmd: []string{"x"}, Binds: []Bind{{Source: "/a", Target: "/b"}}}
	if err := ok.validate(); err != nil {
		t.Error(err)
	}
}
