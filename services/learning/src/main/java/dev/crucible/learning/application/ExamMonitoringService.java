package dev.crucible.learning.application;

import dev.crucible.learning.api.ProblemException;
import dev.crucible.learning.api.generated.model.AttemptRecordingResponse;
import dev.crucible.learning.api.generated.model.ExamMonitorParticipant;
import dev.crucible.learning.api.generated.model.ExamMonitorResponse;
import dev.crucible.learning.api.generated.model.ExamMonitorSummary;
import dev.crucible.learning.api.generated.model.ExamTimeAdjustmentItem;
import dev.crucible.learning.api.generated.model.ExamViewTicketResponse;
import dev.crucible.learning.domain.AttemptContextType;
import dev.crucible.learning.domain.ClassMemberEntity;
import dev.crucible.learning.domain.ClassRole;
import dev.crucible.learning.domain.ExamEntity;
import dev.crucible.learning.domain.ExamStatus;
import dev.crucible.learning.domain.ExamTimeAdjustmentEntity;
import dev.crucible.learning.domain.ExamTimeAdjustmentStatus;
import dev.crucible.learning.domain.LearningAttemptEntity;
import dev.crucible.learning.domain.LearningAttemptState;
import dev.crucible.learning.infrastructure.persistence.*;
import dev.crucible.learning.infrastructure.runtime.generated.SessionsApi;
import dev.crucible.learning.infrastructure.runtime.generated.TerminalApi;
import dev.crucible.learning.infrastructure.runtime.generated.model.CreateViewTicketRequest;
import dev.crucible.learning.infrastructure.runtime.generated.model.GetRecording200Response;
import dev.crucible.learning.infrastructure.runtime.generated.model.MachineName;
import dev.crucible.learning.infrastructure.runtime.generated.model.TerminalTicket;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;

import java.time.ZoneOffset;
import java.util.*;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Nghiệp vụ giám sát kỳ thi (SCR-27), cấp vé xem trực tiếp terminal và lấy đường dẫn bản ghi phiên (SCR-28)
 * theo L07, L08, AC-L2.5, AC-L2.6, AC-L2.9, AC-L2.10, BR-M3.11, BR-M3.14, BR-M3.15.
 */
@Service
public class ExamMonitoringService {

    private static final Logger log = LoggerFactory.getLogger(ExamMonitoringService.class);

    private static final String EXAM_NOT_FOUND_MESSAGE = "Không tìm thấy kỳ thi";
    private static final String ATTEMPT_NOT_FOUND_MESSAGE = "Không tìm thấy lượt làm bài";

    private final ExamRepository examRepository;
    private final ClassMemberRepository classMemberRepository;
    private final LearningAttemptRepository learningAttemptRepository;
    private final ExamTimeAdjustmentRepository examTimeAdjustmentRepository;
    private final CheatingSignalRepository cheatingSignalRepository;
    private final TerminalApi terminalApi;
    private final SessionsApi sessionsApi;

    public ExamMonitoringService(ExamRepository examRepository,
                                 ClassMemberRepository classMemberRepository,
                                 LearningAttemptRepository learningAttemptRepository,
                                 ExamTimeAdjustmentRepository examTimeAdjustmentRepository,
                                 TerminalApi terminalApi,
                                 SessionsApi sessionsApi) {
        this(examRepository, classMemberRepository, learningAttemptRepository,
                examTimeAdjustmentRepository, null, terminalApi, sessionsApi);
    }

    @Autowired
    public ExamMonitoringService(ExamRepository examRepository,
                                 ClassMemberRepository classMemberRepository,
                                 LearningAttemptRepository learningAttemptRepository,
                                 ExamTimeAdjustmentRepository examTimeAdjustmentRepository,
                                 CheatingSignalRepository cheatingSignalRepository,
                                 TerminalApi terminalApi,
                                 SessionsApi sessionsApi) {
        this.examRepository = examRepository;
        this.classMemberRepository = classMemberRepository;
        this.learningAttemptRepository = learningAttemptRepository;
        this.examTimeAdjustmentRepository = examTimeAdjustmentRepository;
        this.cheatingSignalRepository = cheatingSignalRepository;
        this.terminalApi = terminalApi;
        this.sessionsApi = sessionsApi;
    }

