package dev.crucible.learning.application;

import dev.crucible.learning.api.ProblemException;
import dev.crucible.learning.api.generated.model.*;
import dev.crucible.learning.domain.*;
import dev.crucible.learning.domain.ClassRole;
import dev.crucible.learning.domain.ExamFeedbackMode;
import dev.crucible.learning.domain.ExamStatus;
import dev.crucible.learning.domain.ExamTimeAdjustmentStatus;
import dev.crucible.learning.infrastructure.content.generated.LabsApi;
import dev.crucible.learning.infrastructure.content.generated.model.LabSummary;
import dev.crucible.learning.infrastructure.persistence.*;
import dev.crucible.learning.infrastructure.runtime.generated.CapacityApi;
import dev.crucible.learning.infrastructure.runtime.generated.ReservationsApi;
import dev.crucible.learning.infrastructure.runtime.generated.model.*;
import dev.crucible.platform.events.OutboxPublisher;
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

import java.math.BigDecimal;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.*;
import java.util.stream.Collectors;

/**
 * Nghiệp vụ lên lịch, đổi giờ, hủy kỳ thi, chốt tham số hệ thống và đặt trước tài nguyên bên M1
 * (L04, L05, BR-M3.07, BR-M3.18, AC-L2.1, AC-L2.13, AC-R2.7).
 */
@Service
public class ExamSchedulingService {

    private static final Logger log = LoggerFactory.getLogger(ExamSchedulingService.class);
    private static final String CLASS_NOT_FOUND_MESSAGE = "Không tìm thấy lớp học";
    private static final String EXAM_NOT_FOUND_MESSAGE = "Không tìm thấy kỳ thi";
    private static final int MAX_TITLE_LENGTH = 255;
    private static final int MAX_DESCRIPTION_LENGTH = 2000;
    private static final int DEFAULT_MAX_DURATION_MINUTES = 180;
    private static final int DEFAULT_AUTO_COMPENSATION_MAX_MINUTES = 15;
    private static final int DEFAULT_EXTRA_TIME_MAX_MINUTES = 30;
    private static final int DEFAULT_WAITING_ROOM_MINUTES = 15;
    private static final int DEFAULT_REGRADE_WINDOW_DAYS = 7;
    private static final JsonMapper JSON_MAPPER = JsonMapper.builder().build();

    private final ClassRepository classRepository;
    private final ClassMemberRepository classMemberRepository;
    private final ExamRepository examRepository;
    private final PublishedLabRepository publishedLabRepository;
    private final LearningAttemptRepository learningAttemptRepository;
    private final ExamTimeAdjustmentRepository examTimeAdjustmentRepository;
    private final SettingRepository settingRepository;
    private final LabsApi labsApi;
    private final ReservationsApi reservationsApi;
    private final CapacityApi capacityApi;
    private final ExamReservationSyncService reservationSyncService;
    private final NotificationService notificationService;
    private final OutboxPublisher outboxPublisher;

    public ExamSchedulingService(ClassRepository classRepository,
                                 ClassMemberRepository classMemberRepository,
                                 ExamRepository examRepository,
                                 PublishedLabRepository publishedLabRepository,
                                 LearningAttemptRepository learningAttemptRepository,
                                 ExamTimeAdjustmentRepository examTimeAdjustmentRepository,
                                 SettingRepository settingRepository,
                                 LabsApi labsApi,
                                 ReservationsApi reservationsApi,
                                 CapacityApi capacityApi,
                                 ExamReservationSyncService reservationSyncService,
                                 NotificationService notificationService,
                                 OutboxPublisher outboxPublisher) {
        this.classRepository = classRepository;
        this.classMemberRepository = classMemberRepository;
        this.examRepository = examRepository;
        this.publishedLabRepository = publishedLabRepository;
        this.learningAttemptRepository = learningAttemptRepository;
        this.examTimeAdjustmentRepository = examTimeAdjustmentRepository;
        this.settingRepository = settingRepository;
        this.labsApi = labsApi;
        this.reservationsApi = reservationsApi;
        this.capacityApi = capacityApi;
        this.reservationSyncService = reservationSyncService;
        this.notificationService = notificationService;
        this.outboxPublisher = outboxPublisher;
    }

    @Transactional(readOnly = true)
    public List<ExamItem> listClassExams(UUID classId, UUID requestingUserId, boolean isAdmin) {
        classRepository.findById(classId)
                .orElseThrow(() -> ProblemException.notFound(CLASS_NOT_FOUND_MESSAGE));

        boolean isStaff = isAdmin;
        if (!isAdmin) {
            ClassMemberEntity member = classMemberRepository.findByClazzIdAndUserId(classId, requestingUserId)
                    .orElseThrow(() -> ProblemException.notFound(CLASS_NOT_FOUND_MESSAGE));
            isStaff = member.getRole() == ClassRole.INSTRUCTOR || member.getRole() == ClassRole.TEACHING_ASSISTANT;
        }

        List<ExamEntity> exams = examRepository.findByClassIdOrderByStartTimeDesc(classId);
        if (exams.isEmpty()) {
            return List.of();
        }
        return buildExamItems(classId, exams, requestingUserId, isStaff);
    }

