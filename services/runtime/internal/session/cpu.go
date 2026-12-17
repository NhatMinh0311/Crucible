package session

import (
	"context"
	"encoding/json"
	"time"

	"github.com/google/uuid"
	"github.com/jackc/pgx/v5"

	"github.com/NhatMinh0311/crucible/services/runtime/internal/api"
	"github.com/NhatMinh0311/crucible/services/runtime/internal/events"
	"github.com/NhatMinh0311/crucible/services/runtime/internal/metrics"
	"github.com/NhatMinh0311/crucible/services/runtime/internal/store"
)

// Giám sát dùng CPU bất thường (BR-M1.22–BR-M1.25, CR-MOD-M1 mục 5.5, spec 013).

// cpuKeep là độ dài chuỗi mẫu giữ lại: cửa sổ lớn nhất của cpuAbuse.windowMinutes (60 phút) cộng phần dư.
const cpuKeep = 62 * time.Minute

// examReportGap: phiên thi được báo tối đa một lần mỗi 10 phút (BR-M1.24).
const examReportGap = 10 * time.Minute

type cpuSample struct {
	at time.Time
	ns uint64
}

type cpuState struct {
	samples []cpuSample
	// since: mốc bắt đầu tính dữ liệu cho cửa sổ phát hiện (mẫu đầu tiên, hoặc lúc gỡ cảnh báo: FR-008).
	since time.Time
	// Cảnh báo đang chờ của phiên luyện tập.
	warnID      uuid.UUID
	terminateAt time.Time
	// lastReport: lần báo gần nhất của phiên thi.
	lastReport time.Time
}

// average trả tỉ lệ CPU trung bình trong [now − w, now] so với giới hạn cpus; ok = false khi chưa có mẫu từ now − w.
func (c *cpuState) average(now time.Time, w time.Duration, cpus int64) (float64, bool) {
	if len(c.samples) < 2 || cpus <= 0 {
		return 0, false
	}
	from := now.Add(-w)
	var base *cpuSample
	for i := len(c.samples) - 1; i >= 0; i-- {
		if !c.samples[i].at.After(from) {
			base = &c.samples[i]
			break
		}
	}
	last := c.samples[len(c.samples)-1]
	if base == nil || !last.at.After(base.at) || last.ns < base.ns {
		return 0, false
	}
	return float64(last.ns-base.ns) / (float64(last.at.Sub(base.at).Nanoseconds()) * float64(cpus)), true
}

// monitored: phiên LAB_CI và bài lab cpuIntensive không bị giám sát (BR-M1.22, AC-R5.4).
func monitored(sess *store.Session) bool {
	if sess.Priority != string(api.PRACTICE) && sess.Priority != string(api.EXAM) {
		return false
	}
	var env struct {
		CPUIntensive bool `json:"cpuIntensive"`
	}
	_ = json.Unmarshal(sess.Environment, &env)
	return !env.CPUIntensive
}

