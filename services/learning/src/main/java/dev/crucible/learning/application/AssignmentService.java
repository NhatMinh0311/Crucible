package dev.crucible.learning.application;

import dev.crucible.learning.api.ProblemException;
import dev.crucible.learning.api.generated.model.*;
import dev.crucible.learning.domain.*;
import dev.crucible.learning.domain.ClassRole;
import dev.crucible.learning.domain.LatePolicy;
import dev.crucible.learning.infrastructure.content.generated.AttemptsApi;
import dev.crucible.learning.infrastructure.content.generated.LabsApi;
import dev.crucible.learning.infrastructure.content.generated.model.Attempt;
import dev.crucible.learning.infrastructure.content.generated.model.AttemptContext;
import dev.crucible.learning.infrastructure.content.generated.model.AttemptCreate;
import dev.crucible.learning.infrastructure.content.generated.model.LabSummary;
import dev.crucible.learning.infrastructure.persistence.*;
import dev.crucible.learning.infrastructure.runtime.generated.CapacityApi;
import dev.crucible.learning.infrastructure.runtime.generated.model.GetCapacity200Response;
import dev.crucible.learning.infrastructure.runtime.generated.model.Profile;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.*;
import java.util.stream.Collectors;

/**
 * Nghiệp vụ quản lý bài tập có thời hạn, chính sách nộp muộn, gia hạn riêng, cảnh báo tải cao điểm
 * và bắt đầu lượt làm bài tập (L03, AC-L1.2..AC-L1.4, AC-L1.6, BR-M3.02..BR-M3.04, BR-M3.06).
 */
@Service
public class AssignmentService {

    private static final Logger log = LoggerFactory.getLogger(AssignmentService.class);
    private static final String CLASS_NOT_FOUND_MESSAGE = "Không tìm thấy lớp học";
    private static final String ASSIGNMENT_NOT_FOUND_MESSAGE = "Không tìm thấy bài tập";
    private static final int MAX_TITLE_LENGTH = 255;
    private static final int MAX_DESCRIPTION_LENGTH = 2000;
    private static final int MAX_REASON_LENGTH = 1000;
    private static final int MAX_ATTEMPTS_LIMIT = 50;
    private static final int MAX_LATE_DAYS_LIMIT = 30;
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
    private final AssignmentRepository assignmentRepository;
    private final AssignmentExtensionRepository assignmentExtensionRepository;
    private final LearningAttemptRepository learningAttemptRepository;
    private final PublishedLabRepository publishedLabRepository;
    private final CapacityApi capacityApi;
    private final AttemptsApi attemptsApi;
    private final LabsApi labsApi;
    private final TransactionTemplate transactionTemplate;
    private final NotificationService notificationService;
    private final int peakWindowHours;
    private final double peakStudentRatio;

    @Autowired
    public AssignmentService(ClassRepository classRepository,
                             ClassMemberRepository classMemberRepository,
                             AssignmentRepository assignmentRepository,
                             AssignmentExtensionRepository assignmentExtensionRepository,
                             LearningAttemptRepository learningAttemptRepository,
                             PublishedLabRepository publishedLabRepository,
                             CapacityApi capacityApi,
                             AttemptsApi attemptsApi,
                             LabsApi labsApi,
                             TransactionTemplate transactionTemplate,
                             NotificationService notificationService,
                             @Value("${crucible.assignments.peak-window-hours:3}") int peakWindowHours,
                             @Value("${crucible.assignments.peak-student-ratio:0.5}") double peakStudentRatio) {
        this.classRepository = classRepository;
        this.classMemberRepository = classMemberRepository;
        this.assignmentRepository = assignmentRepository;
        this.assignmentExtensionRepository = assignmentExtensionRepository;
        this.learningAttemptRepository = learningAttemptRepository;
        this.publishedLabRepository = publishedLabRepository;
        this.capacityApi = capacityApi;
        this.attemptsApi = attemptsApi;
        this.labsApi = labsApi;
        this.transactionTemplate = transactionTemplate;
        this.notificationService = notificationService;
        this.peakWindowHours = peakWindowHours > 0 ? peakWindowHours : 3;
        this.peakStudentRatio = peakStudentRatio > 0 ? peakStudentRatio : 0.5;
    }

    public AssignmentService(ClassRepository classRepository,
                             ClassMemberRepository classMemberRepository,
                             AssignmentRepository assignmentRepository,
                             AssignmentExtensionRepository assignmentExtensionRepository,
                             LearningAttemptRepository learningAttemptRepository,
                             PublishedLabRepository publishedLabRepository,
                             CapacityApi capacityApi,
                             AttemptsApi attemptsApi,
                             LabsApi labsApi,
                             int peakWindowHours,
                             double peakStudentRatio) {
        this(classRepository, classMemberRepository, assignmentRepository, assignmentExtensionRepository,
                learningAttemptRepository, publishedLabRepository, capacityApi, attemptsApi, labsApi,
                null, null, peakWindowHours, peakStudentRatio);
    }

    public AssignmentService(ClassRepository classRepository,
                             ClassMemberRepository classMemberRepository,
                             AssignmentRepository assignmentRepository,
                             AssignmentExtensionRepository assignmentExtensionRepository,
                             LearningAttemptRepository learningAttemptRepository,
                             PublishedLabRepository publishedLabRepository,
                             CapacityApi capacityApi,
                             AttemptsApi attemptsApi,
                             LabsApi labsApi,
                             NotificationService notificationService,
                             int peakWindowHours,
                             double peakStudentRatio) {
        this(classRepository, classMemberRepository, assignmentRepository, assignmentExtensionRepository,
                learningAttemptRepository, publishedLabRepository, capacityApi, attemptsApi, labsApi,
                null, notificationService, peakWindowHours, peakStudentRatio);
    }