    @Transactional(readOnly = true)
    public ExamItem getExam(UUID examId, UUID requestingUserId, boolean isAdmin) {
        ExamEntity exam = examRepository.findById(examId)
                .orElseThrow(() -> ProblemException.notFound(EXAM_NOT_FOUND_MESSAGE));

        boolean isStaff = isAdmin;
        if (!isAdmin) {
            ClassMemberEntity member = classMemberRepository.findByClazzIdAndUserId(exam.getClassId(), requestingUserId)
                    .orElseThrow(() -> ProblemException.notFound(EXAM_NOT_FOUND_MESSAGE));
            isStaff = member.getRole() == ClassRole.INSTRUCTOR || member.getRole() == ClassRole.TEACHING_ASSISTANT;
        }
        return buildExamItems(exam.getClassId(), List.of(exam), requestingUserId, isStaff).getFirst();
    }

    /**
     * Lên lịch kỳ thi mới, chốt các tham số exam.* từ bảng settings và tạo đặt trước bên M1
     * (BR-M3.07, AC-L2.1, AC-P1.4, CR-DOC-03 mục 4.1).
     */
    @Transactional
    public ExamItem createClassExam(UUID classId,
                                    CreateExamRequest request,
                                    UUID requestingUserId,
                                    boolean isAdmin) {
        ClassEntity clazz = classRepository.findById(classId)
                .orElseThrow(() -> ProblemException.notFound(CLASS_NOT_FOUND_MESSAGE));
        requireClassInstructor(classId, requestingUserId, isAdmin, CLASS_NOT_FOUND_MESSAGE);

        if (request == null) {
            throw ProblemException.validationFailed("Nội dung yêu cầu không được để trống");
        }
        if (request.getLabId() == null) {
            throw ProblemException.validationFailed("Mã bài lab không được để trống");
        }
        String title = normalizeRequiredTitle(request.getTitle());
        String description = normalizeDescription(request.getDescription());
        if (request.getStartTime() == null || request.getEndTime() == null || request.getEntryDeadline() == null) {
            throw ProblemException.validationFailed("Thiếu thời điểm bắt đầu, kết thúc hoặc hạn chót vào thi");
        }

        Instant startTime = request.getStartTime().toInstant();
        Instant endTime = request.getEndTime().toInstant();
        Instant entryDeadline = request.getEntryDeadline().toInstant();

        int maxDurationMinutes = readSettingInt("exam.maxDurationMinutes", DEFAULT_MAX_DURATION_MINUTES);
        int autoCompMaxMinutes = readSettingInt("exam.autoCompensationMaxMinutes", DEFAULT_AUTO_COMPENSATION_MAX_MINUTES);
        int extraTimeMaxMinutes = readSettingInt("exam.extraTimeMaxMinutes", DEFAULT_EXTRA_TIME_MAX_MINUTES);
        int waitingRoomMinutes = readSettingInt("exam.waitingRoomMinutes", DEFAULT_WAITING_ROOM_MINUTES);
        int defaultRegradeDays = readSettingInt("regrade.defaultWindowDays", DEFAULT_REGRADE_WINDOW_DAYS);

        validateScheduleWindow(startTime, endTime, entryDeadline, maxDurationMinutes, true);

        int regradeWindowDays = request.getRegradeWindowDays() != null ? request.getRegradeWindowDays() : defaultRegradeDays;
        if (regradeWindowDays < 1 || regradeWindowDays > 30) {
            throw ProblemException.validationFailed("Thời hạn phúc khảo phải nằm trong khoảng 1 đến 30 ngày");
        }

        ExamFeedbackMode feedbackMode = toDomainFeedbackMode(request.getFeedbackMode());
        boolean hintsEnabled = Boolean.TRUE.equals(request.getHintsEnabled());

        int studentCount = Math.toIntExact(classMemberRepository.countByClazzIdAndRole(classId, ClassRole.STUDENT));
        if (studentCount <= 0) {
            throw ProblemException.validationFailed("Lớp học cần có ít nhất 1 sinh viên trước khi lên lịch kỳ thi");
        }

        ResolvedLabSpec labSpec = resolveLabForExam(request.getLabId());
        UUID examId = UUID.randomUUID();
        String reservationRef = "exam:" + examId;

        Reservation reservation = callCreateReservation(
                reservationRef,
                clazz.getQuotaAccountRef(),
                labSpec,
                studentCount,
                startTime,
                endTime
        );

        ExamEntity entity = new ExamEntity();
        entity.setId(examId);
        entity.setClassId(classId);
        entity.setLabId(labSpec.labId());
        entity.setVersionId(labSpec.versionId());
        entity.setTitle(title);
        entity.setDescription(description);
        entity.setStartTime(startTime);
        entity.setEndTime(endTime);
        entity.setEntryDeadline(entryDeadline);
        entity.setFeedbackMode(feedbackMode);
        entity.setHintsEnabled(hintsEnabled);
        entity.setReservationId(reservation.getId());
        entity.setReservationRef(reservationRef);
        entity.setReservedSlots(reservation.getSlots() != null ? reservation.getSlots() : studentCount);
        entity.setShortfallSlots(0);
        entity.setShortfallReason(null);
        entity.setMaxDurationMinutes(maxDurationMinutes);
        entity.setAutoCompensationMaxMinutes(autoCompMaxMinutes);
        entity.setExtraTimeMaxMinutes(extraTimeMaxMinutes);
        entity.setWaitingRoomMinutes(waitingRoomMinutes);
        entity.setRegradeWindowDays(regradeWindowDays);
        entity.setStatus(ExamStatus.SCHEDULED);
        Instant now = Instant.now();
        entity.setCreatedAt(now);
        entity.setUpdatedAt(now);

        ExamEntity saved = examRepository.saveAndFlush(entity);
        notificationService.notifyExamScheduled(clazz, saved);
        return buildExamItems(classId, List.of(saved), requestingUserId, true).getFirst();
    }

