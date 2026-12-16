package recording

import (
	"strings"
	"sync"
	"time"
	"unicode/utf8"
)

// Line là một dòng lệnh đã tái dựng (sự kiện runtime.terminal.input-line).
type Line struct {
	Text      string
	EnteredAt time.Time
	Pasted    bool
}

// MaxLine là độ dài tối đa của dòng (ký tự) theo lược đồ TerminalInputLineEvent.
const MaxLine = 1024

// pasteFrame: khung nhập dài hơn ngưỡng này được coi là dán (CR-MOD-M1 mục 6).
const pasteFrame = 200

// Lines tái dựng dòng lệnh từ các khung nhập của một kết nối (spec 009 FR-008): ký tự in được thêm vào, 0x7f/0x08 xóa
// ký tự cuối, Ctrl-U xóa dòng, \r hoặc \n phát dòng; chuỗi escape (ESC [ ... chữ cái, ESC ] ... BEL/ST, ESC O + một ký tự, ESC + một ký tự)
// bị bỏ. Không an toàn khi dùng song song.
type Lines struct {
	buf    []rune
	pasted bool
	esc    int // 0: thường; 1: sau ESC; 2: trong CSI; 3: trong OSC; 4: ESC trong OSC; 5: sau ESC O
	carry  []byte
	lastCR bool
}

// Feed nhận một khung nhập và trả các dòng hoàn chỉnh.
func (l *Lines) Feed(p []byte, at time.Time) []Line {
	frameIsPaste := len(p) > pasteFrame
	data := append(l.carry, p...)
	l.carry = nil
	var out []Line
	for i := 0; i < len(data); {
		r, size := utf8.DecodeRune(data[i:])
		if r == utf8.RuneError && size <= 1 && !utf8.FullRune(data[i:]) {
			l.carry = append([]byte(nil), data[i:]...)
			break
		}
		i += size
		switch l.esc {
		case 1:
			switch r {
			case '[':
				l.esc = 2
			case ']':
				l.esc = 3
			case 'O':
				l.esc = 5 // SS3: phím chức năng, Home, End ở chế độ ứng dụng
			default:
				l.esc = 0
			}
			continue
		case 5:
			l.esc = 0
			continue
		case 2:
			if r >= 0x40 && r <= 0x7e {
				l.esc = 0
			}
			continue
		case 3:
			switch r {
			case 0x07:
				l.esc = 0
			case 0x1b:
				l.esc = 4
			}
			continue
		case 4:
			l.esc = 0 // ESC \ kết thúc OSC
			continue
		}
		afterCR := l.lastCR
		l.lastCR = r == '\r'
		if r == '\n' && afterCR {
			continue // \r\n là một lần xuống dòng
		}
		if frameIsPaste {
			l.pasted = true
		}
		switch {
		case r == 0x1b:
			l.esc = 1
		case r == '\r' || r == '\n':
			out = append(out, Line{Text: string(l.buf), EnteredAt: at, Pasted: l.pasted})
			l.buf, l.pasted = l.buf[:0], false
		case r == 0x7f || r == 0x08:
			if len(l.buf) > 0 {
				l.buf = l.buf[:len(l.buf)-1]
			}
		case r == 0x15: // Ctrl-U
			l.buf = l.buf[:0]
		case r == 0x03: // Ctrl-C bỏ dòng đang gõ
			l.buf, l.pasted = l.buf[:0], false
		case r >= 0x20 && r != utf8.RuneError || r == '\t':
			if len(l.buf) < MaxLine {
				l.buf = append(l.buf, r)
			}
		}
	}
	for i := range out {
		out[i].Text = strings.TrimRight(out[i].Text, " \t")
	}
	return out
}

// Limiter giới hạn số sự kiện dòng lệnh mỗi giây mỗi phiên (FR-009).
type Limiter struct {
	PerSecond int
	mu        sync.Mutex
	windows   map[string]*window
}

type window struct {
	start time.Time
	n     int
}

// Allow cho biết được phát thêm một sự kiện của key tại at.
func (l *Limiter) Allow(key string, at time.Time) bool {
	l.mu.Lock()
	defer l.mu.Unlock()
	if l.windows == nil {
		l.windows = map[string]*window{}
	}
	w, ok := l.windows[key]
	if !ok || at.Sub(w.start) >= time.Second {
		// Dọn cửa sổ cũ để bản đồ không lớn mãi.
		if len(l.windows) > 1024 {
			for k, v := range l.windows {
				if at.Sub(v.start) >= time.Second {
					delete(l.windows, k)
				}
			}
		}
		l.windows[key] = &window{start: at, n: 1}
		return true
	}
	if w.n >= l.PerSecond {
		return false
	}
	w.n++
	return true
}
