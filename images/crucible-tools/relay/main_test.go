package main

import (
	"io"
	"net"
	"strings"
	"testing"
	"time"
)

func TestRelay(t *testing.T) {
	// Máy chủ đích: đọc hết yêu cầu tới EOF rồi trả lại có tiền tố, để kiểm tra cả nửa đóng.
	up, err := net.Listen("tcp", "127.0.0.1:0")
	if err != nil {
		t.Fatal(err)
	}
	defer up.Close()
	go func() {
		for {
			c, err := up.Accept()
			if err != nil {
				return
			}
			go func() {
				defer c.Close()
				b, _ := io.ReadAll(c)
				_, _ = c.Write(append([]byte("dich:"), b...))
			}()
		}
	}()
	ln, err := net.Listen("tcp", "127.0.0.1:0")
	if err != nil {
		t.Fatal(err)
	}
	defer ln.Close()
	go serve(ln, up.Addr().String(), 2)

	c, err := net.Dial("tcp", ln.Addr().String())
	if err != nil {
		t.Fatal(err)
	}
	big := strings.Repeat("x", 1<<20)
	go func() {
		_, _ = io.WriteString(c, big)
		_ = c.(*net.TCPConn).CloseWrite()
	}()
	_ = c.SetDeadline(time.Now().Add(10 * time.Second))
	got, err := io.ReadAll(c)
	if err != nil || string(got) != "dich:"+big {
		t.Fatalf("nhận %d byte, lỗi %v", len(got), err)
	}
	c.Close()

	// Vượt giới hạn kết nối đồng thời: kết nối thứ ba bị đóng ngay.
	a, _ := net.Dial("tcp", ln.Addr().String())
	b, _ := net.Dial("tcp", ln.Addr().String())
	defer a.Close()
	defer b.Close()
	time.Sleep(200 * time.Millisecond)
	x, err := net.Dial("tcp", ln.Addr().String())
	if err != nil {
		t.Fatal(err)
	}
	defer x.Close()
	_ = x.SetReadDeadline(time.Now().Add(5 * time.Second))
	if n, err := x.Read(make([]byte, 1)); n != 0 || err != io.EOF {
		t.Errorf("kết nối vượt giới hạn phải bị đóng: n=%d err=%v", n, err)
	}
}