    /**
     * Đổi giờ kỳ thi (gọi resizeReservation bên M1 trong một thao tác), hoặc đổi cấu hình kỳ thi
     * (BR-M3.07, CR-MOD-M3 mục 4.1).
     */
    @Transactional
    public ExamItem updateExam(UUID examId,
                               UpdateExamRequest request,
                               UUID requestingUserId,
                               boolean isAdmin) {
        ExamEntity exam = examRepository.findById(examId)
                .orElseThrow(() -> ProblemException.notFound(EXAM_NOT_FOUND_MESSAGE));
        requireClassInstructor(exam.getClassId(), requestingUserId, isAdmin, EXAM_NOT_FOUND_MESSAGE);

        if (request == null || isEmptyUpdate(request)) {
            throw ProblemException.validationFailed("Cần cung cấp ít nhất một trường để cập nhật kỳ thi");
        }
        if (exam.getStatus() == ExamStatus.CANCELLED) {
            throw ProblemException.conflict("EXAM_STATE_CONFLICT", "Không thể cập nhật kỳ thi đã hủy");
        }

        String nextTitle = request.getTitle() != null ? normalizeRequiredTitle(request.getTitle()) : exam.getTitle();
        String nextDescription = request.getDescription() != null
                ? normalizeDescription(request.getDescription())
                : exam.getDescription();
        Instant nextStart = request.getStartTime() != null ? request.getStartTime().toInstant() : exam.getStartTime();
        Instant nextEnd = request.getEndTime() != null ? request.getEndTime().toInstant() : exam.getEndTime();
        Instant nextEntry = request.getEntryDeadline() != null ? request.getEntryDeadline().toInstant() : exam.getEntryDeadline();
        ExamFeedbackMode nextFeedback = request.getFeedbackMode() != null
                ? toDomainFeedbackMode(request.getFeedbackMode())
                : exam.getFeedbackMode();
        boolean nextHints = request.getHintsEnabled() != null ? request.getHintsEnabled() : exam.isHintsEnabled();
        int nextRegradeDays = request.getRegradeWindowDays() != null
                ? request.getRegradeWindowDays()
                : exam.getRegradeWindowDays();

        if (nextRegradeDays < 1 || nextRegradeDays > 30) {
            throw ProblemException.validationFailed("Thời hạn phúc khảo phải nằm trong khoảng 1 đến 30 ngày");
        }

        boolean scheduleChanged = !nextStart.equals(exam.getStartTime())
                || !nextEnd.equals(exam.getEndTime())
                || !nextEntry.equals(exam.getEntryDeadline());
        boolean reservationWindowChanged = !nextStart.equals(exam.getStartTime()) || !nextEnd.equals(exam.getEndTime());

        if (scheduleChanged) {
            if (exam.getStatus() != ExamStatus.SCHEDULED) {
                throw ProblemException.conflict("EXAM_STATE_CONFLICT", "Chỉ có thể đổi giờ thi khi kỳ thi đang ở trạng thái SCHEDULED");
            }
            validateScheduleWindow(nextStart, nextEnd, nextEntry, exam.getMaxDurationMinutes(), true);
        }

        if (reservationWindowChanged && exam.getReservationId() != null) {
            ResolvedLabSpec labSpec = resolveCachedLabSpec(exam.getLabId(), exam.getVersionId());
            int requiredSlots = Math.max(1, exam.getReservedSlots());
            callResizeReservationWindow(exam.getReservationId(), labSpec.profile(), requiredSlots, nextStart, nextEnd);
        }

        exam.setTitle(nextTitle);
        exam.setDescription(nextDescription);
        exam.setStartTime(nextStart);
        exam.setEndTime(nextEnd);
        exam.setEntryDeadline(nextEntry);
        exam.setFeedbackMode(nextFeedback);
        exam.setHintsEnabled(nextHints);
        exam.setRegradeWindowDays(nextRegradeDays);
        exam.setUpdatedAt(Instant.now());

        ExamEntity saved = examRepository.saveAndFlush(exam);
        return buildExamItems(saved.getClassId(), List.of(saved), requestingUserId, true).getFirst();
    }

