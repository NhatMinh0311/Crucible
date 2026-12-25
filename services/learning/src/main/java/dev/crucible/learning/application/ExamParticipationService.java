package dev.crucible.learning.application;

import dev.crucible.learning.api.ProblemException;
import dev.crucible.learning.api.generated.model.*;
import dev.crucible.learning.domain.*;
import dev.crucible.learning.domain.ClassRole;
import dev.crucible.learning.domain.ExamStatus;
import dev.crucible.learning.domain.ExamTimeAdjustmentStatus;
import dev.crucible.learning.domain.ExamTimeAdjustmentType;
import dev.crucible.learning.infrastructure.content.generated.AttemptsApi;
import dev.crucible.learning.infrastructure.content.generated.model.Attempt;
import dev.crucible.learning.infrastructure.content.generated.model.AttemptContext;
import dev.crucible.learning.infrastructure.content.generated.model.AttemptCreate;
import dev.crucible.learning.infrastructure.persistence.*;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.*;
import java.util.stream.Collectors;

/**
 * Nghiệp vụ phòng chờ thi, vào thi đồng loạt, nộp bài sớm, cộng giờ thủ công và duyệt đề xuất cộng giờ
 * (L04, L06, L16, BR-M3.08, BR-M3.12, BR-M3.13, BR-M3.17, BR-M3.25).
 */
@Service
public class ExamParticipationService {

    private static final Logger log = LoggerFactory.getLogger(ExamParticipationService.class);
    private static final String EXAM_NOT_FOUND_MESSAGE = "Không tìm thấy kỳ thi";
    private static final String ADJUSTMENT_NOT_FOUND_MESSAGE = "Không tìm thấy yêu cầu cộng giờ thi";
    private static final int MAX_REASON_LENGTH = 1000;
    private static final JsonMapper JSON_MAPPER = JsonMapper.builder().build();
    private static final Set<String> FORWARDED_M2_CODES = Set.of(
            "QUOTA_EXHAUSTED",
            "SESSION_LIMIT",
            "LAB_NOT_PUBLISHED",
            "ATTEMPT_STATE_CONFLICT",
            "VARIANT_UNSATISFIABLE",
            "ENVIRONMENT_NOT_ALLOWED",
            "NOT_IMPLEMENTED"
    );

    private final ClassRepository classRepository;
    private final ClassMemberRepository classMemberRepository;
    private final ExamRepository examRepository;
    private final LearningAttemptRepository learningAttemptRepository;
    private final ExamTimeAdjustmentRepository examTimeAdjustmentRepository;
    private final AttemptsApi attemptsApi;
    private final NotificationService notificationService;
    private final String waitingRoomCheckLabIdRaw;

    public ExamParticipationService(ClassRepository classRepository,
                                    ClassMemberRepository classMemberRepository,
                                    ExamRepository examRepository,
                                    LearningAttemptRepository learningAttemptRepository,
                                    ExamTimeAdjustmentRepository examTimeAdjustmentRepository,
                                    AttemptsApi attemptsApi,
                                    NotificationService notificationService,
                                    @Value("${crucible.exams.waiting-room-check-lab-id:}") String waitingRoomCheckLabIdRaw) {
        this.classRepository = classRepository;
        this.classMemberRepository = classMemberRepository;
        this.examRepository = examRepository;
        this.learningAttemptRepository = learningAttemptRepository;
        this.examTimeAdjustmentRepository = examTimeAdjustmentRepository;
        this.attemptsApi = attemptsApi;
        this.notificationService = notificationService;
        this.waitingRoomCheckLabIdRaw = waitingRoomCheckLabIdRaw != null ? waitingRoomCheckLabIdRaw.trim() : "";
    }