    @Transactional(readOnly = true)
    public List<AssignmentItem> listClassAssignments(UUID classId, UUID requestingUserId, boolean isAdmin) {
        classRepository.findById(classId)
                .orElseThrow(() -> ProblemException.notFound(CLASS_NOT_FOUND_MESSAGE));

        boolean isStaff = isAdmin;
        if (!isAdmin) {
            ClassMemberEntity member = classMemberRepository.findByClazzIdAndUserId(classId, requestingUserId)
                    .orElseThrow(() -> ProblemException.notFound(CLASS_NOT_FOUND_MESSAGE));
            isStaff = member.getRole() == ClassRole.INSTRUCTOR || member.getRole() == ClassRole.TEACHING_ASSISTANT;
        }

        List<AssignmentEntity> assignments = assignmentRepository.findByClassIdOrderByDueAtAscCreatedAtAsc(classId);
        if (assignments.isEmpty()) {
            return List.of();
        }

        return buildAssignmentItems(classId, assignments, requestingUserId, isStaff);
    }

    /**
     * Giao bài tập mới kèm ước tính tải cao điểm 3 giờ trước hạn nộp (BR-M3.06, AC-L1.6).
     * Các lời gọi HTTP sang M2 (getLabSummary) và M1 (getCapacity) được thực hiện NGOÀI giao dịch ghi CSDL.
     */
    public AssignmentMutationResponse createClassAssignment(UUID classId,
                                                            CreateAssignmentRequest request,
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
        if (request.getDueAt() == null) {
            throw ProblemException.validationFailed("Hạn nộp bài tập không được để trống");
        }
        Instant dueAt = request.getDueAt().toInstant();
        if (!dueAt.isAfter(Instant.now())) {
            throw ProblemException.validationFailed("Hạn nộp bài tập phải nằm trong tương lai");
        }

        int maxAttempts = validateMaxAttempts(request.getMaxAttempts());
        LatePolicy latePolicy = toDomainLatePolicy(request.getLatePolicy());
        NormalizedLateSettings lateSettings = validateAndNormalizeLateSettings(
                latePolicy, request.getLatePenaltyPerDay(), request.getMaxLateDays()
        );

        // Xác minh bài lab tồn tại trên published_labs hoặc M2 NGOÀI giao dịch ghi
        ResolvedLab resolvedLab = resolveAndVerifyPublishedLab(request.getLabId());
        AssignmentCapacityWarning warning = evaluatePeakCapacity(clazz, null, dueAt, resolvedLab.profile());
        boolean hasWarning = Boolean.TRUE.equals(warning.getExceedsClusterCapacity())
                || Boolean.TRUE.equals(warning.getExceedsClassLimit());

        if (hasWarning && !Boolean.TRUE.equals(request.getConfirmCapacityWarning())) {
            AssignmentMutationResponse pending = new AssignmentMutationResponse(false);
            pending.setCapacityWarning(warning);
            return pending;
        }

        return executeInTransaction(() -> {
            if (resolvedLab.newlyFetched() != null) {
                publishedLabRepository.save(resolvedLab.newlyFetched());
            }
            AssignmentEntity entity = new AssignmentEntity(
                    classId,
                    request.getLabId(),
                    request.getVersionId(),
                    title,
                    description,
                    dueAt,
                    maxAttempts,
                    latePolicy,
                    lateSettings.penaltyPerDay(),
                    lateSettings.maxLateDays()
            );
            AssignmentEntity saved = assignmentRepository.saveAndFlush(entity);
            if (notificationService != null) {
                notificationService.notifyAssignmentCreated(clazz, saved);
            }

            AssignmentItem item = buildAssignmentItems(classId, List.of(saved), requestingUserId, true).getFirst();
            AssignmentMutationResponse resp = new AssignmentMutationResponse(true);
            resp.setAssignment(item);
            if (hasWarning) {
                resp.setCapacityWarning(warning);
            }
            return resp;
        });
    }

    /**
     * Sửa bài tập hoặc đổi hạn nộp (kèm kiểm tra lại cảnh báo tải cao điểm theo BR-M3.06, AC-L1.6).
     * Lời gọi HTTP sang M1/M2 (khi đổi hạn nộp) được thực hiện NGOÀI giao dịch ghi CSDL.
     */
    public AssignmentMutationResponse updateAssignment(UUID assignmentId,
                                                       UpdateAssignmentRequest request,
                                                       UUID requestingUserId,
                                                       boolean isAdmin) {
        AssignmentEntity initial = assignmentRepository.findById(assignmentId)
                .orElseThrow(() -> ProblemException.notFound(ASSIGNMENT_NOT_FOUND_MESSAGE));

        ClassEntity clazz = classRepository.findById(initial.getClassId())
                .orElseThrow(() -> ProblemException.notFound(ASSIGNMENT_NOT_FOUND_MESSAGE));

        requireClassInstructor(initial.getClassId(), requestingUserId, isAdmin, ASSIGNMENT_NOT_FOUND_MESSAGE);

        if (request == null || isEmptyUpdate(request)) {
            throw ProblemException.validationFailed("Cần cung cấp ít nhất một trường để cập nhật bài tập");
        }

        String nextTitle = request.getTitle() != null ? normalizeRequiredTitle(request.getTitle()) : initial.getTitle();
        String nextDescription = request.getDescription() != null
                ? normalizeDescription(request.getDescription())
                : initial.getDescription();
        Instant nextDueAt = request.getDueAt() != null ? request.getDueAt().toInstant() : initial.getDueAt();
        boolean dueAtChanged = request.getDueAt() != null && !nextDueAt.equals(initial.getDueAt());
        if (dueAtChanged && !nextDueAt.isAfter(Instant.now())) {
            throw ProblemException.validationFailed("Hạn nộp mới phải nằm trong tương lai");
        }

        int nextMaxAttempts = request.getMaxAttempts() != null
                ? validateMaxAttempts(request.getMaxAttempts())
                : initial.getMaxAttempts();
        LatePolicy nextLatePolicy = request.getLatePolicy() != null
                ? toDomainLatePolicy(request.getLatePolicy())
                : initial.getLatePolicy();
        BigDecimal candidatePenalty = request.getLatePenaltyPerDay() != null
                ? request.getLatePenaltyPerDay()
                : initial.getLatePenaltyPerDay();
        Integer candidateMaxLateDays = request.getMaxLateDays() != null
                ? request.getMaxLateDays()
                : initial.getMaxLateDays();
        NormalizedLateSettings lateSettings = validateAndNormalizeLateSettings(
                nextLatePolicy, candidatePenalty, candidateMaxLateDays
        );

        AssignmentCapacityWarning warning = null;
        boolean hasWarning = false;
        PublishedLabEntity newlyFetchedLab = null;
        if (dueAtChanged) {
            ResolvedLab resolvedLab = resolveExistingLabProfile(initial.getLabId());
            newlyFetchedLab = resolvedLab.newlyFetched();
            warning = evaluatePeakCapacity(clazz, initial.getId(), nextDueAt, resolvedLab.profile());
            hasWarning = Boolean.TRUE.equals(warning.getExceedsClusterCapacity())
                    || Boolean.TRUE.equals(warning.getExceedsClassLimit());
            if (hasWarning && !Boolean.TRUE.equals(request.getConfirmCapacityWarning())) {
                AssignmentMutationResponse pending = new AssignmentMutationResponse(false);
                pending.setCapacityWarning(warning);
                return pending;
            }
        }

        final AssignmentCapacityWarning finalWarning = warning;
        final boolean finalHasWarning = hasWarning;
        final PublishedLabEntity labToPersist = newlyFetchedLab;

        return executeInTransaction(() -> {
            if (labToPersist != null) {
                publishedLabRepository.save(labToPersist);
            }
            AssignmentEntity assignment = assignmentRepository.findById(assignmentId)
                    .orElseThrow(() -> ProblemException.notFound(ASSIGNMENT_NOT_FOUND_MESSAGE));

            boolean deadlinePolicyChanged = dueAtChanged
                    || nextLatePolicy != assignment.getLatePolicy()
                    || lateSettings.maxLateDays() != assignment.getMaxLateDays();

            assignment.setTitle(nextTitle);
            assignment.setDescription(nextDescription);
            assignment.setDueAt(nextDueAt);
            assignment.setMaxAttempts(nextMaxAttempts);
            assignment.setLatePolicy(nextLatePolicy);
            assignment.setLatePenaltyPerDay(lateSettings.penaltyPerDay());
            assignment.setMaxLateDays(lateSettings.maxLateDays());
            assignment.setUpdatedAt(Instant.now());

            AssignmentEntity saved = assignmentRepository.saveAndFlush(assignment);
            if (deadlinePolicyChanged) {
                syncActiveAttemptDeadlinesForAssignment(saved);
            }

            AssignmentItem item = buildAssignmentItems(saved.getClassId(), List.of(saved), requestingUserId, true).getFirst();
            AssignmentMutationResponse resp = new AssignmentMutationResponse(true);
            resp.setAssignment(item);
            if (finalHasWarning) {
                resp.setCapacityWarning(finalWarning);
            }
            return resp;
        });
    }

