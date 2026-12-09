package dev.crucible.learning.application;

import dev.crucible.learning.api.ProblemException;
import dev.crucible.learning.domain.ClassEntity;
import dev.crucible.learning.domain.ClassRole;
import dev.crucible.learning.domain.ExamEntity;
import dev.crucible.learning.domain.ExamStatus;
import dev.crucible.learning.infrastructure.persistence.ClassMemberRepository;
import dev.crucible.learning.infrastructure.persistence.ClassRepository;
import dev.crucible.learning.infrastructure.persistence.ExamRepository;
import dev.crucible.learning.infrastructure.runtime.generated.ReservationsApi;
import dev.crucible.learning.infrastructure.runtime.generated.model.Reservation;
import dev.crucible.learning.infrastructure.runtime.generated.model.ResizeReservationRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Đồng bộ số chỗ đặt trước của các kỳ thi đang hoạt động khi sĩ số sinh viên của lớp thay đổi
 * (L05, BR-M3.18, AC-L2.13).
 */
@Service
public class ExamReservationSyncService {

    private static final Logger log = LoggerFactory.getLogger(ExamReservationSyncService.class);
    private static final JsonMapper JSON_MAPPER = JsonMapper.builder().build();
    private static final List<ExamStatus> SYNCABLE_STATUSES = List.of(
            ExamStatus.SCHEDULED, ExamStatus.WAITING_ROOM, ExamStatus.IN_PROGRESS
    );

    private final ExamRepository examRepository;
    private final ClassRepository classRepository;
    private final ClassMemberRepository classMemberRepository;
    private final ReservationsApi reservationsApi;
    private final NotificationService notificationService;

    public ExamReservationSyncService(ExamRepository examRepository,
                                      ClassRepository classRepository,
                                      ClassMemberRepository classMemberRepository,
                                      ReservationsApi reservationsApi,
                                      NotificationService notificationService) {
        this.examRepository = examRepository;
        this.classRepository = classRepository;
        this.classMemberRepository = classMemberRepository;
        this.reservationsApi = reservationsApi;
        this.notificationService = notificationService;
    }

    /**
     * Đồng bộ không làm gián đoạn thao tác thêm/xóa sinh viên (BR-M3.18):
     * - Sĩ số mới = 0: không gọi M1 (vì minimum: 1).
     * - Tăng sĩ số bị từ chối (409 CAPACITY_UNAVAILABLE / 402 RESERVATION_BUDGET_EXHAUSTED): giữ reserved_slots,
     *   ghi shortfall_slots + shortfall_reason và gửi cảnh báo giảng viên.
     * - Giảm sĩ số bị từ chối (409 RESERVATION_SLOTS_IN_USE / 409 RESERVATION_CLOSED): giữ reserved_slots, không cảnh báo.
     */
    @Transactional
    public void syncClassActiveExamsQuietly(UUID classId) {
        ClassEntity clazz = classRepository.findById(classId).orElse(null);
        if (clazz == null) {
            return;
        }
        int newStudentCount = Math.toIntExact(classMemberRepository.countByClazzIdAndRole(classId, ClassRole.STUDENT));
        List<ExamEntity> exams = examRepository.findByClassIdAndStatusInAndEndTimeAfter(
                classId, SYNCABLE_STATUSES, Instant.now()
        );
        if (exams.isEmpty()) {
            return;
        }

        for (ExamEntity exam : exams) {
            if (exam.getReservationId() == null) {
                continue;
            }
            if (newStudentCount <= 0) {
                // BR-M3.18 (1): sĩ số mới = 0 -> không gọi M1 vì slots minimum = 1
                exam.setShortfallSlots(0);
                exam.setShortfallReason(null);
                exam.setUpdatedAt(Instant.now());
                examRepository.save(exam);
                continue;
            }
            if (newStudentCount == exam.getReservedSlots() && exam.getShortfallSlots() == 0) {
                continue;
            }
            boolean isIncrease = newStudentCount > exam.getReservedSlots();
            try {
                ResponseEntity<Reservation> resp = reservationsApi.resizeReservation(
                        exam.getReservationId(),
                        new ResizeReservationRequest().slots(newStudentCount)
                );
                int updatedSlots = (resp != null && resp.getBody() != null && resp.getBody().getSlots() != null)
                        ? resp.getBody().getSlots()
                        : newStudentCount;
                exam.setReservedSlots(updatedSlots);
                exam.setShortfallSlots(Math.max(0, newStudentCount - updatedSlots));
                exam.setShortfallReason(exam.getShortfallSlots() > 0 ? "CAPACITY_UNAVAILABLE" : null);
                exam.setUpdatedAt(Instant.now());
                examRepository.save(exam);
            } catch (RestClientResponseException ex) {
                String code = extractErrorCode(ex);
                if (isIncrease) {
                    int shortfall = Math.max(1, newStudentCount - exam.getReservedSlots());
                    String reason = resolveShortfallReason(ex.getStatusCode().value(), code);
                    exam.setShortfallSlots(shortfall);
                    exam.setShortfallReason(reason);
                    exam.setUpdatedAt(Instant.now());
                    examRepository.save(exam);
                    notificationService.notifyExamReservationShortfall(clazz, exam, shortfall, reason);
                    log.warn("Reservation resize increase rejected for exam={} code={} shortfall={}",
                            exam.getId(), reason, shortfall);
                } else {
                    // BR-M3.18 (3): giảm sĩ số bị RESERVATION_SLOTS_IN_USE / RESERVATION_CLOSED -> giữ nguyên, không cảnh báo
                    exam.setShortfallSlots(0);
                    exam.setShortfallReason(null);
                    exam.setUpdatedAt(Instant.now());
                    examRepository.save(exam);
                    log.info("Reservation resize decrease skipped for exam={} status={} code={}",
                            exam.getId(), ex.getStatusCode().value(), code);
                }
            } catch (RestClientException ex) {
                log.warn("Could not reach runtime-api to sync reservation for exam={}: {}", exam.getId(), ex.getMessage());
                if (isIncrease) {
                    int shortfall = Math.max(1, newStudentCount - exam.getReservedSlots());
                    exam.setShortfallSlots(shortfall);
                    exam.setShortfallReason("CAPACITY_UNAVAILABLE");
                    exam.setUpdatedAt(Instant.now());
                    examRepository.save(exam);
                    notificationService.notifyExamReservationShortfall(clazz, exam, shortfall, "CAPACITY_UNAVAILABLE");
                }
            }
        }
    }