    /**
     * Phòng chờ thi: tạo môi trường mẫu ngắn tối đa 5 phút kiểm tra kết nối (BR-M3.25, L16, SCR-13).
     */
    @Transactional
    public ExamConnectionCheckResponse startConnectionCheck(UUID examId, UUID userId, boolean isAdmin) {
        ExamEntity exam = examRepository.findById(examId)
                .orElseThrow(() -> ProblemException.notFound(EXAM_NOT_FOUND_MESSAGE));
        ClassEntity clazz = classRepository.findById(exam.getClassId())
                .orElseThrow(() -> ProblemException.notFound(EXAM_NOT_FOUND_MESSAGE));

        if (isAdmin) {
            throw ProblemException.forbidden("Chỉ sinh viên của lớp mới có thể kiểm tra kết nối tại phòng chờ");
        }
        ClassMemberEntity member = classMemberRepository.findByClazzIdAndUserId(exam.getClassId(), userId)
                .orElseThrow(() -> ProblemException.notFound(EXAM_NOT_FOUND_MESSAGE));
        if (member.getRole() != ClassRole.STUDENT) {
            throw ProblemException.forbidden("Chỉ sinh viên của lớp mới có thể kiểm tra kết nối tại phòng chờ");
        }

        if (exam.getStatus() == ExamStatus.CANCELLED
                || exam.getStatus() == ExamStatus.ENDED
                || exam.getStatus() == ExamStatus.PUBLISHED) {
            throw ProblemException.conflict("EXAM_STATE_CONFLICT", "Kỳ thi không còn mở phòng chờ");
        }

        Instant now = Instant.now();
        Instant opensAt = ExamPolicy.computeWaitingRoomOpensAt(exam.getStartTime(), exam.getWaitingRoomMinutes());
        if (now.isBefore(opensAt) && exam.getStatus() != ExamStatus.WAITING_ROOM) {
            throw ProblemException.conflict("WAITING_ROOM_NOT_OPEN", "Phòng chờ thi chưa mở");
        }
        if (!now.isBefore(exam.getStartTime())) {
            throw ProblemException.conflict("EXAM_ALREADY_STARTED", "Kỳ thi đã bắt đầu, vui lòng vào làm bài thi chính thức");
        }

        UUID checkLabId = parseWaitingRoomCheckLabId();
        Instant fiveMinLater = now.plus(Duration.ofMinutes(5));
        Instant deadline = fiveMinLater.isBefore(exam.getStartTime()) ? fiveMinLater : exam.getStartTime();

        AttemptCreate createReq = new AttemptCreate(
                checkLabId,
                userId,
                new AttemptContext(AttemptContext.TypeEnum.PRACTICE, "lobby:" + exam.getId()),
                clazz.getQuotaAccountRef()
        )
                .deadline(deadline.atOffset(ZoneOffset.UTC))
                .hintsEnabled(false)
                .checkFeedback(AttemptCreate.CheckFeedbackEnum.FULL);

        Attempt created = callCreateAttemptOnM2(createReq);
        if (created.getId() == null) {
            throw new ProblemException(HttpStatus.INTERNAL_SERVER_ERROR, "INTERNAL",
                    "Phản hồi tạo lượt từ dịch vụ nội dung thiếu mã lượt (attemptId)");
        }
        UUID attemptId = created.getId();

        ExamConnectionCheckResponse response = new ExamConnectionCheckResponse(
                attemptId,
                exam.getId(),
                checkLabId,
                deadline.atOffset(ZoneOffset.UTC)
        );
        response.setSessionId(created.getSessionId());
        return response;
    }

