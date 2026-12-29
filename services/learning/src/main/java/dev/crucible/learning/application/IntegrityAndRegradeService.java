package dev.crucible.learning.application;

import dev.crucible.learning.api.ProblemException;
import dev.crucible.learning.api.generated.model.CheatingSignalItem;
import dev.crucible.learning.api.generated.model.CreateIncidentReportRequest;
import dev.crucible.learning.api.generated.model.CreateRegradeRequest;
import dev.crucible.learning.api.generated.model.DecideIncidentReportRequest;
import dev.crucible.learning.api.generated.model.ExamCheatingOverviewResponse;
import dev.crucible.learning.api.generated.model.ExamItem;
import dev.crucible.learning.api.generated.model.IncidentReportItem;
import dev.crucible.learning.api.generated.model.RegradeRequestItem;
import dev.crucible.learning.api.generated.model.UpdateRegradeRequest;
import dev.crucible.learning.domain.AttemptContextType;
import dev.crucible.learning.domain.CheatingSignalEntity;
import dev.crucible.learning.domain.ClassEntity;
import dev.crucible.learning.domain.ClassMemberEntity;
import dev.crucible.learning.domain.ClassRole;
import dev.crucible.learning.domain.ExamEntity;
import dev.crucible.learning.domain.ExamStatus;
import dev.crucible.learning.domain.IncidentConclusion;
import dev.crucible.learning.domain.IncidentReportEntity;
import dev.crucible.learning.domain.IncidentStatus;
import dev.crucible.learning.domain.LearningAttemptEntity;
import dev.crucible.learning.domain.RegradeRequestEntity;
import dev.crucible.learning.domain.RegradeStatus;
import dev.crucible.learning.infrastructure.content.generated.AttemptsApi;
import dev.crucible.learning.infrastructure.content.generated.model.AdjustScoreRequest;
import dev.crucible.learning.infrastructure.persistence.*;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.client.RestClientException;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.*;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Nghiệp vụ công bố điểm kỳ thi (L14), biên bản xử lý gian lận (BR-M3.20, BR-M3.21, AC-L3.2, AC-L3.4)
 * và phúc khảo (BR-M3.21, BR-M3.22, AC-L3.3, AC-L3.5).
 */
@Service
public class IntegrityAndRegradeService {

    private static final Logger log = LoggerFactory.getLogger(IntegrityAndRegradeService.class);
    private static final String EXAM_NOT_FOUND = "Không tìm thấy kỳ thi";
    private static final String REPORT_NOT_FOUND = "Không tìm thấy biên bản xử lý";
    private static final String REGRADE_NOT_FOUND = "Không tìm thấy yêu cầu phúc khảo";

    private final ClassRepository classRepository;
    private final ClassMemberRepository classMemberRepository;
    private final ExamRepository examRepository;
    private final LearningAttemptRepository learningAttemptRepository;
    private final CheatingSignalRepository cheatingSignalRepository;
    private final IncidentReportRepository incidentReportRepository;
    private final RegradeRequestRepository regradeRequestRepository;
    private final AttemptsApi attemptsApi;
    private final NotificationService notificationService;
    private final ExamSchedulingService examSchedulingService;

    public IntegrityAndRegradeService(ClassRepository classRepository,
                                      ClassMemberRepository classMemberRepository,
                                      ExamRepository examRepository,
                                      LearningAttemptRepository learningAttemptRepository,
                                      CheatingSignalRepository cheatingSignalRepository,
                                      IncidentReportRepository incidentReportRepository,
                                      RegradeRequestRepository regradeRequestRepository,
                                      AttemptsApi attemptsApi,
                                      NotificationService notificationService,
                                      ExamSchedulingService examSchedulingService) {
        this.classRepository = classRepository;
        this.classMemberRepository = classMemberRepository;
        this.examRepository = examRepository;
        this.learningAttemptRepository = learningAttemptRepository;
        this.cheatingSignalRepository = cheatingSignalRepository;
        this.incidentReportRepository = incidentReportRepository;
        this.regradeRequestRepository = regradeRequestRepository;
        this.attemptsApi = attemptsApi;
        this.notificationService = notificationService;
        this.examSchedulingService = examSchedulingService;
    }