    /**
     * Giảng viên bấm nút "Thử lại" đồng bộ đặt trước trên SCR-26 (AC-L2.13).
     * Nếu M1 vẫn từ chối, cập nhật shortfall và ném ProblemException tương ứng cho giao diện.
     */
    @Transactional
    public ExamEntity retrySyncExamReservation(ClassEntity clazz, ExamEntity exam) {
        if (!SYNCABLE_STATUSES.contains(exam.getStatus()) || !exam.getEndTime().isAfter(Instant.now())) {
            throw ProblemException.conflict("EXAM_STATE_CONFLICT", "Kỳ thi đã kết thúc hoặc bị hủy, không thể đồng bộ đặt trước");
        }
        if (exam.getReservationId() == null) {
            throw ProblemException.conflict("EXAM_STATE_CONFLICT", "Kỳ thi chưa có mã đặt trước bên M1");
        }
        int studentCount = Math.toIntExact(classMemberRepository.countByClazzIdAndRole(clazz.getId(), ClassRole.STUDENT));
        if (studentCount <= 0) {
            exam.setShortfallSlots(0);
            exam.setShortfallReason(null);
            exam.setUpdatedAt(Instant.now());
            return examRepository.save(exam);
        }

        try {
            ResponseEntity<Reservation> resp = reservationsApi.resizeReservation(
                    exam.getReservationId(),
                    new ResizeReservationRequest().slots(studentCount)
            );
            int updatedSlots = (resp != null && resp.getBody() != null && resp.getBody().getSlots() != null)
                    ? resp.getBody().getSlots()
                    : studentCount;
            exam.setReservedSlots(updatedSlots);
            exam.setShortfallSlots(Math.max(0, studentCount - updatedSlots));
            exam.setShortfallReason(exam.getShortfallSlots() > 0 ? "CAPACITY_UNAVAILABLE" : null);
            exam.setUpdatedAt(Instant.now());
            return examRepository.save(exam);
        } catch (RestClientResponseException ex) {
            String code = extractErrorCode(ex);
            int statusVal = ex.getStatusCode().value();
            if (studentCount > exam.getReservedSlots()) {
                String reason = resolveShortfallReason(statusVal, code);
                exam.setShortfallSlots(studentCount - exam.getReservedSlots());
                exam.setShortfallReason(reason);
                exam.setUpdatedAt(Instant.now());
                examRepository.save(exam);
                HttpStatus status = statusVal == 402 ? HttpStatus.PAYMENT_REQUIRED : HttpStatus.CONFLICT;
                throw new ProblemException(
                        status,
                        reason,
                        "Chưa thể nâng số chỗ đặt trước lên " + studentCount + " (" + reason + ")"
                );
            }
            if ("RESERVATION_SLOTS_IN_USE".equals(code) || "RESERVATION_CLOSED".equals(code)) {
                exam.setShortfallSlots(0);
                exam.setShortfallReason(null);
                exam.setUpdatedAt(Instant.now());
                return examRepository.save(exam);
            }
            throw new ProblemException(HttpStatus.INTERNAL_SERVER_ERROR, "INTERNAL", "Lỗi khi đồng bộ đặt trước với M1");
        } catch (RestClientException ex) {
            log.error("Failed to sync reservation for exam={}: {}", exam.getId(), ex.getMessage(), ex);
            throw new ProblemException(HttpStatus.INTERNAL_SERVER_ERROR, "INTERNAL", "Không thể kết nối tới runtime-api");
        }
    }

    static String extractErrorCode(RestClientResponseException ex) {
        String body = ex.getResponseBodyAsString();
        if (body == null || body.isBlank()) {
            return null;
        }
        try {
            JsonNode root = JSON_MAPPER.readTree(body);
            if (root != null && root.isObject()) {
                JsonNode code = root.get("code");
                if (code != null && code.isString() && !code.asString().isBlank()) {
                    return code.asString();
                }
            }
        } catch (Exception ignored) {
            // Bỏ qua phản hồi không phải JSON
        }
        return null;
    }

    private static String resolveShortfallReason(int statusCode, String code) {
        if ("RESERVATION_BUDGET_EXHAUSTED".equals(code) || statusCode == 402) {
            return "RESERVATION_BUDGET_EXHAUSTED";
        }
        return "CAPACITY_UNAVAILABLE";
    }
}