    /**
     * Sinh viên bắt đầu hoặc tiếp tục lượt thi chính thức (BR-M3.08, BR-M3.12, AC-L2.2, AC-L2.7).
     */
    @Transactional
    public ExamAttemptResponse startExamAttempt(UUID examId, UUID userId, boolean isAdmin) {
        ExamEntity exam = examRepository.findById(examId)
                .orElseThrow(() -> ProblemException.notFound(EXAM_NOT_FOUND_MESSAGE));
        ClassEntity clazz = classRepository.findById(exam.getClassId())
                .orElseThrow(() -> ProblemException.notFound(EXAM_NOT_FOUND_MESSAGE));

        if (isAdmin) {
            throw ProblemException.forbidden("Chỉ sinh viên của lớp mới có thể vào thi");
        }
        ClassMemberEntity member = classMemberRepository
                .findByClazzIdAndUserIdForUpdate(exam.getClassId(), userId)
                .orElseThrow(() -> ProblemException.notFound(EXAM_NOT_FOUND_MESSAGE));
        if (member.getRole() != ClassRole.STUDENT) {
            throw ProblemException.forbidden("Chỉ sinh viên của lớp mới có thể vào thi");
        }

        if (exam.getStatus() == ExamStatus.CANCELLED
                || exam.getStatus() == ExamStatus.ENDED
                || exam.getStatus() == ExamStatus.PUBLISHED) {
            throw ProblemException.conflict("EXAM_STATE_CONFLICT", "Kỳ thi đã kết thúc hoặc bị hủy");
        }

        Instant now = Instant.now();
        if (now.isBefore(exam.getStartTime()) && exam.getStatus() != ExamStatus.IN_PROGRESS) {
            throw ProblemException.conflict("EXAM_NOT_STARTED", "Chưa tới giờ mở đề thi");
        }

        Optional<LearningAttemptEntity> existingOpt = learningAttemptRepository
                .findFirstByContextTypeAndContextIdAndUserIdOrderByAttemptNumberDesc(
                        AttemptContextType.EXAM, examId, userId
                );

        if (existingOpt.isPresent()) {
            LearningAttemptEntity existing = existingOpt.get();
            if (existing.getState() == LearningAttemptState.SUBMITTED
                    || existing.getState() == LearningAttemptState.GRADED) {
                throw ProblemException.conflict("EXAM_ALREADY_SUBMITTED", "Bạn đã nộp bài thi và không thể vào lại");
            }
            Instant effDeadline = existing.getEffectiveDeadline() != null
                    ? existing.getEffectiveDeadline()
                    : exam.getEndTime();
            if (!now.isBefore(effDeadline)) {
                throw ProblemException.conflict("EXAM_TIME_EXPIRED", "Đã hết thời gian làm bài thi của bạn");
            }
            // BR-M3.12: sinh viên đã có lượt thi trước entry_deadline vẫn được tiếp tục trong thời gian còn lại
            return toExamAttemptResponse(existing, exam);
        }

        if (now.isAfter(exam.getEntryDeadline())) {
            throw ProblemException.conflict("EXAM_ENTRY_CLOSED", "Đã quá hạn chót vào thi");
        }

        if (exam.getStatus() != ExamStatus.IN_PROGRESS) {
            exam.setStatus(ExamStatus.IN_PROGRESS);
            exam.setUpdatedAt(now);
            examRepository.save(exam);
        }

        Instant sessionUntil = ExamPolicy.computeSessionUntil(
                exam.getEndTime(),
                exam.getAutoCompensationMaxMinutes(),
                exam.getExtraTimeMaxMinutes()
        );
        String contextRef = exam.getReservationRef();

        AttemptCreate createReq = new AttemptCreate(
                exam.getLabId(),
                userId,
                new AttemptContext(AttemptContext.TypeEnum.EXAM, contextRef),
                clazz.getQuotaAccountRef()
        )
                .versionId(exam.getVersionId())
                .reservationRef(exam.getReservationRef())
                .deadline(exam.getEndTime().atOffset(ZoneOffset.UTC))
                .sessionUntil(sessionUntil.atOffset(ZoneOffset.UTC))
                .hintsEnabled(exam.isHintsEnabled())
                .checkFeedback(AttemptCreate.CheckFeedbackEnum.fromValue(exam.getFeedbackMode().name()));

        Attempt created = callCreateAttemptOnM2(createReq);
        if (created.getId() == null) {
            throw new ProblemException(HttpStatus.INTERNAL_SERVER_ERROR, "INTERNAL",
                    "Phản hồi tạo lượt từ dịch vụ nội dung thiếu mã lượt (attemptId)");
        }
        UUID attemptId = created.getId();

        LearningAttemptEntity entity = new LearningAttemptEntity(
                attemptId,
                created.getSessionId(),
                userId,
                exam.getClassId(),
                AttemptContextType.EXAM,
                contextRef,
                exam.getId(),
                exam.getLabId(),
                created.getVersionId() != null ? created.getVersionId() : exam.getVersionId(),
                1
        );
        entity.setEffectiveDeadline(exam.getEndTime());
        if (created.getMaxScore() != null) {
            entity.setMaxScore(created.getMaxScore());
        }
        if (created.getSteps() != null) {
            entity.setStepsTotal(created.getSteps().size());
        }
        Map<String, String> variantValues = resolveVariantValues(created, contextRef, attemptId);
        if (!variantValues.isEmpty()) {
            entity.setVariantValues(variantValues);
        }

        LearningAttemptEntity saved = learningAttemptRepository.saveAndFlush(entity);
        return toExamAttemptResponse(saved, exam);
    }