    /**
     * Hủy kỳ thi trước giờ bắt đầu và giải phóng đặt trước bên M1 (AC-R2.7, CR-MOD-M3 mục 4.1).
     */
    @Transactional
    public void cancelExam(UUID examId, UUID requestingUserId, boolean isAdmin) {
        ExamEntity exam = examRepository.findById(examId)
                .orElseThrow(() -> ProblemException.notFound(EXAM_NOT_FOUND_MESSAGE));
        requireClassInstructor(exam.getClassId(), requestingUserId, isAdmin, EXAM_NOT_FOUND_MESSAGE);

        if (exam.getStatus() != ExamStatus.SCHEDULED && exam.getStatus() != ExamStatus.WAITING_ROOM) {
            throw ProblemException.conflict("EXAM_STATE_CONFLICT", "Chỉ có thể hủy kỳ thi trước giờ bắt đầu");
        }

        ExamStatus previousStatus = exam.getStatus();
        if (exam.getReservationId() != null) {
            try {
                reservationsApi.cancelReservation(exam.getReservationId());
            } catch (RestClientResponseException ex) {
                if (ex.getStatusCode().value() != 404) {
                    log.error("Failed to cancel reservation {} for exam {}: status={}",
                            exam.getReservationId(), examId, ex.getStatusCode().value(), ex);
                    throw new ProblemException(
                            HttpStatus.INTERNAL_SERVER_ERROR,
                            "INTERNAL",
                            "Không thể hủy đặt trước tài nguyên bên M1"
                    );
                }
            } catch (RestClientException ex) {
                log.error("Could not reach runtime-api to cancel reservation {} for exam {}: {}",
                        exam.getReservationId(), examId, ex.getMessage(), ex);
                throw new ProblemException(
                        HttpStatus.INTERNAL_SERVER_ERROR,
                        "INTERNAL",
                        "Không thể kết nối tới runtime-api để hủy đặt trước"
                );
            }
        }

        Instant now = Instant.now();
        exam.setStatus(ExamStatus.CANCELLED);
        exam.setShortfallSlots(0);
        exam.setShortfallReason(null);
        exam.setUpdatedAt(now);
        examRepository.saveAndFlush(exam);

        // CR-MOD-M3 mục 4.1: hủy khi đã vào phòng chờ (WAITING_ROOM) -> phát learning.exam.closed
        if (previousStatus == ExamStatus.WAITING_ROOM) {
            publishExamClosedEvent(exam, now);
        }
    }

    @Transactional
    public ExamItem syncExamReservation(UUID examId, UUID requestingUserId, boolean isAdmin) {
        ExamEntity exam = examRepository.findById(examId)
                .orElseThrow(() -> ProblemException.notFound(EXAM_NOT_FOUND_MESSAGE));
        ClassEntity clazz = classRepository.findById(exam.getClassId())
                .orElseThrow(() -> ProblemException.notFound(EXAM_NOT_FOUND_MESSAGE));
        requireClassInstructor(exam.getClassId(), requestingUserId, isAdmin, EXAM_NOT_FOUND_MESSAGE);

        ExamEntity updated = reservationSyncService.retrySyncExamReservation(clazz, exam);
        return buildExamItems(updated.getClassId(), List.of(updated), requestingUserId, true).getFirst();
    }