    /**
     * L14: Giảng viên phụ trách công bố điểm kỳ thi (ENDED -> PUBLISHED), mở cửa sổ phúc khảo và gửi thông báo + email.
     */
    @Transactional
    public ExamItem publishExam(UUID examId, UUID requestingUserId, boolean isAdmin) {
        ExamEntity exam = examRepository.findById(examId)
                .orElseThrow(() -> ProblemException.notFound(EXAM_NOT_FOUND));
        ClassEntity clazz = classRepository.findById(exam.getClassId())
                .orElseThrow(() -> ProblemException.notFound(EXAM_NOT_FOUND));

        requireInstructor(exam.getClassId(), requestingUserId, isAdmin, EXAM_NOT_FOUND);

        if (exam.getStatus() != ExamStatus.ENDED) {
            throw ProblemException.conflict("EXAM_STATE_CONFLICT",
                    "Chỉ có thể công bố điểm khi kỳ thi đã kết thúc (ENDED)");
        }

        Instant now = Instant.now();
        exam.setStatus(ExamStatus.PUBLISHED);
        exam.setPublishedAt(now);
        exam.setUpdatedAt(now);
        examRepository.save(exam);

        notificationService.notifyExamGradesPublished(clazz, exam);
        return examSchedulingService.getExam(examId, requestingUserId, isAdmin);
    }

    /**
     * L09, L13, SCR-29: Xem danh sách tín hiệu gian lận và biên bản xử lý của kỳ thi.
     */
    @Transactional(readOnly = true)
    public ExamCheatingOverviewResponse getExamCheatingOverview(UUID examId, UUID requestingUserId, boolean isAdmin) {
        ExamEntity exam = examRepository.findById(examId)
                .orElseThrow(() -> ProblemException.notFound(EXAM_NOT_FOUND));

        boolean canDecide = requireStaffAndCheckCanDecide(exam.getClassId(), requestingUserId, isAdmin, EXAM_NOT_FOUND);

        Map<UUID, ClassMemberEntity> memberByUserId = memberMap(exam.getClassId());

        List<CheatingSignalItem> signals = cheatingSignalRepository.findByExamIdOrderByDetectedAtDesc(examId).stream()
                .map(s -> toSignalItem(s, memberByUserId.get(s.getUserId())))
                .toList();

        List<IncidentReportItem> incidents = incidentReportRepository.findByExamIdOrderByCreatedAtDesc(examId).stream()
                .map(r -> toIncidentItem(r, memberByUserId.get(r.getUserId())))
                .toList();

        return new ExamCheatingOverviewResponse(
                exam.getId(),
                exam.getClassId(),
                exam.getTitle(),
                canDecide,
                signals,
                incidents
        );
    }