    /**
     * Cấp hoặc cập nhật gia hạn riêng cho sinh viên của lớp kèm lý do bắt buộc (L03, BR-M3.02).
     */
    @Transactional
    public AssignmentExtensionItem grantAssignmentExtension(UUID assignmentId,
                                                            GrantAssignmentExtensionRequest request,
                                                            UUID requestingUserId,
                                                            boolean isAdmin) {
        AssignmentEntity assignment = assignmentRepository.findById(assignmentId)
                .orElseThrow(() -> ProblemException.notFound(ASSIGNMENT_NOT_FOUND_MESSAGE));

        ClassEntity clazz = classRepository.findById(assignment.getClassId())
                .orElseThrow(() -> ProblemException.notFound(ASSIGNMENT_NOT_FOUND_MESSAGE));

        requireClassInstructor(assignment.getClassId(), requestingUserId, isAdmin, ASSIGNMENT_NOT_FOUND_MESSAGE);

        if (request == null || request.getUserId() == null || request.getExtendedDueAt() == null) {
            throw ProblemException.validationFailed("Thiếu sinh viên hoặc thời hạn gia hạn riêng");
        }
        String reason = request.getReason() != null ? request.getReason().trim() : "";
        if (reason.isEmpty()) {
            throw ProblemException.validationFailed("Lý do gia hạn không được để trống");
        }
        if (reason.length() > MAX_REASON_LENGTH) {
            throw ProblemException.validationFailed("Lý do gia hạn vượt quá 1000 ký tự");
        }
        Instant extendedDueAt = request.getExtendedDueAt().toInstant();
        if (!extendedDueAt.isAfter(assignment.getDueAt())) {
            throw ProblemException.validationFailed("Hạn nộp gia hạn riêng phải sau hạn nộp chung của bài tập");
        }

        ClassMemberEntity targetStudent = classMemberRepository
                .findByClazzIdAndUserId(assignment.getClassId(), request.getUserId())
                .orElseThrow(() -> ProblemException.validationFailed("Sinh viên không thuộc lớp học này hoặc chưa liên kết tài khoản"));
        if (targetStudent.getRole() != ClassRole.STUDENT) {
            throw ProblemException.validationFailed("Chỉ có thể cấp gia hạn riêng cho sinh viên của lớp");
        }

        AssignmentExtensionEntity extension = assignmentExtensionRepository
                .findByAssignmentIdAndUserId(assignmentId, request.getUserId())
                .map(existing -> {
                    existing.setExtendedDueAt(extendedDueAt);
                    existing.setReason(reason);
                    existing.setGrantedBy(requestingUserId);
                    existing.setCreatedAt(Instant.now());
                    return existing;
                })
                .orElseGet(() -> new AssignmentExtensionEntity(
                        assignmentId, request.getUserId(), extendedDueAt, reason, requestingUserId
                ));

        AssignmentExtensionEntity saved = assignmentExtensionRepository.saveAndFlush(extension);

        // Cập nhật effective_deadline cho các lượt đang mở (ACTIVE/LOST) của sinh viên đó
        Instant newFinalCutoff = AssignmentScoringPolicy.computeFinalCutoffAt(
                extendedDueAt, assignment.getLatePolicy(), assignment.getMaxLateDays()
        );
        List<LearningAttemptEntity> openAttempts = learningAttemptRepository
                .findByContextTypeAndContextIdAndUserIdAndStateIn(
                        AttemptContextType.ASSIGNMENT,
                        assignmentId,
                        request.getUserId(),
                        List.of(LearningAttemptState.ACTIVE, LearningAttemptState.LOST)
                );
        for (LearningAttemptEntity open : openAttempts) {
            open.setEffectiveDeadline(newFinalCutoff);
            learningAttemptRepository.save(open);
        }

        if (notificationService != null) {
            notificationService.notifyAssignmentExtensionGranted(clazz, assignment, targetStudent, saved);
        }

        return toExtensionItem(saved, targetStudent);
    }