    public void publishExamClosedEvent(ExamEntity exam, Instant closedAt) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("examId", exam.getId().toString());
        payload.put("reservationRef", exam.getReservationRef());
        payload.put("closedAt", closedAt.atOffset(ZoneOffset.UTC).toString());
        outboxPublisher.publish("learning.exam.closed", exam.getId().toString(), payload);
    }

    private Reservation callCreateReservation(String reservationRef,
                                              String quotaAccountRef,
                                              ResolvedLabSpec labSpec,
                                              int slots,
                                              Instant startTime,
                                              Instant endTime) {
        Profile runtimeProfile = toRuntimeProfile(labSpec.profile());
        ReservationCreate req = new ReservationCreate(
                reservationRef,
                quotaAccountRef,
                runtimeProfile,
                slots,
                new LinkedHashSet<>(List.of(labSpec.image())),
                startTime.atOffset(ZoneOffset.UTC),
                endTime.atOffset(ZoneOffset.UTC)
        );
        if (!labSpec.capabilities().isEmpty()) {
            Set<ReservationCreate.WarmCapabilitiesEnum> warmCaps = new LinkedHashSet<>();
            for (String cap : labSpec.capabilities()) {
                try {
                    warmCaps.add(ReservationCreate.WarmCapabilitiesEnum.fromValue(cap));
                } catch (IllegalArgumentException ignored) {
                    log.warn("Ignoring unknown capability {} when creating reservation", cap);
                }
            }
            if (!warmCaps.isEmpty()) {
                req.setWarmCapabilities(warmCaps);
            }
        }

        try {
            ResponseEntity<Reservation> resp = reservationsApi.createReservation(UUID.randomUUID(), req);
            if (resp == null || resp.getBody() == null) {
                throw new ProblemException(HttpStatus.INTERNAL_SERVER_ERROR, "INTERNAL", "Phản hồi rỗng từ runtime-api");
            }
            return resp.getBody();
        } catch (RestClientResponseException ex) {
            throw translateReservationFailure(ex, runtimeProfile, slots, startTime, endTime);
        } catch (RestClientException ex) {
            log.error("Failed to connect to runtime-api for createReservation: {}", ex.getMessage(), ex);
            throw new ProblemException(HttpStatus.INTERNAL_SERVER_ERROR, "INTERNAL", "Không thể kết nối tới runtime-api");
        }
    }

    private void callResizeReservationWindow(UUID reservationId,
                                             String profile,
                                             int slots,
                                             Instant newStart,
                                             Instant newEnd) {
        Profile runtimeProfile = toRuntimeProfile(profile);
        ResizeReservationRequest req = new ResizeReservationRequest()
                .startsAt(newStart.atOffset(ZoneOffset.UTC))
                .endsAt(newEnd.atOffset(ZoneOffset.UTC));
        try {
            reservationsApi.resizeReservation(reservationId, req);
        } catch (RestClientResponseException ex) {
            throw translateReservationFailure(ex, runtimeProfile, slots, newStart, newEnd);
        } catch (RestClientException ex) {
            log.error("Failed to connect to runtime-api for resizeReservation: {}", ex.getMessage(), ex);
            throw new ProblemException(HttpStatus.INTERNAL_SERVER_ERROR, "INTERNAL", "Không thể kết nối tới runtime-api");
        }
    }

    private ProblemException translateReservationFailure(RestClientResponseException ex,
                                                         Profile profile,
                                                         int requiredSlots,
                                                         Instant startTime,
                                                         Instant endTime) {
        int statusVal = ex.getStatusCode().value();
        ParsedM1Error parsed = parseM1Error(ex.getResponseBodyAsString());
        String code = parsed.code();
        if (code == null || code.isBlank()) {
            if (statusVal == 402) {
                code = "RESERVATION_BUDGET_EXHAUSTED";
            } else if (statusVal == 409) {
                code = "CAPACITY_UNAVAILABLE";
            } else if (statusVal == 422) {
                code = "ENVIRONMENT_NOT_ALLOWED";
            }
        }

        if ("CAPACITY_UNAVAILABLE".equals(code)) {
            int durationMinutes = (int) Math.max(15, ExamPolicy.computeDurationMinutes(startTime, endTime));
            List<Map<String, Object>> suggestedWindows = fetchSuggestedWindows(profile, requiredSlots, durationMinutes, startTime);

            Map<String, Object> capacityMap = new LinkedHashMap<>();
            capacityMap.put("profile", parsed.capacityProfile() != null ? parsed.capacityProfile() : profile.getValue());
            capacityMap.put("requiredSlots", parsed.requiredSlots() != null ? parsed.requiredSlots() : requiredSlots);
            capacityMap.put("availableSlots", parsed.availableSlots() != null ? parsed.availableSlots() : 0);

            Map<String, Object> extensions = new LinkedHashMap<>();
            extensions.put("capacity", capacityMap);
            extensions.put("suggestedWindows", suggestedWindows);

            String detail = parsed.detail() != null
                    ? parsed.detail()
                    : "Sức chứa khả dụng không đủ cho khung giờ kỳ thi đã chọn";
            return new ProblemException(HttpStatus.CONFLICT, "CAPACITY_UNAVAILABLE", detail, extensions);
        }

        if ("RESERVATION_BUDGET_EXHAUSTED".equals(code)) {
            String detail = parsed.detail() != null
                    ? parsed.detail()
                    : "Ngân sách đặt trước chỗ × giờ trong tháng của giảng viên đã hết";
            return new ProblemException(HttpStatus.PAYMENT_REQUIRED, "RESERVATION_BUDGET_EXHAUSTED", detail);
        }

        if ("RESERVATION_STARTED".equals(code)) {
            String detail = parsed.detail() != null
                    ? parsed.detail()
                    : "Không thể đổi giờ thi vì hệ thống đã bắt đầu giữ chỗ cho kỳ thi";
            return new ProblemException(HttpStatus.CONFLICT, "RESERVATION_STARTED", detail);
        }

        if ("ENVIRONMENT_NOT_ALLOWED".equals(code)) {
            String detail = parsed.detail() != null
                    ? parsed.detail()
                    : "Image hoặc capability của bài lab không được cấp phép trên cụm hiện tại";
            return new ProblemException(HttpStatus.UNPROCESSABLE_CONTENT, "ENVIRONMENT_NOT_ALLOWED", detail);
        }

        log.error("Runtime reservation call failed with status {} code={}", statusVal, code, ex);
        return new ProblemException(HttpStatus.INTERNAL_SERVER_ERROR, "INTERNAL", "Lỗi nội bộ khi đặt trước tài nguyên bên M1");
    }

    private List<Map<String, Object>> fetchSuggestedWindows(Profile profile,
                                                            int slots,
                                                            int durationMinutes,
                                                            Instant from) {
        try {
            ResponseEntity<FindCapacityWindows200Response> resp = capacityApi.findCapacityWindows(
                    profile, slots, durationMinutes, from.atOffset(ZoneOffset.UTC), "07:00", "21:00", 3
            );
            if (resp == null || resp.getBody() == null || resp.getBody().getWindows() == null) {
                return List.of();
            }
            List<Map<String, Object>> list = new ArrayList<>();
            for (FindCapacityWindows200ResponseWindowsInner w : resp.getBody().getWindows()) {
                Map<String, Object> item = new LinkedHashMap<>();
                item.put("startsAt", w.getStartsAt());
                item.put("endsAt", w.getEndsAt());
                item.put("availableSlots", w.getAvailableSlots());
                list.add(item);
            }
            return list;
        } catch (Exception ex) {
            log.warn("Could not fetch capacity window suggestions from runtime-api: {}", ex.getMessage());
            return List.of();
        }
    }

    private ResolvedLabSpec resolveLabForExam(UUID labId) {
        try {
            ResponseEntity<LabSummary> resp = labsApi.getLabSummary(labId);
            if (resp != null && resp.getBody() != null) {
                LabSummary summary = resp.getBody();
                UUID versionId = summary.getVersionId();
                if (versionId == null) {
                    throw ProblemException.validationFailed("Bài lab chưa có phiên bản xuất bản hợp lệ (thiếu versionId)");
                }
                String profile = summary.getProfile() != null ? summary.getProfile().getValue() : "small";
                String image = (summary.getImage() != null && !summary.getImage().isBlank())
                        ? summary.getImage()
                        : "ubuntu-nginx";
                List<String> caps = summary.getCapabilities() != null
                        ? summary.getCapabilities().stream().map(LabSummary.CapabilitiesEnum::getValue).toList()
                        : List.of();

                PublishedLabEntity cached = publishedLabRepository.findById(versionId).orElseGet(() -> new PublishedLabEntity(
                        versionId,
                        labId,
                        summary.getVersion() != null ? summary.getVersion() : 1,
                        summary.getSlug() != null ? summary.getSlug() : "lab-" + labId,
                        summary.getTitle() != null ? summary.getTitle() : "Lab " + labId,
                        summary.getMaxScore() != null ? summary.getMaxScore() : BigDecimal.valueOf(100),
                        summary.getStepCount() != null ? summary.getStepCount() : 1,
                        image,
                        profile,
                        Instant.now()
                ));
                cached.setImage(image);
                cached.setProfile(profile);
                cached.setCapabilities(caps);
                publishedLabRepository.save(cached);
                return new ResolvedLabSpec(labId, versionId, profile, image, caps);
            }
        } catch (RestClientResponseException ex) {
            if (ex.getStatusCode().value() == 404) {
                throw ProblemException.notFound("Không tìm thấy phiên bản đã xuất bản của bài lab");
            }
            log.warn("Could not fetch lab summary {} from M2 (status {}): falling back to local cache",
                    labId, ex.getStatusCode().value());
        } catch (RestClientException ex) {
            log.warn("Could not reach M2 for lab summary {}: falling back to local cache", labId);
        }

        PublishedLabEntity local = publishedLabRepository.findFirstByLabIdOrderByVersionDesc(labId)
                .orElseThrow(() -> ProblemException.conflict("LAB_NOT_PUBLISHED", "Bài lab chưa có phiên bản xuất bản"));
        return new ResolvedLabSpec(
                local.getLabId(),
                local.getVersionId(),
                local.getProfile(),
                local.getImage(),
                local.getCapabilities() != null ? local.getCapabilities() : List.of()
        );
    }

    private ResolvedLabSpec resolveCachedLabSpec(UUID labId, UUID versionId) {
        PublishedLabEntity entity = publishedLabRepository.findById(versionId)
                .or(() -> publishedLabRepository.findFirstByLabIdOrderByVersionDesc(labId))
                .orElse(null);
        if (entity != null) {
            return new ResolvedLabSpec(
                    entity.getLabId(),
                    entity.getVersionId(),
                    entity.getProfile(),
                    entity.getImage(),
                    entity.getCapabilities() != null ? entity.getCapabilities() : List.of()
            );
        }
        return new ResolvedLabSpec(labId, versionId, "small", "ubuntu-nginx", List.of());
    }

    private List<ExamItem> buildExamItems(UUID classId,
                                          List<ExamEntity> exams,
                                          UUID requestingUserId,
                                          boolean isStaff) {
        List<UUID> examIds = exams.stream().map(ExamEntity::getId).toList();
        List<UUID> versionIds = exams.stream().map(ExamEntity::getVersionId).distinct().toList();
        Map<UUID, PublishedLabEntity> labByVersion = publishedLabRepository.findAllById(versionIds).stream()
                .collect(Collectors.toMap(PublishedLabEntity::getVersionId, l -> l, (a, b) -> a));

        Map<UUID, LearningAttemptEntity> myAttemptByExam = new HashMap<>();
        for (LearningAttemptEntity a : learningAttemptRepository.findByContextTypeAndContextIdIn(AttemptContextType.EXAM, examIds)) {
            if (a.getUserId().equals(requestingUserId)) {
                myAttemptByExam.merge(a.getContextId(), a,
                        (a1, a2) -> a1.getAttemptNumber() >= a2.getAttemptNumber() ? a1 : a2);
            }
        }

        Map<UUID, Long> pendingAdjustmentCounts = isStaff
                ? examTimeAdjustmentRepository.findByExamIdInAndStatus(examIds, ExamTimeAdjustmentStatus.PENDING).stream()
                .collect(Collectors.groupingBy(ExamTimeAdjustmentEntity::getExamId, Collectors.counting()))
                : Map.of();

        int studentCount = Math.toIntExact(classMemberRepository.countByClazzIdAndRole(classId, ClassRole.STUDENT));

        List<ExamItem> items = new ArrayList<>(exams.size());
        for (ExamEntity exam : exams) {
            PublishedLabEntity lab = labByVersion.get(exam.getVersionId());
            String labTitle = lab != null ? lab.getTitle() : "Lab " + exam.getLabId().toString().substring(0, 8);
            String labSlug = lab != null ? lab.getSlug() : "lab-" + exam.getLabId().toString().substring(0, 8);
            String profile = lab != null ? lab.getProfile() : "small";

            Instant waitingRoomOpensAt = ExamPolicy.computeWaitingRoomOpensAt(
                    exam.getStartTime(), exam.getWaitingRoomMinutes()
            );

            ExamItem item = new ExamItem(
                    exam.getId(),
                    exam.getClassId(),
                    exam.getLabId(),
                    exam.getVersionId(),
                    labTitle,
                    labSlug,
                    profile,
                    exam.getTitle(),
                    exam.getStartTime().atOffset(ZoneOffset.UTC),
                    exam.getEndTime().atOffset(ZoneOffset.UTC),
                    exam.getEntryDeadline().atOffset(ZoneOffset.UTC),
                    waitingRoomOpensAt.atOffset(ZoneOffset.UTC),
                    dev.crucible.learning.api.generated.model.ExamFeedbackMode.fromValue(exam.getFeedbackMode().name()),
                    exam.isHintsEnabled(),
                    exam.getReservationRef(),
                    exam.getReservedSlots(),
                    exam.getShortfallSlots(),
                    studentCount,
                    exam.getMaxDurationMinutes(),
                    exam.getAutoCompensationMaxMinutes(),
                    exam.getExtraTimeMaxMinutes(),
                    exam.getWaitingRoomMinutes(),
                    exam.getRegradeWindowDays(),
                    dev.crucible.learning.api.generated.model.ExamStatus.fromValue(exam.getStatus().name()),
                    exam.getCreatedAt().atOffset(ZoneOffset.UTC),
                    exam.getUpdatedAt().atOffset(ZoneOffset.UTC)
            );
            item.setDescription(exam.getDescription());
            item.setReservationId(exam.getReservationId());
            item.setShortfallReason(exam.getShortfallReason());
            if (exam.getPublishedAt() != null) {
                item.setPublishedAt(exam.getPublishedAt().atOffset(ZoneOffset.UTC));
            }
            if (isStaff) {
                item.setPendingTimeAdjustmentCount(pendingAdjustmentCounts.getOrDefault(exam.getId(), 0L).intValue());
            }
            LearningAttemptEntity myAttempt = myAttemptByExam.get(exam.getId());
            if (myAttempt != null) {
                Instant effDeadline = myAttempt.getEffectiveDeadline() != null
                        ? myAttempt.getEffectiveDeadline()
                        : exam.getEndTime();
                ExamAttemptSummary summary = new ExamAttemptSummary(
                        myAttempt.getAttemptId(),
                        ExamAttemptSummary.StateEnum.fromValue(myAttempt.getState().name()),
                        myAttempt.getStartedAt().atOffset(ZoneOffset.UTC),
                        effDeadline.atOffset(ZoneOffset.UTC),
                        myAttempt.getAutoCompensatedSeconds(),
                        myAttempt.getExtraTimeMinutes()
                );
                summary.setSessionId(myAttempt.getSessionId());
                if (myAttempt.getSubmittedAt() != null) {
                    summary.setSubmittedAt(myAttempt.getSubmittedAt().atOffset(ZoneOffset.UTC));
                }
                if (myAttempt.getLostAt() != null) {
                    summary.setLostAt(myAttempt.getLostAt().atOffset(ZoneOffset.UTC));
                }
                if (exam.getStatus() == ExamStatus.PUBLISHED) {
                    summary.setRawScore(myAttempt.getRawScore());
                    summary.setFinalScore(myAttempt.getFinalScore());
                    summary.setMaxScore(myAttempt.getMaxScore());
                }
                item.setMyAttempt(summary);
            }
            items.add(item);
        }
        return items;
    }

    private void requireClassInstructor(UUID classId, UUID requestingUserId, boolean isAdmin, String notFoundMessage) {
        if (isAdmin) {
            return;
        }
        ClassMemberEntity member = classMemberRepository.findByClazzIdAndUserId(classId, requestingUserId)
                .orElseThrow(() -> ProblemException.notFound(notFoundMessage));
        if (member.getRole() != ClassRole.INSTRUCTOR) {
            throw ProblemException.forbidden("Chỉ giảng viên phụ trách của lớp mới có quyền quản lý lịch thi");
        }
    }

    private void validateScheduleWindow(Instant startTime,
                                        Instant endTime,
                                        Instant entryDeadline,
                                        int maxDurationMinutes,
                                        boolean requireFutureStart) {
        if (requireFutureStart && !startTime.isAfter(Instant.now())) {
            throw ProblemException.validationFailed("Giờ bắt đầu kỳ thi phải nằm trong tương lai");
        }
        if (!endTime.isAfter(startTime)) {
            throw ProblemException.validationFailed("Giờ kết thúc kỳ thi phải sau giờ bắt đầu");
        }
        long durationMinutes = ExamPolicy.computeDurationMinutes(startTime, endTime);
        if (durationMinutes < 15) {
            throw ProblemException.validationFailed("Thời lượng kỳ thi tối thiểu là 15 phút");
        }
        if (durationMinutes > maxDurationMinutes) {
            throw ProblemException.validationFailed(
                    "Thời lượng kỳ thi (" + durationMinutes + " phút) vượt quá giới hạn cho phép (" + maxDurationMinutes + " phút)"
            );
        }
        if (entryDeadline.isBefore(startTime) || entryDeadline.isAfter(endTime)) {
            throw ProblemException.validationFailed("Hạn chót vào thi phải nằm giữa giờ bắt đầu và giờ kết thúc kỳ thi");
        }
    }

    private int readSettingInt(String key, int fallback) {
        return settingRepository.findById(key)
                .map(s -> s.getValue() != null ? s.getValue().intValue() : fallback)
                .orElse(fallback);
    }

    private static String normalizeRequiredTitle(String raw) {
        if (raw == null || raw.isBlank()) {
            throw ProblemException.validationFailed("Tiêu đề kỳ thi không được để trống");
        }
        String trimmed = raw.trim();
        if (trimmed.length() > MAX_TITLE_LENGTH) {
            throw ProblemException.validationFailed("Tiêu đề kỳ thi vượt quá 255 ký tự");
        }
        return trimmed;
    }

    private static String normalizeDescription(String raw) {
        if (raw == null) {
            return null;
        }
        String trimmed = raw.trim();
        if (trimmed.length() > MAX_DESCRIPTION_LENGTH) {
            throw ProblemException.validationFailed("Mô tả kỳ thi vượt quá 2000 ký tự");
        }
        return trimmed.isEmpty() ? null : trimmed;
    }

    private static ExamFeedbackMode toDomainFeedbackMode(dev.crucible.learning.api.generated.model.ExamFeedbackMode mode) {
        if (mode == null) {
            throw ProblemException.validationFailed("Chế độ phản hồi khi kiểm tra không được để trống");
        }
        return ExamFeedbackMode.valueOf(mode.getValue());
    }

    private static Profile toRuntimeProfile(String profile) {
        return "medium".equalsIgnoreCase(profile) ? Profile.MEDIUM : Profile.SMALL;
    }

    private static boolean isEmptyUpdate(UpdateExamRequest req) {
        return req.getTitle() == null
                && req.getDescription() == null
                && req.getStartTime() == null
                && req.getEndTime() == null
                && req.getEntryDeadline() == null
                && req.getFeedbackMode() == null
                && req.getHintsEnabled() == null
                && req.getRegradeWindowDays() == null;
    }

    private static ParsedM1Error parseM1Error(String body) {
        if (body == null || body.isBlank()) {
            return new ParsedM1Error(null, null, null, null, null);
        }
        try {
            JsonNode root = JSON_MAPPER.readTree(body);
            if (root == null || !root.isObject()) {
                return new ParsedM1Error(null, null, null, null, null);
            }
            String code = root.hasNonNull("code") ? root.get("code").asString() : null;
            String detail = root.hasNonNull("detail") ? root.get("detail").asString() : null;
            String capProfile = null;
            Integer reqSlots = null;
            Integer availSlots = null;
            if (root.hasNonNull("capacity") && root.get("capacity").isObject()) {
                JsonNode cap = root.get("capacity");
                if (cap.hasNonNull("profile")) capProfile = cap.get("profile").asString();
                if (cap.hasNonNull("requiredSlots")) reqSlots = cap.get("requiredSlots").asInt();
                if (cap.hasNonNull("availableSlots")) availSlots = cap.get("availableSlots").asInt();
            }
            return new ParsedM1Error(code, detail, capProfile, reqSlots, availSlots);
        } catch (Exception ignored) {
            return new ParsedM1Error(null, null, null, null, null);
        }
    }

    private record ResolvedLabSpec(UUID labId, UUID versionId, String profile, String image, List<String> capabilities) {
    }

    private record ParsedM1Error(String code, String detail, String capacityProfile, Integer requiredSlots, Integer availableSlots) {
    }
}