    /**
     * BR-M3.20, AC-L3.2, AC-L3.4: Trợ giảng đề xuất biên bản (PROPOSED) hoặc giảng viên phụ trách lập biên bản quyết định (DECIDED).
     */
    @Transactional
    public IncidentReportItem createIncidentReport(UUID examId,
                                                   CreateIncidentReportRequest req,
                                                   UUID requestingUserId,
                                                   boolean isAdmin) {
        ExamEntity exam = examRepository.findById(examId)
                .orElseThrow(() -> ProblemException.notFound(EXAM_NOT_FOUND));
        ClassEntity clazz = classRepository.findById(exam.getClassId())
                .orElseThrow(() -> ProblemException.notFound(EXAM_NOT_FOUND));

        boolean canDecide = requireStaffAndCheckCanDecide(exam.getClassId(), requestingUserId, isAdmin, EXAM_NOT_FOUND);

        if (req == null || req.getUserId() == null || req.getConclusion() == null
                || req.getReason() == null || req.getReason().isBlank()) {
            throw ProblemException.validationFailed("Thiếu sinh viên, kết luận hoặc lý do biên bản");
        }

        ClassMemberEntity student = classMemberRepository.findByClazzIdAndUserId(exam.getClassId(), req.getUserId())
                .filter(m -> m.getRole() == ClassRole.STUDENT)
                .orElseThrow(() -> ProblemException.validationFailed("Sinh viên không thuộc lớp của kỳ thi"));

        LearningAttemptEntity attempt = learningAttemptRepository
                .findFirstByContextTypeAndContextIdAndUserIdOrderByAttemptNumberDesc(
                        AttemptContextType.EXAM, examId, req.getUserId()
                )
                .orElseThrow(() -> ProblemException.conflict("ATTEMPT_STATE_CONFLICT",
                        "Sinh viên chưa có lượt thi để lập biên bản"));

        IncidentConclusion conclusion = IncidentConclusion.valueOf(req.getConclusion().getValue());
        String reason = req.getReason().trim();
        Instant now = Instant.now();

        IncidentReportEntity report = new IncidentReportEntity();
        report.setExamId(examId);
        report.setUserId(req.getUserId());
        report.setAttemptId(attempt.getAttemptId());
        report.setCheatingSignalId(req.getCheatingSignalId());
        report.setCreatedAt(now);

        if (!canDecide) {
            // Trợ giảng chỉ được đề xuất (PROPOSED)
            report.setStatus(IncidentStatus.PROPOSED);
            report.setProposedConclusion(conclusion);
            report.setProposedReason(reason);
            report.setProposedBy(requestingUserId);
            IncidentReportEntity saved = incidentReportRepository.save(report);
            notificationService.notifyIncidentProposed(clazz, exam, student, conclusion.name());
            return toIncidentItem(saved, student);
        }

        applyIncidentDecision(report, attempt, exam, student, conclusion, reason, requestingUserId, now);
        IncidentReportEntity saved = incidentReportRepository.save(report);
        return toIncidentItem(saved, student);
    }

    /**
     * BR-M3.20, AC-L3.2, AC-L3.4: Giảng viên phụ trách ra kết luận cuối cho đề xuất biên bản của trợ giảng.
     */
    @Transactional
    public IncidentReportItem decideIncidentReport(UUID reportId,
                                                   DecideIncidentReportRequest req,
                                                   UUID requestingUserId,
                                                   boolean isAdmin) {
        IncidentReportEntity report = incidentReportRepository.findById(reportId)
                .orElseThrow(() -> ProblemException.notFound(REPORT_NOT_FOUND));
        ExamEntity exam = examRepository.findById(report.getExamId())
                .orElseThrow(() -> ProblemException.notFound(REPORT_NOT_FOUND));

        requireInstructor(exam.getClassId(), requestingUserId, isAdmin, REPORT_NOT_FOUND);

        if (report.getStatus() != IncidentStatus.PROPOSED) {
            throw ProblemException.conflict("INCIDENT_ALREADY_DECIDED", "Biên bản đã được quyết định trước đó");
        }
        if (req == null || req.getConclusion() == null || req.getReason() == null || req.getReason().isBlank()) {
            throw ProblemException.validationFailed("Bắt buộc nhập kết luận và lý do quyết định");
        }

        LearningAttemptEntity attempt = learningAttemptRepository.findById(report.getAttemptId())
                .orElseThrow(() -> ProblemException.notFound(REPORT_NOT_FOUND));
        ClassMemberEntity student = classMemberRepository.findByClazzIdAndUserId(exam.getClassId(), report.getUserId())
                .orElse(null);

        IncidentConclusion conclusion = IncidentConclusion.valueOf(req.getConclusion().getValue());
        applyIncidentDecision(report, attempt, exam, student, conclusion, req.getReason().trim(), requestingUserId, Instant.now());
        IncidentReportEntity saved = incidentReportRepository.save(report);
        return toIncidentItem(saved, student);
    }