    /**
     * Sinh viên nộp bài thi sớm sau khi xác nhận hai lần trên giao diện (BR-M3.13, AC-L2.8).
     */
    @Transactional
    public ExamAttemptResponse submitExamAttempt(UUID examId, UUID userId, boolean isAdmin) {
        ExamEntity exam = examRepository.findById(examId)
                .orElseThrow(() -> ProblemException.notFound(EXAM_NOT_FOUND_MESSAGE));

        if (isAdmin) {
            throw ProblemException.forbidden("Chỉ sinh viên dự thi mới có thể nộp bài");
        }
        ClassMemberEntity member = classMemberRepository.findByClazzIdAndUserId(exam.getClassId(), userId)
                .orElseThrow(() -> ProblemException.notFound(EXAM_NOT_FOUND_MESSAGE));
        if (member.getRole() != ClassRole.STUDENT) {
            throw ProblemException.forbidden("Chỉ sinh viên dự thi mới có thể nộp bài");
        }

        LearningAttemptEntity attempt = learningAttemptRepository
                .findFirstByContextTypeAndContextIdAndUserIdOrderByAttemptNumberDesc(
                        AttemptContextType.EXAM, examId, userId
                )
                .orElseThrow(() -> ProblemException.conflict("ATTEMPT_STATE_CONFLICT", "Bạn chưa có lượt làm bài thi để nộp"));

        if (attempt.getState() == LearningAttemptState.SUBMITTED
                || attempt.getState() == LearningAttemptState.GRADED) {
            throw ProblemException.conflict("EXAM_ALREADY_SUBMITTED", "Bài thi của bạn đã được nộp trước đó");
        }

        Instant now = Instant.now();
        // BR-M3.13 & BR-M3.17: hết hiệu lực toàn bộ đề xuất cộng giờ PENDING của sinh viên
        examTimeAdjustmentRepository.expirePendingByExamIdAndUserId(examId, userId, now);

        callSubmitAttemptOnM2(attempt.getAttemptId());

        attempt.setState(LearningAttemptState.SUBMITTED);
        attempt.setSubmittedAt(now);
        attempt.setLostAt(null);
        LearningAttemptEntity saved = learningAttemptRepository.saveAndFlush(attempt);
        return toExamAttemptResponse(saved, exam);
    }

    @Transactional(readOnly = true)
    public List<ExamTimeAdjustmentItem> listExamTimeAdjustments(UUID examId, UUID requestingUserId, boolean isAdmin) {
        ExamEntity exam = examRepository.findById(examId)
                .orElseThrow(() -> ProblemException.notFound(EXAM_NOT_FOUND_MESSAGE));

        boolean isStaff = isAdmin;
        if (!isAdmin) {
            ClassMemberEntity member = classMemberRepository.findByClazzIdAndUserId(exam.getClassId(), requestingUserId)
                    .orElseThrow(() -> ProblemException.notFound(EXAM_NOT_FOUND_MESSAGE));
            isStaff = member.getRole() == ClassRole.INSTRUCTOR || member.getRole() == ClassRole.TEACHING_ASSISTANT;
        }

        List<ExamTimeAdjustmentEntity> entities = isStaff
                ? examTimeAdjustmentRepository.findByExamIdOrderByCreatedAtDesc(examId)
                : examTimeAdjustmentRepository.findByExamIdAndUserIdOrderByCreatedAtDesc(examId, requestingUserId);

        Map<UUID, ClassMemberEntity> membersByUser = classMemberRepository
                .findByClazzIdAndRole(exam.getClassId(), ClassRole.STUDENT).stream()
                .filter(m -> m.getUserId() != null)
                .collect(Collectors.toMap(ClassMemberEntity::getUserId, m -> m, (a, b) -> a));

        return entities.stream()
                .map(e -> toTimeAdjustmentItem(e, membersByUser.get(e.getUserId())))
                .toList();
    }