    /**
     * L07, AC-L2.6, AC-L2.10, BR-M3.14, BR-M3.15: Bảng giám sát kỳ thi thời gian thực cho giảng viên và trợ giảng.
     */
    @Transactional(readOnly = true)
    public ExamMonitorResponse getExamMonitor(UUID examId, UUID requestingUserId, boolean isAdmin) {
        ExamEntity exam = examRepository.findById(examId)
                .orElseThrow(() -> ProblemException.notFound(EXAM_NOT_FOUND_MESSAGE));

        boolean canManageExtraTime = isAdmin;
        if (!isAdmin) {
            ClassMemberEntity member = classMemberRepository.findByClazzIdAndUserId(exam.getClassId(), requestingUserId)
                    .orElseThrow(() -> ProblemException.notFound(EXAM_NOT_FOUND_MESSAGE));
            if (member.getRole() == ClassRole.STUDENT) {
                throw ProblemException.forbidden("Chỉ giảng viên và trợ giảng của lớp mới có quyền giám sát kỳ thi");
            }
            canManageExtraTime = member.getRole() == ClassRole.INSTRUCTOR;
        }

        List<ClassMemberEntity> students = classMemberRepository.findByClazzIdAndRole(exam.getClassId(), ClassRole.STUDENT);
        students = students.stream()
                .sorted(Comparator
                        .comparing((ClassMemberEntity m) -> m.getStudentIdNumber() != null ? m.getStudentIdNumber() : "")
                        .thenComparing(m -> m.getFullName() != null ? m.getFullName() : ""))
                .toList();

        Map<UUID, LearningAttemptEntity> attemptByUser = learningAttemptRepository
                .findByContextTypeAndContextIdIn(AttemptContextType.EXAM, List.of(examId)).stream()
                .collect(Collectors.toMap(
                        LearningAttemptEntity::getUserId,
                        Function.identity(),
                        (a, b) -> a.getAttemptNumber() >= b.getAttemptNumber() ? a : b
                ));

        List<ExamTimeAdjustmentItem> pendingAdjustments = examTimeAdjustmentRepository
                .findByExamIdOrderByCreatedAtDesc(examId).stream()
                .filter(adj -> adj.getStatus() == ExamTimeAdjustmentStatus.PENDING)
                .map(this::toTimeAdjustmentItem)
                .toList();

        Map<UUID, Long> signalCountByUser = cheatingSignalRepository != null
                ? cheatingSignalRepository.findByExamIdOrderByDetectedAtDesc(examId).stream()
                .collect(Collectors.groupingBy(dev.crucible.learning.domain.CheatingSignalEntity::getUserId, Collectors.counting()))
                : Map.of();

        int notStarted = 0;
        int active = 0;
        int lost = 0;
        int submitted = 0;
        int graded = 0;
        int cpuAlerts = 0;

        List<ExamMonitorParticipant> participants = new ArrayList<>(students.size());
        for (ClassMemberEntity stu : students) {
            LearningAttemptEntity attempt = stu.getUserId() != null ? attemptByUser.get(stu.getUserId()) : null;
            ExamMonitorParticipant.StateEnum state;
            if (attempt == null) {
                state = ExamMonitorParticipant.StateEnum.NOT_STARTED;
                notStarted++;
            } else {
                state = switch (attempt.getState()) {
                    case ACTIVE -> {
                        active++;
                        yield ExamMonitorParticipant.StateEnum.ACTIVE;
                    }
                    case LOST -> {
                        lost++;
                        yield ExamMonitorParticipant.StateEnum.LOST;
                    }
                    case SUBMITTED -> {
                        submitted++;
                        yield ExamMonitorParticipant.StateEnum.SUBMITTED;
                    }
                    case GRADED -> {
                        graded++;
                        yield ExamMonitorParticipant.StateEnum.GRADED;
                    }
                };
            }
            if (attempt != null && attempt.getCpuAlertAt() != null) {
                cpuAlerts++;
            }

            int signalCount = stu.getUserId() != null ? signalCountByUser.getOrDefault(stu.getUserId(), 0L).intValue() : 0;
            ExamMonitorParticipant p = new ExamMonitorParticipant(
                    stu.getId(),
                    stu.getFullName(),
                    stu.getEmail(),
                    state,
                    attempt != null ? attempt.getStepsPassed() : 0,
                    attempt != null ? attempt.getStepsTotal() : 0,
                    attempt != null ? attempt.getAutoCompensatedSeconds() : 0,
                    attempt != null ? attempt.getExtraTimeMinutes() : 0,
                    attempt != null && attempt.isRecordingAvailable(),
                    signalCount
            );
            p.setUserId(stu.getUserId());
            p.setStudentIdNumber(stu.getStudentIdNumber());
            if (attempt != null) {
                p.setAttemptId(attempt.getAttemptId());
                p.setSessionId(attempt.getSessionId());
                p.setRawScore(attempt.getRawScore());
                p.setMaxScore(attempt.getMaxScore());
                p.setFinalScore(attempt.getFinalScore());
                if (attempt.getStartedAt() != null) {
                    p.setStartedAt(attempt.getStartedAt().atOffset(ZoneOffset.UTC));
                }
                if (attempt.getLastStepCheckedAt() != null) {
                    p.setLastStepCheckedAt(attempt.getLastStepCheckedAt().atOffset(ZoneOffset.UTC));
                }
                if (attempt.getSubmittedAt() != null) {
                    p.setSubmittedAt(attempt.getSubmittedAt().atOffset(ZoneOffset.UTC));
                }
                if (attempt.getEffectiveDeadline() != null) {
                    p.setEffectiveDeadline(attempt.getEffectiveDeadline().atOffset(ZoneOffset.UTC));
                }
                if (attempt.getCpuAlertAt() != null) {
                    p.setCpuAlertAt(attempt.getCpuAlertAt().atOffset(ZoneOffset.UTC));
                }
                p.setCpuRatio(attempt.getCpuRatio());
            }
            participants.add(p);
        }

        ExamMonitorSummary summary = new ExamMonitorSummary(
                students.size(),
                notStarted,
                active,
                lost,
                submitted,
                graded,
                cpuAlerts,
                pendingAdjustments.size()
        );

        return new ExamMonitorResponse(
                exam.getId(),
                exam.getClassId(),
                exam.getTitle(),
                ExamMonitorResponse.StatusEnum.fromValue(exam.getStatus().name()),
                exam.getStartTime().atOffset(ZoneOffset.UTC),
                exam.getEndTime().atOffset(ZoneOffset.UTC),
                exam.getEntryDeadline().atOffset(ZoneOffset.UTC),
                ExamMonitorResponse.FeedbackModeEnum.fromValue(exam.getFeedbackMode().name()),
                exam.getAutoCompensationMaxMinutes(),
                exam.getExtraTimeMaxMinutes(),
                canManageExtraTime,
                summary,
                participants,
                pendingAdjustments
        );
    }