    /**
     * BR-M3.22: Xem danh sách phúc khảo của kỳ thi (GV/TA xem cả lớp, SV chỉ xem của chính mình).
     */
    @Transactional(readOnly = true)
    public List<RegradeRequestItem> listExamRegradeRequests(UUID examId, UUID requestingUserId, boolean isAdmin) {
        ExamEntity exam = examRepository.findById(examId)
                .orElseThrow(() -> ProblemException.notFound(EXAM_NOT_FOUND));

        boolean isStaff = isAdmin;
        if (!isAdmin) {
            ClassMemberEntity member = classMemberRepository.findByClazzIdAndUserId(exam.getClassId(), requestingUserId)
                    .orElseThrow(() -> ProblemException.notFound(EXAM_NOT_FOUND));
            isStaff = member.getRole() == ClassRole.INSTRUCTOR || member.getRole() == ClassRole.TEACHING_ASSISTANT;
        }

        Map<UUID, ClassMemberEntity> memberByUserId = memberMap(exam.getClassId());
        List<RegradeRequestEntity> rows = isStaff
                ? regradeRequestRepository.findByExamIdOrderByCreatedAtDesc(examId)
                : regradeRequestRepository.findByExamIdAndUserId(examId, requestingUserId).map(List::of).orElse(List.of());

        return rows.stream()
                .map(r -> toRegradeItem(r, memberByUserId.get(r.getUserId())))
                .toList();
    }

    /**
     * BR-M3.22, AC-L3.5: Sinh viên gửi yêu cầu phúc khảo trong cửa sổ sau khi PUBLISHED (kể cả khi bị VOIDED).
     */
    @Transactional
    public RegradeRequestItem createRegradeRequest(UUID examId,
                                                   CreateRegradeRequest req,
                                                   UUID studentUserId,
                                                   boolean isAdmin) {
        ExamEntity exam = examRepository.findById(examId)
                .orElseThrow(() -> ProblemException.notFound(EXAM_NOT_FOUND));
        ClassEntity clazz = classRepository.findById(exam.getClassId())
                .orElseThrow(() -> ProblemException.notFound(EXAM_NOT_FOUND));

        if (isAdmin) {
            throw ProblemException.forbidden("Chỉ sinh viên dự thi mới có thể gửi yêu cầu phúc khảo");
        }
        ClassMemberEntity student = classMemberRepository.findByClazzIdAndUserId(exam.getClassId(), studentUserId)
                .orElseThrow(() -> ProblemException.notFound(EXAM_NOT_FOUND));
        if (student.getRole() != ClassRole.STUDENT) {
            throw ProblemException.forbidden("Chỉ sinh viên dự thi mới có thể gửi yêu cầu phúc khảo");
        }

        if (req == null || req.getReason() == null || req.getReason().isBlank()) {
            throw ProblemException.validationFailed("Bắt buộc nhập lý do phúc khảo");
        }

        Instant now = Instant.now();
        if (exam.getStatus() != ExamStatus.PUBLISHED || exam.getPublishedAt() == null) {
            throw ProblemException.conflict("REGRADE_NOT_ALLOWED",
                    "Chỉ có thể gửi yêu cầu phúc khảo sau khi kỳ thi đã công bố điểm");
        }
        Instant windowEnd = exam.getPublishedAt().plus(Duration.ofDays(exam.getRegradeWindowDays()));
        if (now.isAfter(windowEnd)) {
            throw ProblemException.conflict("REGRADE_NOT_ALLOWED", "Đã quá thời hạn gửi yêu cầu phúc khảo");
        }
        if (regradeRequestRepository.existsByExamIdAndUserId(examId, studentUserId)) {
            throw ProblemException.conflict("REGRADE_NOT_ALLOWED", "Bạn đã gửi yêu cầu phúc khảo cho kỳ thi này");
        }

        LearningAttemptEntity attempt = learningAttemptRepository
                .findFirstByContextTypeAndContextIdAndUserIdOrderByAttemptNumberDesc(
                        AttemptContextType.EXAM, examId, studentUserId
                )
                .orElseThrow(() -> ProblemException.conflict("REGRADE_NOT_ALLOWED",
                        "Bạn không có lượt thi trong kỳ thi này để phúc khảo"));

        RegradeRequestEntity entity = new RegradeRequestEntity();
        entity.setExamId(examId);
        entity.setAttemptId(attempt.getAttemptId());
        entity.setUserId(studentUserId);
        entity.setStepId(req.getStepId() != null && !req.getStepId().isBlank() ? req.getStepId().trim() : null);
        entity.setStudentReason(req.getReason().trim());
        entity.setStatus(RegradeStatus.PENDING);
        entity.setOldScore(attempt.getFinalScore() != null ? attempt.getFinalScore() : attempt.getRawScore());
        entity.setCreatedAt(now);

        RegradeRequestEntity saved = regradeRequestRepository.save(entity);
        notificationService.notifyRegradeSubmitted(clazz, exam, student);
        return toRegradeItem(saved, student);
    }