    /**
     * Giảng viên cộng giờ trực tiếp hoặc trợ giảng gửi đề xuất cộng giờ (BR-M3.17, AC-L2.12).
     */
    @Transactional
    public ExamTimeAdjustmentItem createExamTimeAdjustment(UUID examId,
                                                           CreateExamTimeAdjustmentRequest request,
                                                           UUID requestingUserId,
                                                           boolean isAdmin) {
        ExamEntity exam = examRepository.findById(examId)
                .orElseThrow(() -> ProblemException.notFound(EXAM_NOT_FOUND_MESSAGE));
        ClassEntity clazz = classRepository.findById(exam.getClassId())
                .orElseThrow(() -> ProblemException.notFound(EXAM_NOT_FOUND_MESSAGE));

        boolean isInstructor = isAdmin;
        if (!isAdmin) {
            ClassMemberEntity caller = classMemberRepository.findByClazzIdAndUserId(exam.getClassId(), requestingUserId)
                    .orElseThrow(() -> ProblemException.notFound(EXAM_NOT_FOUND_MESSAGE));
            if (caller.getRole() == ClassRole.INSTRUCTOR) {
                isInstructor = true;
            } else if (caller.getRole() != ClassRole.TEACHING_ASSISTANT) {
                throw ProblemException.forbidden("Chỉ giảng viên phụ trách hoặc trợ giảng mới có quyền cộng hoặc đề xuất cộng giờ thi");
            }
        }

        if (exam.getStatus() != ExamStatus.IN_PROGRESS) {
            throw ProblemException.conflict("EXAM_STATE_CONFLICT", "Chỉ có thể cộng giờ trong khi kỳ thi đang diễn ra");
        }
        if (request == null || request.getUserId() == null || request.getMinutes() == null) {
            throw ProblemException.validationFailed("Thiếu sinh viên hoặc số phút cộng thêm");
        }
        int minutes = request.getMinutes();
        if (minutes < 1 || minutes > 120) {
            throw ProblemException.validationFailed("Số phút cộng phải nằm trong khoảng 1 đến 120");
        }
        String reason = request.getReason() != null ? request.getReason().trim() : "";
        if (reason.isEmpty()) {
            throw ProblemException.validationFailed("Lý do cộng giờ là bắt buộc");
        }
        if (reason.length() > MAX_REASON_LENGTH) {
            throw ProblemException.validationFailed("Lý do cộng giờ vượt quá 1000 ký tự");
        }

        ClassMemberEntity student = classMemberRepository
                .findByClazzIdAndUserId(exam.getClassId(), request.getUserId())
                .orElseThrow(() -> ProblemException.validationFailed("Sinh viên không thuộc lớp học này"));
        if (student.getRole() != ClassRole.STUDENT) {
            throw ProblemException.validationFailed("Chỉ có thể cộng giờ cho sinh viên của lớp");
        }

        LearningAttemptEntity attempt = learningAttemptRepository
                .findFirstByContextTypeAndContextIdAndUserIdOrderByAttemptNumberDesc(
                        AttemptContextType.EXAM, examId, request.getUserId()
                )
                .orElseThrow(() -> ProblemException.conflict("ATTEMPT_STATE_CONFLICT", "Sinh viên chưa vào làm bài thi"));
        if (attempt.getState() == LearningAttemptState.SUBMITTED
                || attempt.getState() == LearningAttemptState.GRADED) {
            throw ProblemException.conflict("EXAM_ALREADY_SUBMITTED", "Không thể cộng giờ cho sinh viên đã nộp bài");
        }

        Instant now = Instant.now();
        ExamTimeAdjustmentEntity entity = new ExamTimeAdjustmentEntity();
        entity.setExamId(examId);
        entity.setUserId(request.getUserId());
        entity.setAdjustmentType(ExamTimeAdjustmentType.INSTRUCTOR_EXTRA);
        entity.setMinutes(minutes);
        entity.setDurationSeconds(minutes * 60);
        entity.setReason(reason);
        entity.setCreatedAt(now);

        if (isInstructor) {
            int usedMinutes = examTimeAdjustmentRepository.sumMinutesByExamAndUserAndTypeAndStatus(
                    examId, request.getUserId(), ExamTimeAdjustmentType.INSTRUCTOR_EXTRA, ExamTimeAdjustmentStatus.APPROVED
            );
            if (usedMinutes + minutes > exam.getExtraTimeMaxMinutes()) {
                throw ProblemException.conflict(
                        "EXTRA_TIME_LIMIT",
                        "Tổng thời gian cộng thêm (" + (usedMinutes + minutes) + " phút) vượt trần tối đa của kỳ thi ("
                                + exam.getExtraTimeMaxMinutes() + " phút)"
                );
            }
            entity.setStatus(ExamTimeAdjustmentStatus.APPROVED);
            entity.setApprovedBy(requestingUserId);
            entity.setDecidedAt(now);
            ExamTimeAdjustmentEntity saved = examTimeAdjustmentRepository.saveAndFlush(entity);

            applyExtraTimeToAttempt(exam, attempt, minutes);
            notificationService.notifyExamExtraTimeGranted(exam, student, minutes, reason);
            return toTimeAdjustmentItem(saved, student);
        } else {
            entity.setStatus(ExamTimeAdjustmentStatus.PENDING);
            entity.setProposedBy(requestingUserId);
            ExamTimeAdjustmentEntity saved = examTimeAdjustmentRepository.saveAndFlush(entity);

            notificationService.notifyExtraTimeProposed(clazz, exam, student, minutes, reason);
            return toTimeAdjustmentItem(saved, student);
        }
    }