// observeCPU ghi mẫu CPU mới rồi xét BR-M1.22–BR-M1.24. Gọi dưới sampleMu.
func (s *Service) observeCPU(ctx context.Context, sess *store.Session, ns uint64) {
	if !monitored(sess) {
		return
	}
	now := s.now()
	c := s.cpu[sess.ID]
	if c == nil {
		c = &cpuState{since: now}
		s.cpu[sess.ID] = c
	}
	cpus := profiles[api.Profile(sess.Profile)].cpus
	if n := len(c.samples); n > 0 {
		prev := c.samples[n-1]
		if ns < prev.ns { // bộ đếm đặt lại (môi trường khởi động lại): bỏ chuỗi cũ
			c.samples, c.since = nil, now
		} else if dt := now.Sub(prev.at); dt > 0 && cpus > 0 {
			metrics.SessionCPURatio.WithLabelValues(sess.Priority).
				Observe(float64(ns-prev.ns) / (float64(dt.Nanoseconds()) * float64(cpus)))
		}
	}
	c.samples = append(c.samples, cpuSample{at: now, ns: ns})
	for len(c.samples) > 2 && now.Sub(c.samples[1].at) > cpuKeep {
		c.samples = c.samples[1:]
	}

	vals := s.settings.Get(ctx)
	threshold := vals.CPUAbuseRatio
	// Cảnh báo đang chờ của phiên luyện tập: tới terminateAt thì xét trung bình cpuAbuse.graceMinutes (BR-M1.23).
	if c.warnID != uuid.Nil {
		if now.Before(c.terminateAt) {
			return
		}
		avg, ok := c.average(now, vals.CPUAbuseGrace, cpus)
		if ok && avg >= threshold {
			if !s.abuseTerminate(ctx, sess, c.warnID) {
				return // kết thúc lỗi (CSDL lỗi tạm thời): giữ cảnh báo để lượt lấy mẫu sau thử lại
			}
		} else {
			s.notifier.Notify(sess.ID, map[string]any{"type": "warning-cleared", "code": "CPU_ABUSE"})
			metrics.ResourceViolations.WithLabelValues(sess.Priority, "WARNED").Inc()
			c.since = now // FR-008: xét lại sau một cửa sổ mới
		}
		c.warnID, c.terminateAt = uuid.Nil, time.Time{}
		return
	}
	// Chưa đủ một cửa sổ dữ liệu kể từ mốc since thì chưa xét (CR-MOD-M1 mục 5.5).
	if now.Sub(c.since) < vals.CPUAbuseWindow {
		return
	}
	avg, ok := c.average(now, vals.CPUAbuseWindow, cpus)
	if !ok || avg < threshold {
		return
	}
	switch sess.Priority {
	case string(api.PRACTICE):
		id, err := s.recordViolation(ctx, sess, now, avg, "WARNED")
		if err != nil {
			s.log.Warn("ghi lần phát hiện dùng CPU bất thường", "session", sess.ID, "err", err)
			return
		}
		c.warnID, c.terminateAt = id, now.Add(vals.CPUAbuseGrace)
		s.notifier.Notify(sess.ID, map[string]any{"type": "warning", "code": "CPU_ABUSE", "terminateAt": c.terminateAt})
	case string(api.EXAM):
		if !c.lastReport.IsZero() && now.Sub(c.lastReport) < examReportGap {
			return
		}
		if _, err := s.recordViolation(ctx, sess, now, avg, "REPORTED"); err != nil {
			s.log.Warn("ghi lần phát hiện dùng CPU bất thường", "session", sess.ID, "err", err)
			return
		}
		c.lastReport = now
		metrics.ResourceViolations.WithLabelValues(sess.Priority, "REPORTED").Inc()
	}
}

// recordViolation ghi resource_violations và sự kiện resource-alert trong một transaction (BR-M1.25).
func (s *Service) recordViolation(ctx context.Context, sess *store.Session, now time.Time, ratio float64, action string) (uuid.UUID, error) {
	id := uuid.New()
	err := s.store.InTx(ctx, func(tx pgx.Tx) error {
		if err := store.InsertViolation(ctx, tx, store.Violation{ID: id, SessionID: sess.ID, OwnerUserID: sess.OwnerUserID,
			Priority: sess.Priority, DetectedAt: now, CPURatio: ratio, Action: action}); err != nil {
			return err
		}
		_, err := s.events.Write(ctx, tx, events.SessionResourceAlert, sess.ID.String(), map[string]any{
			"sessionId": sess.ID, "ownerUserId": sess.OwnerUserID, "priority": sess.Priority, "detectedAt": now,
			"cpuRatio": ratio, "action": action, "labels": labelsOf(sess),
		})
		return err
	})
	return id, err
}

// abuseTerminate kết thúc phiên luyện tập RESOURCE_ABUSE và ghi cách xử lý cuối cùng (BR-M1.23, BR-M1.25); trả false
// khi kết thúc lỗi để lượt sau thử lại. Phiên đã kết thúc vì lý do khác trong lúc lấy mẫu (danh sách phiên đọc từ đầu
// lượt) thì lần phát hiện giữ WARNED (review PR #93).
func (s *Service) abuseTerminate(ctx context.Context, sess *store.Session, warnID uuid.UUID) bool {
	ended, err := s.Terminate(ctx, sess.ID, api.EndReasonRESOURCEABUSE)
	if err != nil {
		s.log.Warn("kết thúc phiên dùng CPU bất thường", "session", sess.ID, "err", err)
		return false
	}
	if ended.EndReason == nil || *ended.EndReason != string(api.EndReasonRESOURCEABUSE) {
		return true
	}
	if err := store.SetViolationAction(ctx, s.store.Pool, warnID, "TERMINATED"); err != nil {
		s.log.Warn("ghi cách xử lý lần phát hiện", "session", sess.ID, "err", err)
	}
	metrics.ResourceViolations.WithLabelValues(sess.Priority, "TERMINATED").Inc()
	return true
}

func labelsOf(sess *store.Session) map[string]string {
	if sess.Labels == nil {
		return map[string]string{}
	}
	return sess.Labels
}