    /**
     * Sinh viên bắt đầu làm bài tập: kiểm tra hạn nộp (BR-M3.02), khóa dòng class_members và kiểm tra max_attempts
     * chống vượt lượt đồng thời (BR-M3.03), rồi gọi createAttempt sang M2.
     */
    @Transactional
    public AssignmentAttemptResponse startAssignmentAttempt(UUID assignmentId, UUID userId, boolean isAdmin) {
        return startAssignmentAttempt(assignmentId, userId, isAdmin, null);
    }

    @Transactional
    public AssignmentAttemptResponse startAssignmentAttempt(UUID assignmentId,
                                                            UUID userId,
                                                            boolean isAdmin,
                                                            UUID idempotencyKey) {
        AssignmentEntity assignment = assignmentRepository.findById(assignmentId)
                .orElseThrow(() -> ProblemException.notFound(ASSIGNMENT_NOT_FOUND_MESSAGE));

        ClassEntity clazz = classRepository.findById(assignment.getClassId())
                .orElseThrow(() -> ProblemException.notFound(ASSIGNMENT_NOT_FOUND_MESSAGE));

        // BR-M3.02, BR-M3.03 & CR-MOD-M3 mục 5: Chỉ sinh viên của lớp mới được tạo lượt bài tập (từ chối 403 cả GV, TA và ADMIN)
        Optional<ClassMemberEntity> memberOpt = classMemberRepository
                .findByClazzIdAndUserIdForUpdate(assignment.getClassId(), userId);
        if (memberOpt.isEmpty()) {
            if (isAdmin) {
                throw ProblemException.forbidden("Chỉ sinh viên của lớp mới có thể tạo lượt làm bài tập");
            }
            throw ProblemException.notFound(ASSIGNMENT_NOT_FOUND_MESSAGE);
        }
        ClassMemberEntity member = memberOpt.get();
        if (member.getRole() != ClassRole.STUDENT) {
            throw ProblemException.forbidden("Chỉ sinh viên của lớp mới có thể tạo lượt làm bài tập");
        }

        // Tra cứu Idempotency-Key NGAY SAU khi khóa class_members và TRƯỚC khi kiểm tra hạn nộp / max_attempts
        // để lần gửi lại ở lượt cuối cùng (maxAttempts = 1) hoặc sau finalCutoffAt vẫn trả nguyên lượt đã tạo (BR-M3.03, CR-DOC-03 mục 3.3).
        if (idempotencyKey != null) {
            Optional<LearningAttemptEntity> byKeyOpt = learningAttemptRepository
                    .findByUserIdAndIdempotencyKey(userId, idempotencyKey);
            if (byKeyOpt.isPresent()) {
                LearningAttemptEntity existing = byKeyOpt.get();
                if (existing.getContextType() != AttemptContextType.ASSIGNMENT
                        || !assignmentId.equals(existing.getContextId())) {
                    throw ProblemException.unprocessable(
                            "IDEMPOTENCY_KEY_REUSED",
                            "Khóa Idempotency-Key đã được sử dụng cho yêu cầu khác"
                    );
                }
                Instant fallbackCutoff = existing.getEffectiveDeadline() != null
                        ? existing.getEffectiveDeadline()
                        : assignment.getDueAt();
                return toAssignmentAttemptResponse(existing, assignmentId, assignment.getClassId(), fallbackCutoff);
            }
        }

        Instant extendedDueAt = assignmentExtensionRepository
                .findByAssignmentIdAndUserId(assignmentId, userId)
                .map(AssignmentExtensionEntity::getExtendedDueAt)
                .orElse(null);
        Instant baseDueAt = AssignmentScoringPolicy.computeBaseDueAt(assignment.getDueAt(), extendedDueAt);
        Instant finalCutoffAt = AssignmentScoringPolicy.computeFinalCutoffAt(
                baseDueAt, assignment.getLatePolicy(), assignment.getMaxLateDays()
        );

        Instant now = Instant.now();
        if (now.isAfter(finalCutoffAt)) {
            throw new ProblemException(
                    HttpStatus.CONFLICT,
                    "ASSIGNMENT_CLOSED",
                    "Bài tập đã quá hạn nộp cho phép"
            );
        }

        int usedAttempts = learningAttemptRepository.countByContextTypeAndContextIdAndUserId(
                AttemptContextType.ASSIGNMENT, assignmentId, userId
        );
        if (usedAttempts >= assignment.getMaxAttempts()) {
            throw new ProblemException(
                    HttpStatus.CONFLICT,
                    "ATTEMPT_LIMIT",
                    "Đã sử dụng hết số lượt làm bài tập cho phép (" + assignment.getMaxAttempts() + ")"
            );
        }

        int nextAttemptNumber = learningAttemptRepository.findMaxAttemptNumber(
                AttemptContextType.ASSIGNMENT, assignmentId, userId
        ) + 1;
        String contextRef = "assignment:" + assignmentId;

        AttemptCreate createReq = new AttemptCreate(
                assignment.getLabId(),
                userId,
                new AttemptContext(AttemptContext.TypeEnum.ASSIGNMENT, contextRef),
                clazz.getQuotaAccountRef()
        )
                .versionId(assignment.getVersionId())
                .deadline(finalCutoffAt.atOffset(ZoneOffset.UTC))
                .hintsEnabled(true)
                .checkFeedback(AttemptCreate.CheckFeedbackEnum.FULL);

        UUID effectiveIdempotencyKey = idempotencyKey != null ? idempotencyKey : UUID.randomUUID();
        Attempt createdAttempt = callCreateAttemptOnM2(createReq, effectiveIdempotencyKey);

        UUID attemptId = createdAttempt.getId();
        if (attemptId == null) {
            log.error("Content service createAttempt returned response without attempt id for assignmentId={} userId={}",
                    assignmentId, userId);
            throw new ProblemException(
                    HttpStatus.INTERNAL_SERVER_ERROR,
                    "INTERNAL",
                    "Phản hồi từ content-service thiếu mã lượt làm bài"
            );
        }

        // Phòng vệ lớp 2: nếu M2 vẫn trả về attemptId đã có trong CSDL -> trả nguyên bản ghi hiện có, không ghi đè
        Optional<LearningAttemptEntity> existingOpt = learningAttemptRepository.findById(attemptId);
        if (existingOpt.isPresent()) {
            return toAssignmentAttemptResponse(existingOpt.get(), assignmentId, assignment.getClassId(), finalCutoffAt);
        }

        LearningAttemptEntity entity = new LearningAttemptEntity(
                attemptId,
                createdAttempt.getSessionId(),
                userId,
                assignment.getClassId(),
                AttemptContextType.ASSIGNMENT,
                contextRef,
                assignmentId,
                assignment.getLabId(),
                createdAttempt.getVersionId() != null ? createdAttempt.getVersionId() : assignment.getVersionId(),
                nextAttemptNumber
        );
        entity.setEffectiveDeadline(finalCutoffAt);
        entity.setIdempotencyKey(idempotencyKey);
        if (createdAttempt.getMaxScore() != null) {
            entity.setMaxScore(createdAttempt.getMaxScore());
        }
        if (createdAttempt.getSteps() != null) {
            entity.setStepsTotal(createdAttempt.getSteps().size());
        }

        LearningAttemptEntity saved;
        try {
            saved = learningAttemptRepository.saveAndFlush(entity);
        } catch (RuntimeException ex) {
            log.warn("Failed to persist assignment learning_attempt attemptId={} assignmentId={} userId={} after M2 createAttempt succeeded; manual reconciliation required",
                    attemptId, assignmentId, userId, ex);
            throw ex;
        }

        return toAssignmentAttemptResponse(saved, assignmentId, assignment.getClassId(), finalCutoffAt);
    }