    /**
     * Giảng viên phụ trách duyệt hoặc từ chối đề xuất cộng giờ của trợ giảng (BR-M3.17, AC-L2.12).
     */
    @Transactional
    public ExamTimeAdjustmentItem decideExamTimeAdjustment(UUID adjustmentId,
                                                           DecideExamTimeAdjustmentRequest request,
                                                           UUID requestingUserId,
                                                           boolean isAdmin) {
        ExamTimeAdjustmentEntity adj = examTimeAdjustmentRepository.findById(adjustmentId)
                .orElseThrow(() -> ProblemException.notFound(ADJUSTMENT_NOT_FOUND_MESSAGE));
        ExamEntity exam = examRepository.findById(adj.getExamId())
                .orElseThrow(() -> ProblemException.notFound(ADJUSTMENT_NOT_FOUND_MESSAGE));

        if (!isAdmin) {
            ClassMemberEntity caller = classMemberRepository.findByClazzIdAndUserId(exam.getClassId(), requestingUserId)
                    .orElseThrow(() -> ProblemException.notFound(ADJUSTMENT_NOT_FOUND_MESSAGE));
            if (caller.getRole() != ClassRole.INSTRUCTOR) {
                throw ProblemException.forbidden("Chỉ giảng viên phụ trách của lớp mới có quyền duyệt đề xuất cộng giờ");
            }
        }

        if (request == null || request.getApprove() == null) {
            throw ProblemException.validationFailed("Thiếu quyết định duyệt (approve)");
        }
        if (adj.getStatus() != ExamTimeAdjustmentStatus.PENDING) {
            throw ProblemException.conflict("ADJUSTMENT_NOT_PENDING", "Đề xuất cộng giờ đã được xử lý hoặc hết hiệu lực");
        }

        ClassMemberEntity student = classMemberRepository
                .findByClazzIdAndUserId(exam.getClassId(), adj.getUserId())
                .orElse(null);

        Instant now = Instant.now();
        if (!Boolean.TRUE.equals(request.getApprove())) {
            adj.setStatus(ExamTimeAdjustmentStatus.REJECTED);
            adj.setApprovedBy(requestingUserId);
            adj.setDecidedAt(now);
            ExamTimeAdjustmentEntity saved = examTimeAdjustmentRepository.saveAndFlush(adj);
            return toTimeAdjustmentItem(saved, student);
        }

        LearningAttemptEntity attempt = learningAttemptRepository
                .findFirstByContextTypeAndContextIdAndUserIdOrderByAttemptNumberDesc(
                        AttemptContextType.EXAM, exam.getId(), adj.getUserId()
                )
                .orElse(null);

        if (attempt == null
                || attempt.getState() == LearningAttemptState.SUBMITTED
                || attempt.getState() == LearningAttemptState.GRADED) {
            adj.setStatus(ExamTimeAdjustmentStatus.EXPIRED);
            adj.setDecidedAt(now);
            examTimeAdjustmentRepository.saveAndFlush(adj);
            throw ProblemException.conflict("EXAM_ALREADY_SUBMITTED", "Sinh viên đã nộp bài, đề xuất cộng giờ đã hết hiệu lực");
        }

        int usedMinutes = examTimeAdjustmentRepository.sumMinutesByExamAndUserAndTypeAndStatus(
                exam.getId(), adj.getUserId(), ExamTimeAdjustmentType.INSTRUCTOR_EXTRA, ExamTimeAdjustmentStatus.APPROVED
        );
        if (usedMinutes + adj.getMinutes() > exam.getExtraTimeMaxMinutes()) {
            throw ProblemException.conflict(
                    "EXTRA_TIME_LIMIT",
                    "Tổng thời gian cộng thêm (" + (usedMinutes + adj.getMinutes()) + " phút) vượt trần tối đa của kỳ thi ("
                            + exam.getExtraTimeMaxMinutes() + " phút)"
            );
        }

        adj.setStatus(ExamTimeAdjustmentStatus.APPROVED);
        adj.setApprovedBy(requestingUserId);
        adj.setDecidedAt(now);
        ExamTimeAdjustmentEntity saved = examTimeAdjustmentRepository.saveAndFlush(adj);

        applyExtraTimeToAttempt(exam, attempt, adj.getMinutes());
        if (student != null) {
            notificationService.notifyExamExtraTimeGranted(exam, student, adj.getMinutes(), adj.getReason());
        }
        return toTimeAdjustmentItem(saved, student);
    }

