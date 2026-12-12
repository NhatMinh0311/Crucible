// crucible-relay chuyển tiếp kết nối TCP tới một địa chỉ cố định. runtime-api chạy nó trong bộ chuyển tiếp của phiên
// network: mirror để nối mạng của phiên với máy chủ gói nội bộ (CR-MOD-M1 mục 3.2). Thay cho tcpsvd + nc của BusyBox:
// nc chuyển dữ liệu chậm khi máy chủ gói gửi từng phần nhỏ lúc đang tải từ kho gốc (apt-get update 134 giây so với 13
// giây, T021 trên cr-lab). Chỉ dùng thư viện chuẩn, liên kết tĩnh.
package main

import (
	"flag"
	"fmt"
	"io"
	"net"
	"os"
	"time"
)

func main() {
	listen := flag.String("listen", ":3142", "địa chỉ lắng nghe")
	target := flag.String("target", "", "địa chỉ chuyển tới, dạng IP:cổng")
	maxConns := flag.Int("max-conns", 64, "số kết nối đồng thời tối đa")
	flag.Parse()
	if *target == "" {
		fmt.Fprintln(os.Stderr, "crucible-relay: thiếu -target")
		os.Exit(2)
	}
	ln, err := net.Listen("tcp", *listen)
	if err != nil {
		fmt.Fprintln(os.Stderr, "crucible-relay:", err)
		os.Exit(1)
	}
	serve(ln, *target, *maxConns)
}

// serve nhận kết nối và chuyển tiếp; kết nối vượt giới hạn bị đóng ngay để bộ nhớ của bộ chuyển tiếp có cận trên.
func serve(ln net.Listener, target string, maxConns int) {
	slots := make(chan struct{}, maxConns)
	for {
		c, err := ln.Accept()
		if err != nil {
			if ne, ok := err.(net.Error); ok && ne.Timeout() {
				continue
			}
			return
		}
		select {
		case slots <- struct{}{}:
			go func() {
				defer func() { <-slots }()
				relay(c, target)
			}()
		default:
			c.Close()
		}
	}
}

// relay nối hai chiều; mỗi chiều kết thúc thì nửa đóng chiều ghi tương ứng để bên kia nhận EOF.
func relay(c net.Conn, target string) {
	defer c.Close()
	u, err := net.DialTimeout("tcp", target, 10*time.Second)
	if err != nil {
		return
	}
	defer u.Close()
	done := make(chan struct{}, 2)
	pipe := func(dst, src net.Conn) {
		_, _ = io.Copy(dst, src)
		if tc, ok := dst.(*net.TCPConn); ok {
			_ = tc.CloseWrite()
		}
		done <- struct{}{}
	}
	go pipe(u, c)
	go pipe(c, u)
	<-done
	<-done
}
