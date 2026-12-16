package recording

import (
	"strings"
	"testing"
	"time"
)

// SC-004, FR-008: tái dựng dòng lệnh từ khung nhập.
func TestLines(t *testing.T) {
	at := time.Date(2026, 12, 16, 1, 0, 0, 0, time.UTC)
	cases := []struct {
		name   string
		frames []string
		want   []string
		pasted []bool
	}{
		{"gõ từng phím", []string{"l", "s", " ", "-", "l", "\r"}, []string{"ls -l"}, []bool{false}},
		{"xóa lùi", []string{"lss\x7f -a\x08l\r"}, []string{"ls -l"}, []bool{false}},
		{"Ctrl-U xóa dòng", []string{"rm -rf /\x15echo ok\r"}, []string{"echo ok"}, []bool{false}},
		{"chuỗi escape mũi tên, Home bị bỏ", []string{"cat\x1b[D\x1b[C x\x1bOH\r"}, []string{"cat x"}, []bool{false}},
		{"OSC bị bỏ", []string{"\x1b]0;tiêu đề\x07pwd\r"}, []string{"pwd"}, []bool{false}},
		{"\\r\\n là một dòng", []string{"id\r\n", "whoami\n"}, []string{"id", "whoami"}, []bool{false, false}},
		{"tiếng Việt tách giữa hai khung", []string{"echo \xc3", "\xa0\r"}, []string{"echo à"}, []bool{false}},
		{"dán khối dài", []string{strings.Repeat("a", 150) + "\r" + strings.Repeat("b", 100) + "\r", "c\r"},
			[]string{strings.Repeat("a", 150), strings.Repeat("b", 100), "c"}, []bool{true, true, false}},
		{"cắt ở 1024 ký tự", []string{strings.Repeat("x", 1500) + "\r"}, []string{strings.Repeat("x", MaxLine)}, []bool{true}},
		{"Ctrl-C bỏ dòng", []string{"sleep 9\x03ls\r"}, []string{"ls"}, []bool{false}},
	}
	for _, c := range cases {
		t.Run(c.name, func(t *testing.T) {
			var l Lines
			var got []Line
			for _, f := range c.frames {
				got = append(got, l.Feed([]byte(f), at)...)
			}
			if len(got) != len(c.want) {
				t.Fatalf("nhận %d dòng %+v, mong đợi %v", len(got), got, c.want)
			}
			for i := range got {
				if got[i].Text != c.want[i] || got[i].Pasted != c.pasted[i] || !got[i].EnteredAt.Equal(at) {
					t.Errorf("dòng %d: %+v, mong đợi %q pasted=%v", i, got[i], c.want[i], c.pasted[i])
				}
			}
		})
	}
}

// FR-009: tối đa 5 sự kiện mỗi giây mỗi phiên.
func TestLimiter(t *testing.T) {
	l := Limiter{PerSecond: 5}
	at := time.Unix(0, 0)
	n := 0
	for i := range 20 {
		if l.Allow("s1", at.Add(time.Duration(i)*10*time.Millisecond)) {
			n++
		}
	}
	if n != 5 {
		t.Errorf("trong 1 giây cho %d sự kiện", n)
	}
	if !l.Allow("s2", at) || !l.Allow("s1", at.Add(time.Second)) {
		t.Error("phiên khác hoặc giây kế tiếp phải được phát")
	}
}
