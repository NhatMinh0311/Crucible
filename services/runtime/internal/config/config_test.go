package config

import "testing"

func TestParseBytes(t *testing.T) {
	cases := map[string]int64{"0": 0, "4096": 4096, "64MiB": 64 << 20, "2GiB": 2 << 30, "512KiB": 512 << 10, "10B": 10}
	for in, want := range cases {
		got, err := ParseBytes(in)
		if err != nil || got != want {
			t.Errorf("ParseBytes(%q) = %d, %v; mong đợi %d", in, got, err, want)
		}
	}
	for _, in := range []string{"", "64MB", "-1", "abc", "1.5GiB"} {
		if _, err := ParseBytes(in); err == nil {
			t.Errorf("ParseBytes(%q) phải báo lỗi", in)
		}
	}
}