    private static AssignmentAttemptResponse toAssignmentAttemptResponse(LearningAttemptEntity entity,
                                                                         UUID assignmentId,
                                                                         UUID classId,
                                                                         Instant fallbackDeadline) {
        Instant effectiveDeadline = entity.getEffectiveDeadline() != null ? entity.getEffectiveDeadline() : fallbackDeadline;
        AssignmentAttemptResponse response = new AssignmentAttemptResponse(
                entity.getAttemptId(),
                assignmentId,
                classId,
                entity.getLabId(),
                entity.getAttemptNumber(),
                AssignmentAttemptResponse.StateEnum.fromValue(entity.getState().name()),
                entity.getStartedAt().atOffset(ZoneOffset.UTC),
                effectiveDeadline.atOffset(ZoneOffset.UTC)
        );
        response.setSessionId(entity.getSessionId());
        response.setVersionId(entity.getVersionId());
        return response;
    }

    private void requireClassInstructor(UUID classId, UUID requestingUserId, boolean isAdmin, String notFoundMessage) {
        if (isAdmin) {
            return;
        }
        ClassMemberEntity member = classMemberRepository.findByClazzIdAndUserId(classId, requestingUserId)
                .orElseThrow(() -> ProblemException.notFound(notFoundMessage));
        if (member.getRole() != ClassRole.INSTRUCTOR) {
            throw ProblemException.forbidden("Chỉ giảng viên phụ trách của lớp mới có quyền quản lý bài tập");
        }
    }

    private AssignmentCapacityWarning evaluatePeakCapacity(ClassEntity clazz,
                                                           UUID excludeAssignmentId,
                                                           Instant dueAt,
                                                           String profile) {
        Instant windowTo = dueAt;
        Instant windowFrom = dueAt.minus(Duration.ofHours(peakWindowHours));

        long studentCount = classMemberRepository.countByClazzIdAndRole(clazz.getId(), ClassRole.STUDENT);
        int estimatedSessions = estimatePeakSessions(studentCount);

        // Tính tổng số phiên ước tính của các bài tập khác có khung 3 giờ cao điểm chồng lấn và cùng profile (UC13)
        List<AssignmentEntity> overlapping = assignmentRepository.findWithOverlappingPeakWindow(
                windowFrom, windowTo.plus(Duration.ofHours(peakWindowHours))
        ).stream()
                .filter(a -> excludeAssignmentId == null || !a.getId().equals(excludeAssignmentId))
                .toList();

        int overlappingSessions = 0;
        if (!overlapping.isEmpty()) {
            Set<UUID> overlapLabIds = overlapping.stream().map(AssignmentEntity::getLabId).collect(Collectors.toSet());
            Map<UUID, String> profileByLabId = new HashMap<>();
            for (PublishedLabEntity lab : publishedLabRepository.findByLabIdInOrderByVersionDesc(overlapLabIds)) {
                profileByLabId.putIfAbsent(lab.getLabId(), lab.getProfile());
            }

            Map<UUID, Integer> estimatedByClassId = new HashMap<>();
            for (AssignmentEntity other : overlapping) {
                String otherProfile = profileByLabId.getOrDefault(other.getLabId(), "small");
                if (!profile.equalsIgnoreCase(otherProfile)) {
                    continue;
                }
                int otherEstimate = estimatedByClassId.computeIfAbsent(
                        other.getClassId(),
                        cid -> estimatePeakSessions(classMemberRepository.countByClazzIdAndRole(cid, ClassRole.STUDENT))
                );
                overlappingSessions += otherEstimate;
            }
        }

        Integer availableSlots = null;
        Integer effectiveAvailableSlots = null;
        boolean exceedsClusterCapacity = false;
        try {
            Profile runtimeProfile = "medium".equalsIgnoreCase(profile) ? Profile.MEDIUM : Profile.SMALL;
            ResponseEntity<GetCapacity200Response> resp = capacityApi.getCapacity(
                    runtimeProfile,
                    windowFrom.atOffset(ZoneOffset.UTC),
                    windowTo.atOffset(ZoneOffset.UTC)
            );
            if (resp != null && resp.getBody() != null && resp.getBody().getAvailableSlots() != null) {
                availableSlots = resp.getBody().getAvailableSlots();
                effectiveAvailableSlots = Math.max(0, availableSlots - overlappingSessions);
                exceedsClusterCapacity = estimatedSessions > effectiveAvailableSlots;
            }
        } catch (RestClientResponseException ex) {
            log.warn("Runtime getCapacity returned status {} for profile {} window [{}..{}]; falling back to class limit only",
                    ex.getStatusCode().value(), profile, windowFrom, windowTo);
        } catch (RestClientException ex) {
            log.warn("Could not reach runtime getCapacity for profile {} window [{}..{}]: {}",
                    profile, windowFrom, windowTo, ex.getMessage());
        }

        int classLimit = clazz.getMaxConcurrentSessions();
        boolean exceedsClassLimit = estimatedSessions > classLimit;

        AssignmentCapacityWarning warning = new AssignmentCapacityWarning(
                estimatedSessions,
                overlappingSessions,
                classLimit,
                exceedsClusterCapacity,
                exceedsClassLimit,
                profile,
                windowFrom.atOffset(ZoneOffset.UTC),
                windowTo.atOffset(ZoneOffset.UTC)
        );
        warning.setAvailableSlots(availableSlots);
        warning.setEffectiveAvailableSlots(effectiveAvailableSlots);
        return warning;
    }

