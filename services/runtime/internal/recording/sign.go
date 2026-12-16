package recording

import (
	"crypto/hmac"
	"crypto/sha256"
	"encoding/hex"
	"errors"
	"net/url"
	"strconv"
	"strings"
	"time"

	"github.com/google/uuid"
)

// URLTTL là thời hạn của đường dẫn tải (hợp đồng runtime-api, getRecording).
const URLTTL = 5 * time.Minute

// Signer ký và kiểm tra đường dẫn tải bản ghi (spec 009 FR-006, FR-007).
type Signer struct {
	Key []byte
	// BaseURL là địa chỉ công khai của runtime-api, ví dụ https://crucible.local/api/runtime.
	BaseURL string
}

// ErrBadSignature là đường dẫn hết hạn hoặc chữ ký sai.
var ErrBadSignature = errors.New("đường dẫn hết hạn hoặc chữ ký sai")

func (s Signer) mac(id uuid.UUID, expires int64) string {
	m := hmac.New(sha256.New, s.Key)
	// Nhãn mục đích tách miền nếu khóa được dùng lại cho chữ ký khác.
	m.Write([]byte("recording.v1." + id.String() + "." + strconv.FormatInt(expires, 10)))
	return hex.EncodeToString(m.Sum(nil))
}

// URL trả đường dẫn tải bản ghi của phiên, hết hạn sau URLTTL kể từ now.
func (s Signer) URL(id uuid.UUID, now time.Time) (string, time.Time) {
	exp := now.Add(URLTTL).Truncate(time.Second)
	q := url.Values{"expires": {strconv.FormatInt(exp.Unix(), 10)}, "sig": {s.mac(id, exp.Unix())}}
	return strings.TrimRight(s.BaseURL, "/") + "/v1/recordings/" + id.String() + "?" + q.Encode(), exp
}

// Verify kiểm tra chữ ký và thời hạn; so sánh thời gian hằng.
func (s Signer) Verify(id uuid.UUID, expires int64, sig string, now time.Time) error {
	// expires xa hơn thời hạn cấp (cộng 1 phút lệch đồng hồ) không thể do getRecording tạo.
	if now.Unix() > expires || expires > now.Add(URLTTL+time.Minute).Unix() ||
		!hmac.Equal([]byte(sig), []byte(s.mac(id, expires))) {
		return ErrBadSignature
	}
	return nil
}