    /**
     * L07, AC-L2.5, BR-M3.11: Cấp vé xem trực tiếp terminal chỉ đọc từ M1 cho giảng viên/trợ giảng.
     * Lưu ý bảo mật (CR-DOC-05 / AGENTS.md): tuyệt đối không ghi nội dung vé terminal vào log.
     */
    public ExamViewTicketResponse createViewTicket(UUID examId, UUID participantUserId, UUID viewerUserId, boolean isAdmin) {
        ExamEntity exam = examRepository.findById(examId)
                .orElseThrow(() -> ProblemException.notFound(EXAM_NOT_FOUND_MESSAGE));

        if (!isAdmin) {
            ClassMemberEntity member = classMemberRepository.findByClazzIdAndUserId(exam.getClassId(), viewerUserId)
                    .orElseThrow(() -> ProblemException.notFound(EXAM_NOT_FOUND_MESSAGE));
            if (member.getRole() == ClassRole.STUDENT) {
                throw ProblemException.forbidden("Chỉ giảng viên và trợ giảng của lớp mới có quyền xem trực tiếp terminal");
            }
        }

        LearningAttemptEntity attempt = learningAttemptRepository
                .findFirstByContextTypeAndContextIdAndUserIdOrderByAttemptNumberDesc(
                        AttemptContextType.EXAM, examId, participantUserId
                )
                .orElseThrow(() -> ProblemException.conflict("SESSION_NOT_ACTIVE", "Thí sinh chưa có phiên thi đang hoạt động"));

        if ((attempt.getState() != LearningAttemptState.ACTIVE && attempt.getState() != LearningAttemptState.LOST)
                || attempt.getSessionId() == null) {
            throw ProblemException.conflict("SESSION_NOT_ACTIVE", "Phiên thi của thí sinh không còn hoạt động để xem trực tiếp");
        }

        TerminalTicket ticket;
        try {
            ResponseEntity<TerminalTicket> resp = terminalApi.createViewTicket(
                    attempt.getSessionId(),
                    new CreateViewTicketRequest(viewerUserId),
                    MachineName.MAIN
            );
            ticket = resp != null ? resp.getBody() : null;
        } catch (RestClientResponseException ex) {
            if (ex.getStatusCode().value() == 404) {
                throw ProblemException.conflict("SESSION_NOT_ACTIVE", "Phiên thi không còn tồn tại trên máy phiên");
            }
            log.warn("runtime-api createViewTicket failed for sessionId={} status={}",
                    attempt.getSessionId(), ex.getStatusCode().value());
            throw new ProblemException(HttpStatus.INTERNAL_SERVER_ERROR, "INTERNAL",
                    "Không thể lấy vé xem trực tiếp từ dịch vụ phiên");
        } catch (RestClientException ex) {
            log.warn("runtime-api createViewTicket unreachable for sessionId={}", attempt.getSessionId());
            throw new ProblemException(HttpStatus.INTERNAL_SERVER_ERROR, "INTERNAL",
                    "Không thể kết nối dịch vụ phiên để lấy vé xem trực tiếp");
        }

        if (ticket == null || ticket.getTicket() == null || ticket.getUrl() == null || ticket.getExpiresAt() == null) {
            throw new ProblemException(HttpStatus.INTERNAL_SERVER_ERROR, "INTERNAL",
                    "Phản hồi cấp vé xem trực tiếp từ dịch vụ phiên không hợp lệ");
        }

        log.info("Issued read-only view ticket for examId={} attemptId={} viewerUserId={}",
                examId, attempt.getAttemptId(), viewerUserId);

        return new ExamViewTicketResponse(
                ticket.getTicket(),
                ticket.getUrl(),
                ticket.getExpiresAt(),
                attempt.getSessionId(),
                attempt.getAttemptId()
        );
    }