    int estimatePeakSessions(long studentCount) {
        if (studentCount <= 0) {
            return 0;
        }
        return (int) Math.ceil(peakStudentRatio * studentCount);
    }

    private void syncActiveAttemptDeadlinesForAssignment(AssignmentEntity assignment) {
        List<LearningAttemptEntity> allAttempts = learningAttemptRepository.findByContextTypeAndContextIdIn(
                AttemptContextType.ASSIGNMENT, List.of(assignment.getId())
        );
        List<LearningAttemptEntity> openAttempts = allAttempts.stream()
                .filter(a -> a.getState() == LearningAttemptState.ACTIVE || a.getState() == LearningAttemptState.LOST)
                .toList();
        if (openAttempts.isEmpty()) {
            return;
        }
        Map<UUID, Instant> extByUser = assignmentExtensionRepository
                .findByAssignmentIdOrderByCreatedAtDesc(assignment.getId()).stream()
                .collect(Collectors.toMap(
                        AssignmentExtensionEntity::getUserId,
                        AssignmentExtensionEntity::getExtendedDueAt,
                        (a, b) -> a
                ));
        for (LearningAttemptEntity open : openAttempts) {
            Instant baseDue = AssignmentScoringPolicy.computeBaseDueAt(assignment.getDueAt(), extByUser.get(open.getUserId()));
            Instant newCutoff = AssignmentScoringPolicy.computeFinalCutoffAt(
                    baseDue, assignment.getLatePolicy(), assignment.getMaxLateDays()
            );
            open.setEffectiveDeadline(newCutoff);
            learningAttemptRepository.save(open);
        }
    }

    private List<AssignmentItem> buildAssignmentItems(UUID classId,
                                                      List<AssignmentEntity> assignments,
                                                      UUID requestingUserId,
                                                      boolean isStaff) {
        List<UUID> assignmentIds = assignments.stream().map(AssignmentEntity::getId).toList();
        List<UUID> labIds = assignments.stream().map(AssignmentEntity::getLabId).distinct().toList();

        Map<UUID, PublishedLabEntity> latestLabByLabId = new HashMap<>();
        if (!labIds.isEmpty()) {
            for (PublishedLabEntity lab : publishedLabRepository.findByLabIdInOrderByVersionDesc(labIds)) {
                latestLabByLabId.putIfAbsent(lab.getLabId(), lab);
            }
        }

        Map<UUID, List<AssignmentExtensionEntity>> extensionsByAssignment = assignmentExtensionRepository
                .findByAssignmentIdIn(assignmentIds).stream()
                .collect(Collectors.groupingBy(AssignmentExtensionEntity::getAssignmentId));

        Map<UUID, List<LearningAttemptEntity>> attemptsByAssignment = learningAttemptRepository
                .findByContextTypeAndContextIdIn(AttemptContextType.ASSIGNMENT, assignmentIds).stream()
                .collect(Collectors.groupingBy(LearningAttemptEntity::getContextId));

        List<ClassMemberEntity> studentMembers = classMemberRepository.findByClazzIdAndRole(classId, ClassRole.STUDENT);
        int totalStudents = studentMembers.size();
        Map<UUID, ClassMemberEntity> studentByUserId = studentMembers.stream()
                .filter(m -> m.getUserId() != null)
                .collect(Collectors.toMap(ClassMemberEntity::getUserId, m -> m, (a, b) -> a));

        Instant now = Instant.now();
        List<AssignmentItem> result = new ArrayList<>(assignments.size());
        for (AssignmentEntity assignment : assignments) {
            PublishedLabEntity labMeta = latestLabByLabId.get(assignment.getLabId());
            String labTitle = labMeta != null ? labMeta.getTitle() : "Lab " + assignment.getLabId().toString().substring(0, 8);
            String labSlug = labMeta != null ? labMeta.getSlug() : "lab-" + assignment.getLabId().toString().substring(0, 8);
            BigDecimal maxScore = labMeta != null ? labMeta.getMaxScore() : BigDecimal.valueOf(100);
            String profile = labMeta != null ? labMeta.getProfile() : "small";

            List<AssignmentExtensionEntity> extEntities = extensionsByAssignment.getOrDefault(assignment.getId(), List.of());
            AssignmentExtensionEntity myExtEntity = extEntities.stream()
                    .filter(e -> e.getUserId().equals(requestingUserId))
                    .findFirst()
                    .orElse(null);

            Instant effectiveDueAt = AssignmentScoringPolicy.computeBaseDueAt(
                    assignment.getDueAt(), myExtEntity != null ? myExtEntity.getExtendedDueAt() : null
            );
            Instant finalCutoffAt = AssignmentScoringPolicy.computeFinalCutoffAt(
                    effectiveDueAt, assignment.getLatePolicy(), assignment.getMaxLateDays()
            );

            List<LearningAttemptEntity> allAttempts = attemptsByAssignment.getOrDefault(assignment.getId(), List.of());
            List<LearningAttemptEntity> myAttempts = allAttempts.stream()
                    .filter(a -> a.getUserId().equals(requestingUserId))
                    .toList();

            int usedAttempts = myAttempts.size();
            BigDecimal bestScore = myAttempts.stream()
                    .filter(a -> a.getState() == LearningAttemptState.GRADED && a.getFinalScore() != null)
                    .map(LearningAttemptEntity::getFinalScore)
                    .max(BigDecimal::compareTo)
                    .orElse(null);

            UUID activeAttemptId = myAttempts.stream()
                    .filter(a -> a.getState() == LearningAttemptState.ACTIVE || a.getState() == LearningAttemptState.LOST)
                    .max(Comparator.comparing(LearningAttemptEntity::getAttemptNumber))
                    .map(LearningAttemptEntity::getAttemptId)
                    .orElse(null);

            boolean canStart = !isStaff && !now.isAfter(finalCutoffAt) && usedAttempts < assignment.getMaxAttempts();

            AssignmentItem item = new AssignmentItem(
                    assignment.getId(),
                    assignment.getClassId(),
                    assignment.getLabId(),
                    labTitle,
                    labSlug,
                    maxScore,
                    profile,
                    assignment.getTitle(),
                    assignment.getDueAt().atOffset(ZoneOffset.UTC),
                    effectiveDueAt.atOffset(ZoneOffset.UTC),
                    finalCutoffAt.atOffset(ZoneOffset.UTC),
                    assignment.getMaxAttempts(),
                    dev.crucible.learning.api.generated.model.LatePolicy.fromValue(assignment.getLatePolicy().name()),
                    assignment.getLatePenaltyPerDay(),
                    assignment.getMaxLateDays(),
                    usedAttempts,
                    canStart,
                    assignment.getCreatedAt().atOffset(ZoneOffset.UTC),
                    assignment.getUpdatedAt().atOffset(ZoneOffset.UTC)
            );
            item.setVersionId(assignment.getVersionId());
            item.setDescription(assignment.getDescription());
            item.setBestScore(bestScore);
            item.setActiveAttemptId(activeAttemptId);
            if (myExtEntity != null) {
                item.setMyExtension(toExtensionItem(myExtEntity, studentByUserId.get(myExtEntity.getUserId())));
            }
            if (isStaff) {
                int submittedStudentCount = (int) allAttempts.stream()
                        .filter(a -> studentByUserId.containsKey(a.getUserId())
                                && (a.getState() == LearningAttemptState.SUBMITTED || a.getState() == LearningAttemptState.GRADED))
                        .map(LearningAttemptEntity::getUserId)
                        .distinct()
                        .count();
                item.setSubmittedStudentCount(submittedStudentCount);
                item.setTotalStudentCount(totalStudents);
                List<AssignmentExtensionItem> extItems = extEntities.stream()
                        .sorted(Comparator.comparing(AssignmentExtensionEntity::getCreatedAt).reversed())
                        .map(e -> toExtensionItem(e, studentByUserId.get(e.getUserId())))
                        .toList();
                item.setExtensions(extItems);
            } else {
                item.setExtensions(null);
            }
            result.add(item);
        }
        return result;
    }