    /**
     * BR-M3.21, BR-M3.22, AC-L3.3: Trợ giảng góp ý (TA_COMMENTED) hoặc giảng viên quyết định (APPROVED/REJECTED).
     */
    @Transactional
    public RegradeRequestItem updateRegradeRequest(UUID requestId,
                                                   UpdateRegradeRequest req,
                                                   UUID requestingUserId,
                                                   boolean isAdmin) {
        RegradeRequestEntity entity = regradeRequestRepository.findById(requestId)
                .orElseThrow(() -> ProblemException.notFound(REGRADE_NOT_FOUND));
        ExamEntity exam = examRepository.findById(entity.getExamId())
                .orElseThrow(() -> ProblemException.notFound(REGRADE_NOT_FOUND));

        boolean canDecide = requireStaffAndCheckCanDecide(exam.getClassId(), requestingUserId, isAdmin, REGRADE_NOT_FOUND);

        if (entity.getStatus() == RegradeStatus.APPROVED || entity.getStatus() == RegradeStatus.REJECTED) {
            throw ProblemException.conflict("REGRADE_ALREADY_RESOLVED", "Yêu cầu phúc khảo đã được giải quyết");
        }
        if (req == null) {
            throw ProblemException.validationFailed("Thiếu nội dung cập nhật phúc khảo");
        }

        ClassMemberEntity student = classMemberRepository.findByClazzIdAndUserId(exam.getClassId(), entity.getUserId())
                .orElse(null);

        // Nếu trợ giảng (hoặc giảng viên chỉ gửi taComment không kèm decision)
        if (req.getDecision() == null) {
            if (req.getTaComment() == null || req.getTaComment().isBlank()) {
                throw ProblemException.validationFailed("Cần nhập nhận xét trợ giảng (taComment) hoặc quyết định (decision)");
            }
            entity.setTaComment(req.getTaComment().trim());
            entity.setTaUserId(requestingUserId);
            entity.setStatus(RegradeStatus.TA_COMMENTED);
            return toRegradeItem(regradeRequestRepository.save(entity), student);
        }

        // Ra quyết định cuối: chỉ giảng viên phụ trách hoặc ADMIN
        if (!canDecide) {
            throw ProblemException.forbidden("Chỉ giảng viên phụ trách mới có quyền quyết định kết quả phúc khảo");
        }
        if (req.getDecisionReason() == null || req.getDecisionReason().isBlank()) {
            throw ProblemException.validationFailed("Bắt buộc nhập lý do giải quyết phúc khảo");
        }

        LearningAttemptEntity attempt = learningAttemptRepository.findById(entity.getAttemptId())
                .orElseThrow(() -> ProblemException.notFound(REGRADE_NOT_FOUND));

        BigDecimal oldScore = attempt.getFinalScore() != null
                ? attempt.getFinalScore()
                : (attempt.getRawScore() != null ? attempt.getRawScore() : BigDecimal.ZERO);
        Instant now = Instant.now();

        entity.setOldScore(oldScore);
        entity.setDecisionReason(req.getDecisionReason().trim());
        entity.setResolvedBy(requestingUserId);
        entity.setResolvedAt(now);

        if (req.getDecision() == UpdateRegradeRequest.DecisionEnum.APPROVE) {
            if (req.getNewScore() == null || req.getNewScore().compareTo(BigDecimal.ZERO) < 0) {
                throw ProblemException.validationFailed("Bắt buộc nhập điểm mới hợp lệ (>= 0) khi chấp nhận phúc khảo");
            }
            if (attempt.getMaxScore() != null && req.getNewScore().compareTo(attempt.getMaxScore()) > 0) {
                throw ProblemException.validationFailed("Điểm mới không được vượt quá điểm tối đa của bài thi");
            }
            callAdjustScoreOnM2(attempt.getAttemptId(), req.getNewScore(), req.getDecisionReason().trim(), requestingUserId);
            attempt.setFinalScore(req.getNewScore());
            learningAttemptRepository.save(attempt);
            entity.setNewScore(req.getNewScore());
            entity.setStatus(RegradeStatus.APPROVED);
        } else {
            entity.setNewScore(oldScore);
            entity.setStatus(RegradeStatus.REJECTED);
        }

        RegradeRequestEntity saved = regradeRequestRepository.save(entity);
        if (student != null) {
            notificationService.notifyRegradeDecided(
                    exam, student, saved.getStatus().name(),
                    saved.getNewScore() != null ? saved.getNewScore().stripTrailingZeros().toPlainString() : "",
                    saved.getDecisionReason()
            );
        }
        return toRegradeItem(saved, student);
    }