    /**
     * L08, AC-L2.5, AC-L2.9, BR-M3.11: Lấy đường dẫn tải bản ghi asciicast từ M1 theo quy tắc phân quyền.
     */
    public AttemptRecordingResponse getAttemptRecording(UUID attemptId, UUID requestingUserId, boolean isAdmin) {
        LearningAttemptEntity attempt = learningAttemptRepository.findById(attemptId)
                .orElseThrow(() -> ProblemException.notFound(ATTEMPT_NOT_FOUND_MESSAGE));

        if (!isAdmin) {
            ClassMemberEntity member = classMemberRepository.findByClazzIdAndUserId(attempt.getClassId(), requestingUserId)
                    .orElseThrow(() -> ProblemException.notFound(ATTEMPT_NOT_FOUND_MESSAGE));

            if (member.getRole() == ClassRole.STUDENT) {
                if (!requestingUserId.equals(attempt.getUserId())) {
                    throw ProblemException.forbidden("Sinh viên chỉ được xem bản ghi phiên của chính mình");
                }
                if (attempt.getContextType() == AttemptContextType.EXAM) {
                    ExamEntity exam = examRepository.findById(attempt.getContextId())
                            .orElseThrow(() -> ProblemException.notFound(ATTEMPT_NOT_FOUND_MESSAGE));
                    if (exam.getStatus() != ExamStatus.PUBLISHED) {
                        throw ProblemException.forbidden("Chỉ được xem bản ghi phiên thi sau khi kỳ thi đã công bố điểm");
                    }
                }
            }
        }

        if (attempt.getSessionId() == null) {
            throw ProblemException.notFound("Bản ghi phiên chưa sẵn sàng");
        }

        GetRecording200Response recording;
        try {
            ResponseEntity<GetRecording200Response> resp = sessionsApi.getRecording(attempt.getSessionId());
            recording = resp != null ? resp.getBody() : null;
        } catch (RestClientResponseException ex) {
            if (ex.getStatusCode().value() == 404) {
                throw ProblemException.notFound("Bản ghi phiên không tồn tại hoặc đã hết hạn lưu giữ");
            }
            log.warn("runtime-api getRecording failed for sessionId={} status={}",
                    attempt.getSessionId(), ex.getStatusCode().value());
            throw new ProblemException(HttpStatus.INTERNAL_SERVER_ERROR, "INTERNAL",
                    "Không thể lấy đường dẫn bản ghi từ dịch vụ phiên");
        } catch (RestClientException ex) {
            log.warn("runtime-api getRecording unreachable for sessionId={}", attempt.getSessionId());
            throw new ProblemException(HttpStatus.INTERNAL_SERVER_ERROR, "INTERNAL",
                    "Không thể kết nối dịch vụ phiên để lấy bản ghi");
        }

        if (recording == null || recording.getUrl() == null || recording.getExpiresAt() == null) {
            throw new ProblemException(HttpStatus.INTERNAL_SERVER_ERROR, "INTERNAL",
                    "Phản hồi bản ghi từ dịch vụ phiên không hợp lệ");
        }

        return new AttemptRecordingResponse(
                recording.getUrl(),
                recording.getExpiresAt(),
                recording.getDurationSeconds() != null ? recording.getDurationSeconds() : 0,
                attempt.getSessionId(),
                attempt.getAttemptId()
        );
    }

    private ExamTimeAdjustmentItem toTimeAdjustmentItem(ExamTimeAdjustmentEntity adj) {
        ExamTimeAdjustmentItem item = new ExamTimeAdjustmentItem(
                adj.getId(),
                adj.getExamId(),
                adj.getUserId(),
                dev.crucible.learning.api.generated.model.ExamTimeAdjustmentType.fromValue(adj.getAdjustmentType().name()),
                dev.crucible.learning.api.generated.model.ExamTimeAdjustmentStatus.fromValue(adj.getStatus().name()),
                adj.getMinutes(),
                adj.getDurationSeconds(),
                adj.getReason(),
                adj.getCreatedAt().atOffset(ZoneOffset.UTC)
        );
        item.setProposedBy(adj.getProposedBy());
        item.setApprovedBy(adj.getApprovedBy());
        if (adj.getDecidedAt() != null) {
            item.setDecidedAt(adj.getDecidedAt().atOffset(ZoneOffset.UTC));
        }
        return item;
    }
}