    private void applyExtraTimeToAttempt(ExamEntity exam, LearningAttemptEntity attempt, int addedMinutes) {
        int nextExtra = attempt.getExtraTimeMinutes() + addedMinutes;
        Instant baseDeadline = attempt.getEffectiveDeadline() != null
                ? attempt.getEffectiveDeadline()
                : exam.getEndTime();
        attempt.setExtraTimeMinutes(nextExtra);
        attempt.setEffectiveDeadline(baseDeadline.plus(Duration.ofMinutes(addedMinutes)));
        learningAttemptRepository.saveAndFlush(attempt);
    }

    private Map<String, String> resolveVariantValues(Attempt created, String contextRef, UUID attemptId) {
        if (created.getVariant() != null && !created.getVariant().isEmpty()) {
            return created.getVariant();
        }
        try {
            ResponseEntity<List<Attempt>> resp = attemptsApi.listAttemptsByContext(contextRef, "variant");
            if (resp != null && resp.getBody() != null) {
                for (Attempt item : resp.getBody()) {
                    if (attemptId.equals(item.getId()) && item.getVariant() != null && !item.getVariant().isEmpty()) {
                        return item.getVariant();
                    }
                }
            }
        } catch (Exception ex) {
            log.debug("Could not fetch variant values for attempt {}: {}", attemptId, ex.getMessage());
        }
        return Map.of();
    }

    private UUID parseWaitingRoomCheckLabId() {
        if (waitingRoomCheckLabIdRaw.isBlank()) {
            throw new ProblemException(
                    HttpStatus.SERVICE_UNAVAILABLE,
                    "WAITING_ROOM_CHECK_NOT_CONFIGURED",
                    "Chưa cấu hình bài lab hệ thống kiểm tra kết nối phòng chờ (WAITING_ROOM_CHECK_LAB_ID)"
            );
        }
        try {
            return UUID.fromString(waitingRoomCheckLabIdRaw);
        } catch (IllegalArgumentException ex) {
            throw new ProblemException(
                    HttpStatus.SERVICE_UNAVAILABLE,
                    "WAITING_ROOM_CHECK_NOT_CONFIGURED",
                    "Giá trị WAITING_ROOM_CHECK_LAB_ID không phải UUID hợp lệ"
            );
        }
    }

    private Attempt callCreateAttemptOnM2(AttemptCreate request) {
        try {
            ResponseEntity<Attempt> resp = attemptsApi.createAttempt(UUID.randomUUID(), request);
            if (resp == null || resp.getBody() == null) {
                throw new ProblemException(HttpStatus.INTERNAL_SERVER_ERROR, "INTERNAL", "Phản hồi rỗng từ content-service");
            }
            return resp.getBody();
        } catch (RestClientResponseException ex) {
            throw translateM2Exception(ex, "Lỗi nội bộ khi tạo lượt thi bên M2");
        } catch (RestClientException ex) {
            log.error("Failed to connect to content-service for createAttempt: {}", ex.getMessage(), ex);
            throw new ProblemException(HttpStatus.INTERNAL_SERVER_ERROR, "INTERNAL", "Không thể kết nối tới content-service");
        }
    }