    private AssignmentExtensionItem toExtensionItem(AssignmentExtensionEntity entity, ClassMemberEntity student) {
        AssignmentExtensionItem item = new AssignmentExtensionItem(
                entity.getId(),
                entity.getAssignmentId(),
                entity.getUserId(),
                entity.getExtendedDueAt().atOffset(ZoneOffset.UTC),
                entity.getReason(),
                entity.getGrantedBy(),
                entity.getCreatedAt().atOffset(ZoneOffset.UTC)
        );
        if (student != null) {
            item.setStudentName(student.getFullName());
            item.setStudentIdNumber(student.getStudentIdNumber());
        }
        return item;
    }

    private <T> T executeInTransaction(java.util.function.Supplier<T> action) {
        if (transactionTemplate == null) {
            return action.get();
        }
        return transactionTemplate.execute(status -> action.get());
    }

    private ResolvedLab resolveAndVerifyPublishedLab(UUID labId) {
        Optional<PublishedLabEntity> existing = publishedLabRepository.findFirstByLabIdOrderByVersionDesc(labId);
        if (existing.isPresent()) {
            return new ResolvedLab(existing.get().getProfile(), null);
        }
        try {
            ResponseEntity<LabSummary> resp = labsApi.getLabSummary(labId);
            if (resp == null || resp.getBody() == null) {
                throw ProblemException.unprocessable("VALIDATION_FAILED", "Bài lab không tồn tại hoặc chưa xuất bản: " + labId);
            }
            PublishedLabEntity fetched = toPublishedLabEntity(labId, resp.getBody());
            return new ResolvedLab(fetched.getProfile(), fetched);
        } catch (RestClientResponseException ex) {
            if (ex.getStatusCode().value() == 404) {
                throw ProblemException.unprocessable("VALIDATION_FAILED", "Bài lab không tồn tại hoặc chưa xuất bản: " + labId);
            }
            log.warn("Content service getLabSummary returned status {} for labId={}", ex.getStatusCode().value(), labId);
            throw new ProblemException(
                    HttpStatus.INTERNAL_SERVER_ERROR,
                    "INTERNAL",
                    "Không thể xác minh bài lab từ dịch vụ nội dung"
            );
        } catch (RestClientException ex) {
            log.warn("Could not reach content-service getLabSummary for labId={}: {}", labId, ex.getMessage());
            throw new ProblemException(
                    HttpStatus.INTERNAL_SERVER_ERROR,
                    "INTERNAL",
                    "Không thể kết nối tới dịch vụ nội dung để xác minh bài lab"
            );
        }
    }

    private ResolvedLab resolveExistingLabProfile(UUID labId) {
        Optional<PublishedLabEntity> existing = publishedLabRepository.findFirstByLabIdOrderByVersionDesc(labId);
        if (existing.isPresent()) {
            return new ResolvedLab(existing.get().getProfile(), null);
        }
        try {
            ResponseEntity<LabSummary> resp = labsApi.getLabSummary(labId);
            if (resp != null && resp.getBody() != null) {
                PublishedLabEntity fetched = toPublishedLabEntity(labId, resp.getBody());
                return new ResolvedLab(fetched.getProfile(), fetched);
            }
        } catch (Exception ex) {
            log.warn("Could not fetch lab summary for existing assignment labId={}: {}", labId, ex.getMessage());
        }
        return new ResolvedLab("small", null);
    }

