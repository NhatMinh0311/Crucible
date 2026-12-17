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

// CR-MOD-M1 mục 12: LAB_RESERVED_MEMORY mặc định 2 GiB, đọc được dạng có đơn vị.
func TestLabReservedMemory(t *testing.T) {
	t.Setenv("LAB_RESERVED_MEMORY", "")
	c, err := Load()
	if err != nil || c.LabReservedMemory != 2<<30 {
		t.Fatalf("mặc định = %d, %v; mong đợi 2GiB", c.LabReservedMemory, err)
	}
	t.Setenv("LAB_RESERVED_MEMORY", "3GiB")
	if c, err = Load(); err != nil || c.LabReservedMemory != 3<<30 {
		t.Fatalf("3GiB = %d, %v", c.LabReservedMemory, err)
	}
	t.Setenv("LAB_RESERVED_MEMORY", "nhieu")
	if _, err = Load(); err == nil {
		t.Fatal("giá trị sai phải báo lỗi")
	}
}

// CR-DOC-05 session-image-allowlist: tiền tố image phải kết thúc bằng "/" để không khớp kho có tên bắt đầu giống.
func TestImagePrefixesEndWithSlash(t *testing.T) {
	t.Setenv("SESSION_IMAGE_PREFIXES", "ghcr.io/a/labs/, ghcr.io/b/labs/")
	if c, err := Load(); err != nil || len(c.ImagePrefixes) != 2 {
		t.Fatalf("tiền tố hợp lệ: %v, %v", c.ImagePrefixes, err)
	}
	t.Setenv("SESSION_IMAGE_PREFIXES", "ghcr.io/a/labs")
	if _, err := Load(); err == nil {
		t.Fatal("tiền tố không kết thúc bằng / phải báo lỗi")
	}
}

// Spec 009 FR-011: bật ghi phiên (S3_ENDPOINT) thì khóa ký đường dẫn phải có ít nhất 32 byte.
func TestRecordingConfig(t *testing.T) {
	t.Setenv("S3_ENDPOINT", "")
	t.Setenv("RECORDING_URL_KEY", "")
	if c, err := Load(); err != nil || c.S3Endpoint != "" {
		t.Fatalf("tắt ghi phiên: %v", err)
	}
	t.Setenv("S3_ENDPOINT", "http://seaweedfs:8333")
	t.Setenv("RECORDING_URL_KEY", "ngan")
	if _, err := Load(); err == nil {
		t.Fatal("khóa ngắn phải bị từ chối")
	}
	t.Setenv("RECORDING_URL_KEY", "0123456789abcdef0123456789abcdef")
	if c, err := Load(); err != nil || c.S3Bucket != "recordings" {
		t.Fatalf("bật ghi phiên: %+v %v", c, err)
	}
}