    private void callSubmitAttemptOnM2(UUID attemptId) {
        try {
            attemptsApi.submitAttempt(attemptId);
        } catch (RestClientResponseException ex) {
            if (ex.getStatusCode().value() == 409) {
                log.info("Attempt {} already submitted/grading on content-service", attemptId);
                return;
            }
            throw translateM2Exception(ex, "Lỗi nội bộ khi nộp bài sang M2");
        } catch (RestClientException ex) {
            log.error("Failed to connect to content-service for submitAttempt {}: {}", attemptId, ex.getMessage(), ex);
            throw new ProblemException(HttpStatus.INTERNAL_SERVER_ERROR, "INTERNAL", "Không thể kết nối tới content-service để nộp bài");
        }
    }

    private ProblemException translateM2Exception(RestClientResponseException ex, String fallbackDetail) {
        int statusCode = ex.getStatusCode().value();
        HttpStatus status = HttpStatus.resolve(statusCode);
        if (status == null) {
            status = HttpStatus.INTERNAL_SERVER_ERROR;
        }
        String code = null;
        String detail = null;
        String body = ex.getResponseBodyAsString();
        if (body != null && !body.isBlank()) {
            try {
                JsonNode root = JSON_MAPPER.readTree(body);
                if (root != null && root.isObject()) {
                    if (root.hasNonNull("code")) code = root.get("code").asString();
                    if (root.hasNonNull("detail")) detail = root.get("detail").asString();
                }
            } catch (Exception ignored) {
                // Bỏ qua phản hồi không phải JSON
            }
        }
        if (code == null || code.isBlank()) {
            code = switch (status) {
                case PAYMENT_REQUIRED -> "QUOTA_EXHAUSTED";
                case CONFLICT -> "SESSION_LIMIT";
                case NOT_IMPLEMENTED -> "NOT_IMPLEMENTED";
                default -> null;
            };
        }
        if (code != null && FORWARDED_M2_CODES.contains(code)) {
            return new ProblemException(status, code, detail != null && !detail.isBlank() ? detail : fallbackDetail);
        }
        log.error("Content service call failed status={} code={}", statusCode, code, ex);
        return new ProblemException(HttpStatus.INTERNAL_SERVER_ERROR, "INTERNAL", fallbackDetail);
    }

    private ExamAttemptResponse toExamAttemptResponse(LearningAttemptEntity entity, ExamEntity exam) {
        Instant effDeadline = entity.getEffectiveDeadline() != null
                ? entity.getEffectiveDeadline()
                : exam.getEndTime();
        ExamAttemptResponse resp = new ExamAttemptResponse(
                entity.getAttemptId(),
                exam.getId(),
                exam.getClassId(),
                entity.getLabId(),
                entity.getVersionId() != null ? entity.getVersionId() : exam.getVersionId(),
                ExamAttemptResponse.StateEnum.fromValue(entity.getState().name()),
                entity.getStartedAt().atOffset(ZoneOffset.UTC),
                effDeadline.atOffset(ZoneOffset.UTC),
                entity.getAutoCompensatedSeconds(),
                entity.getExtraTimeMinutes()
        );
        resp.setSessionId(entity.getSessionId());
        if (entity.getSubmittedAt() != null) {
            resp.setSubmittedAt(entity.getSubmittedAt().atOffset(ZoneOffset.UTC));
        }
        return resp;
    }

    private ExamTimeAdjustmentItem toTimeAdjustmentItem(ExamTimeAdjustmentEntity entity, ClassMemberEntity student) {
        ExamTimeAdjustmentItem item = new ExamTimeAdjustmentItem(
                entity.getId(),
                entity.getExamId(),
                entity.getUserId(),
                dev.crucible.learning.api.generated.model.ExamTimeAdjustmentType.fromValue(entity.getAdjustmentType().name()),
                dev.crucible.learning.api.generated.model.ExamTimeAdjustmentStatus.fromValue(entity.getStatus().name()),
                entity.getMinutes(),
                entity.getDurationSeconds(),
                entity.getReason(),
                entity.getCreatedAt().atOffset(ZoneOffset.UTC)
        );
        if (student != null) {
            item.setStudentName(student.getFullName());
            item.setStudentIdNumber(student.getStudentIdNumber());
        }
        item.setProposedBy(entity.getProposedBy());
        item.setApprovedBy(entity.getApprovedBy());
        if (entity.getDecidedAt() != null) {
            item.setDecidedAt(entity.getDecidedAt().atOffset(ZoneOffset.UTC));
        }
        return item;
    }
}
