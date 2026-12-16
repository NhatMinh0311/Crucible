package e2e

import (
	"bufio"
	"bytes"
	"context"
	"encoding/json"
	"net/http"
	"strings"
	"testing"
	"time"

	"github.com/coder/websocket"
	"github.com/google/uuid"

	"github.com/NhatMinh0311/crucible/services/runtime/internal/terminal"
)

// Spec 009 SC-001, AC-R3.4: bản ghi phiên phát lại đúng trình tự và nhịp thời gian của luồng terminal; phiên thi
// (recordInput) phát runtime.terminal.input-line (FR-008, FR-009).
func TestRecording(t *testing.T) {
	e := setup(t)
	owner := uuid.New()
	student := caller{sub: owner.String()}
	envm := environment(nil)
	code, created := e.do(service, http.MethodPost, "/v1/sessions", map[string]any{
		"ownerUserId": owner, "priority": "EXAM", "quotaAccountRef": "class:1", "recordInput": true,
		"labels": map[string]string{"attemptId": "a-ghi"}, "environment": envm,
	}, "Idempotency-Key", uuid.NewString())
	if code != http.StatusAccepted {
		t.Fatal(code, created)
	}
	id := created["id"].(string)
	e.waitPhase(id, "READY")
	_, tk := e.do(student, http.MethodPost, "/v1/sessions/"+id+"/terminal-tickets", nil)
	c, _, err := websocket.Dial(context.Background(), tk["url"].(string), &websocket.DialOptions{Subprotocols: []string{terminal.Subprotocol}})
	if err != nil {
		t.Fatal(err)
	}
	readUntil(t, c, func(b string) bool { return strings.Contains(b, "root@") })
	_ = c.Write(context.Background(), websocket.MessageBinary, []byte("echo mot-$((1+0))\r"))
	readUntil(t, c, func(b string) bool { return strings.Contains(b, "mot-1") })
	time.Sleep(2 * time.Second) // khoảng nghỉ đã biết giữa hai lệnh
	_ = c.Write(context.Background(), websocket.MessageBinary, []byte("echo hai-$((1+1))\r"))
	readUntil(t, c, func(b string) bool { return strings.Contains(b, "hai-2") })

	line := e.waitEvent("runtime.terminal.input-line", id)
	if line["line"] != "echo mot-$((1+0))" || line["pasted"] != false {
		t.Errorf("dòng lệnh: %v", line)
	}
	if code, b := e.do(service, http.MethodPost, "/v1/sessions/"+id+"/terminate", map[string]any{"reason": "COMPLETED"}); code != http.StatusOK {
		t.Fatal(code, b)
	}
	avail := e.waitEvent("runtime.recording.available", id)
	if avail["labels"].(map[string]any)["attemptId"] != "a-ghi" {
		t.Errorf("recording.available: %v", avail)
	}

	cast := e.objects.Bytes("recordings/" + id + ".cast")
	sc := bufio.NewScanner(bytes.NewReader(cast))
	sc.Buffer(make([]byte, 1<<20), 16<<20)
	var tOne, tTwo, last float64 = -1, -1, 0
	var inputs int
	for i := 0; sc.Scan(); i++ {
		if i == 0 {
			continue
		}
		var ev []any
		if err := json.Unmarshal(sc.Bytes(), &ev); err != nil {
			t.Fatalf("sự kiện %d: %v", i, err)
		}
		at := ev[0].(float64)
		if at < last {
			t.Fatalf("thời gian giảm ở sự kiện %d: %v < %v", i, at, last)
		}
		last = at
		data := ev[2].(string)
		switch {
		case ev[1] == "i":
			inputs++
		case ev[1] == "o" && strings.Contains(data, "mot-1") && tOne < 0:
			tOne = at
		case ev[1] == "o" && strings.Contains(data, "hai-2") && tTwo < 0:
			tTwo = at
		}
	}
	if tOne < 0 || tTwo < 0 || inputs == 0 {
		t.Fatalf("bản ghi thiếu đầu ra hoặc đầu vào: mot=%v hai=%v input=%d\n%s", tOne, tTwo, inputs, cast)
	}
	if gap := tTwo - tOne; gap < 1.9 || gap > 3.5 {
		t.Errorf("nhịp thời gian giữa hai lệnh %.2f giây, mong đợi khoảng 2 giây", gap)
	}

	// US3.4: phiên recordInput = false được ghi đầu ra nhưng không có sự kiện đầu vào và không phát input-line.
	owner2 := uuid.New()
	code, created = e.create(owner2, "PRACTICE", environment(nil))
	if code != http.StatusAccepted {
		t.Fatal(code, created)
	}
	id2 := created["id"].(string)
	e.waitPhase(id2, "READY")
	_, tk2 := e.do(caller{sub: owner2.String()}, http.MethodPost, "/v1/sessions/"+id2+"/terminal-tickets", nil)
	c2, _, err := websocket.Dial(context.Background(), tk2["url"].(string), &websocket.DialOptions{Subprotocols: []string{terminal.Subprotocol}})
	if err != nil {
		t.Fatal(err)
	}
	readUntil(t, c2, func(b string) bool { return strings.Contains(b, "root@") })
	_ = c2.Write(context.Background(), websocket.MessageBinary, []byte("echo luyen-$((2+1))\r"))
	readUntil(t, c2, func(b string) bool { return strings.Contains(b, "luyen-3") })
	if code, b := e.do(service, http.MethodPost, "/v1/sessions/"+id2+"/terminate", map[string]any{"reason": "COMPLETED"}); code != http.StatusOK {
		t.Fatal(code, b)
	}
	e.waitEvent("runtime.recording.available", id2)
	var lines int
	_ = e.store.Pool.QueryRow(context.Background(), `SELECT count(*) FROM crucible_outbox WHERE subject = $1 AND type = $2`,
		id2, "runtime.terminal.input-line").Scan(&lines)
	cast2 := string(e.objects.Bytes("recordings/" + id2 + ".cast"))
	if lines != 0 || strings.Contains(cast2, `, "i", `) || strings.Contains(cast2, `,"i",`) || !strings.Contains(cast2, "luyen-3") {
		t.Errorf("phiên không recordInput: %d input-line, bản ghi %q", lines, cast2)
	}
}