    private void applyIncidentDecision(IncidentReportEntity report,
                                       LearningAttemptEntity attempt,
                                       ExamEntity exam,
                                       ClassMemberEntity student,
                                       IncidentConclusion conclusion,
                                       String reason,
                                       UUID decidedBy,
                                       Instant now) {
        BigDecimal prevScore = attempt.getFinalScore() != null ? attempt.getFinalScore() : attempt.getRawScore();
        report.setStatus(IncidentStatus.DECIDED);
        report.setConclusion(conclusion);
        report.setReason(reason);
        report.setPreviousScore(prevScore);
        report.setDecidedBy(decidedBy);
        report.setDecidedAt(now);

        if (conclusion == IncidentConclusion.VOIDED) {
            callAdjustScoreOnM2(attempt.getAttemptId(), BigDecimal.ZERO, "Biên bản vi phạm (VOIDED): " + reason, decidedBy);
            attempt.setFinalScore(BigDecimal.ZERO);
            learningAttemptRepository.save(attempt);
        }

        if (student != null) {
            notificationService.notifyIncidentReportDecided(exam, student, conclusion.name(), reason);
        }
    }

    private void callAdjustScoreOnM2(UUID attemptId, BigDecimal newScore, String reason, UUID adjustedBy) {
        try {
            attemptsApi.adjustScore(attemptId, new AdjustScoreRequest(newScore, reason, adjustedBy));
        } catch (RestClientException ex) {
            log.warn("content-service adjustScore failed for attemptId={}: {}", attemptId, ex.getMessage());
            throw new ProblemException(HttpStatus.INTERNAL_SERVER_ERROR, "INTERNAL",
                    "Không thể đồng bộ điều chỉnh điểm sang dịch vụ nội dung (M2)");
        }
    }

    private void requireInstructor(UUID classId, UUID userId, boolean isAdmin, String notFoundMsg) {
        if (isAdmin) {
            return;
        }
        ClassMemberEntity member = classMemberRepository.findByClazzIdAndUserId(classId, userId)
                .orElseThrow(() -> ProblemException.notFound(notFoundMsg));
        if (member.getRole() != ClassRole.INSTRUCTOR) {
            throw ProblemException.forbidden("Chỉ giảng viên phụ trách của lớp mới có quyền thực hiện thao tác này");
        }
    }