    private static PublishedLabEntity toPublishedLabEntity(UUID labId, LabSummary summary) {
        String profile = summary.getProfile() != null ? summary.getProfile().getValue() : "small";
        return new PublishedLabEntity(
                summary.getVersionId() != null ? summary.getVersionId() : UUID.randomUUID(),
                labId,
                summary.getVersion() != null ? summary.getVersion() : 1,
                summary.getSlug() != null ? summary.getSlug() : "lab-" + labId,
                summary.getTitle() != null ? summary.getTitle() : "Lab " + labId,
                summary.getMaxScore() != null ? summary.getMaxScore() : BigDecimal.valueOf(100),
                summary.getStepCount() != null ? summary.getStepCount() : 1,
                summary.getImage() != null && !summary.getImage().isBlank() ? summary.getImage() : "ubuntu-nginx",
                profile,
                Instant.now()
        );
    }

    private Attempt callCreateAttemptOnM2(AttemptCreate request, UUID idempotencyKey) {
        try {
            ResponseEntity<Attempt> resp = attemptsApi.createAttempt(idempotencyKey, request);
            if (resp == null || resp.getBody() == null) {
                throw new ProblemException(HttpStatus.INTERNAL_SERVER_ERROR, "INTERNAL", "Phản hồi rỗng từ content-service");
            }
            return resp.getBody();
        } catch (RestClientResponseException ex) {
            int statusCode = ex.getStatusCode().value();
            HttpStatus status = HttpStatus.resolve(statusCode);
            if (status == null) {
                status = HttpStatus.INTERNAL_SERVER_ERROR;
            }
            String body = ex.getResponseBodyAsString();
            String code = null;
            String detail = null;
            if (body != null && !body.isBlank()) {
                try {
                    JsonNode root = JSON_MAPPER.readTree(body);
                    if (root != null && root.isObject()) {
                        JsonNode codeNode = root.get("code");
                        if (codeNode != null && codeNode.isString() && !codeNode.asString().isBlank()) {
                            code = codeNode.asString();
                        }
                        JsonNode detailNode = root.get("detail");
                        if (detailNode != null && detailNode.isString() && !detailNode.asString().isBlank()) {
                            detail = detailNode.asString();
                        }
                    }
                } catch (Exception ignored) {
                    // Phản hồi từ M2 không phải JSON hợp lệ
                }
            }
            if (code != null && FORWARDED_M2_CODES.contains(code)) {
                if (detail == null || detail.isBlank()) {
                    detail = "Không thể tạo lượt làm bài bên M2 (" + code + ")";
                }
                throw new ProblemException(status, code, detail);
            }
            log.error("Content service createAttempt failed with status {} (code={})", statusCode, code, ex);
            throw new ProblemException(
                    HttpStatus.INTERNAL_SERVER_ERROR,
                    "INTERNAL",
                    "Lỗi nội bộ khi tạo lượt làm bài"
            );
        } catch (RestClientException ex) {
            log.error("Failed to connect to content-service: {}", ex.getMessage(), ex);
            throw new ProblemException(
                    HttpStatus.INTERNAL_SERVER_ERROR,
                    "INTERNAL",
                    "Không thể kết nối tới dịch vụ nội dung bài lab"
            );
        }
    }

    private record ResolvedLab(String profile, PublishedLabEntity newlyFetched) {
    }

    private static boolean isEmptyUpdate(UpdateAssignmentRequest req) {
        return req.getTitle() == null
                && req.getDescription() == null
                && req.getDueAt() == null
                && req.getMaxAttempts() == null
                && req.getLatePolicy() == null
                && req.getLatePenaltyPerDay() == null
                && req.getMaxLateDays() == null;
    }

    private static String normalizeRequiredTitle(String rawTitle) {
        String title = rawTitle != null ? rawTitle.trim() : "";
        if (title.isEmpty()) {
            throw ProblemException.validationFailed("Tiêu đề bài tập không được để trống");
        }
        if (title.length() > MAX_TITLE_LENGTH) {
            throw ProblemException.validationFailed("Tiêu đề bài tập vượt quá 255 ký tự");
        }
        return title;
    }

    private static String normalizeDescription(String rawDescription) {
        if (rawDescription == null) {
            return null;
        }
        String trimmed = rawDescription.trim();
        if (trimmed.isEmpty()) {
            return null;
        }
        if (trimmed.length() > MAX_DESCRIPTION_LENGTH) {
            throw ProblemException.validationFailed("Mô tả bài tập vượt quá 2000 ký tự");
        }
        return trimmed;
    }

    private static int validateMaxAttempts(Integer maxAttempts) {
        if (maxAttempts == null || maxAttempts < 1 || maxAttempts > MAX_ATTEMPTS_LIMIT) {
            throw ProblemException.validationFailed("Số lượt làm bài tối đa phải từ 1 đến 50");
        }
        return maxAttempts;
    }

    private static LatePolicy toDomainLatePolicy(dev.crucible.learning.api.generated.model.LatePolicy apiPolicy) {
        if (apiPolicy == null) {
            throw ProblemException.validationFailed("Chính sách nộp muộn không được để trống");
        }
        return LatePolicy.valueOf(apiPolicy.getValue());
    }

    private static NormalizedLateSettings validateAndNormalizeLateSettings(LatePolicy policy,
                                                                           BigDecimal rawPenalty,
                                                                           Integer rawMaxLateDays) {
        if (policy == LatePolicy.REJECT) {
            return new NormalizedLateSettings(BigDecimal.ZERO, 0);
        }
        int maxLateDays = rawMaxLateDays != null ? rawMaxLateDays : 0;
        if (maxLateDays < 1 || maxLateDays > MAX_LATE_DAYS_LIMIT) {
            throw ProblemException.validationFailed("Khi cho phép nộp muộn, số ngày muộn tối đa phải từ 1 đến 30");
        }
        BigDecimal penalty = rawPenalty != null ? rawPenalty : BigDecimal.ZERO;
        if (penalty.compareTo(BigDecimal.ZERO) < 0 || penalty.compareTo(BigDecimal.ONE) > 0) {
            throw ProblemException.validationFailed("Tỉ lệ trừ điểm mỗi ngày muộn phải nằm trong khoảng 0 đến 1");
        }
        return new NormalizedLateSettings(penalty, maxLateDays);
    }

    private record NormalizedLateSettings(BigDecimal penaltyPerDay, int maxLateDays) {
    }
}