    private boolean requireStaffAndCheckCanDecide(UUID classId, UUID userId, boolean isAdmin, String notFoundMsg) {
        if (isAdmin) {
            return true;
        }
        ClassMemberEntity member = classMemberRepository.findByClazzIdAndUserId(classId, userId)
                .orElseThrow(() -> ProblemException.notFound(notFoundMsg));
        if (member.getRole() == ClassRole.STUDENT) {
            throw ProblemException.forbidden("Chỉ giảng viên và trợ giảng của lớp mới có quyền truy cập");
        }
        return member.getRole() == ClassRole.INSTRUCTOR;
    }

    private Map<UUID, ClassMemberEntity> memberMap(UUID classId) {
        return classMemberRepository.findByClazzIdAndRole(classId, ClassRole.STUDENT).stream()
                .filter(m -> m.getUserId() != null)
                .collect(Collectors.toMap(ClassMemberEntity::getUserId, Function.identity(), (a, b) -> a));
    }

    private CheatingSignalItem toSignalItem(CheatingSignalEntity s, ClassMemberEntity stu) {
        CheatingSignalItem item = new CheatingSignalItem(
                s.getId(),
                s.getExamId(),
                s.getUserId(),
                s.getAttemptId(),
                dev.crucible.learning.api.generated.model.CheatingSignalType.fromValue(s.getSignalType().name()),
                s.getEvidence(),
                s.getDetectedAt().atOffset(ZoneOffset.UTC)
        );
        if (stu != null) {
            item.setStudentIdNumber(stu.getStudentIdNumber());
            item.setFullName(stu.getFullName());
        }
        return item;
    }

    private IncidentReportItem toIncidentItem(IncidentReportEntity r, ClassMemberEntity stu) {
        IncidentReportItem item = new IncidentReportItem(
                r.getId(),
                r.getExamId(),
                r.getUserId(),
                r.getAttemptId(),
                dev.crucible.learning.api.generated.model.IncidentStatus.fromValue(r.getStatus().name()),
                r.getCreatedAt().atOffset(ZoneOffset.UTC)
        );
        if (stu != null) {
            item.setStudentIdNumber(stu.getStudentIdNumber());
            item.setFullName(stu.getFullName());
        }
        item.setCheatingSignalId(r.getCheatingSignalId());
        if (r.getProposedConclusion() != null) {
            item.setProposedConclusion(dev.crucible.learning.api.generated.model.IncidentConclusion.fromValue(r.getProposedConclusion().name()));
        }
        item.setProposedReason(r.getProposedReason());
        item.setProposedBy(r.getProposedBy());
        if (r.getConclusion() != null) {
            item.setConclusion(dev.crucible.learning.api.generated.model.IncidentConclusion.fromValue(r.getConclusion().name()));
        }
        item.setReason(r.getReason());
        item.setPreviousScore(r.getPreviousScore());
        item.setDecidedBy(r.getDecidedBy());
        if (r.getDecidedAt() != null) {
            item.setDecidedAt(r.getDecidedAt().atOffset(ZoneOffset.UTC));
        }
        return item;
    }

    private RegradeRequestItem toRegradeItem(RegradeRequestEntity r, ClassMemberEntity stu) {
        RegradeRequestItem item = new RegradeRequestItem(
                r.getId(),
                r.getExamId(),
                r.getAttemptId(),
                r.getUserId(),
                r.getStudentReason(),
                dev.crucible.learning.api.generated.model.RegradeStatus.fromValue(r.getStatus().name()),
                r.getCreatedAt().atOffset(ZoneOffset.UTC)
        );
        if (stu != null) {
            item.setStudentIdNumber(stu.getStudentIdNumber());
            item.setFullName(stu.getFullName());
        }
        item.setStepId(r.getStepId());
        item.setTaComment(r.getTaComment());
        item.setTaUserId(r.getTaUserId());
        item.setOldScore(r.getOldScore());
        item.setNewScore(r.getNewScore());
        item.setDecisionReason(r.getDecisionReason());
        item.setResolvedBy(r.getResolvedBy());
        if (r.getResolvedAt() != null) {
            item.setResolvedAt(r.getResolvedAt().atOffset(ZoneOffset.UTC));
        }
        return item;
    }
}
