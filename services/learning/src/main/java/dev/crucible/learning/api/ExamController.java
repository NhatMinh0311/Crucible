package dev.crucible.learning.api;

import dev.crucible.learning.api.generated.ExamsApi;
import dev.crucible.learning.api.generated.model.*;
import dev.crucible.learning.application.ExamMonitoringService;
import dev.crucible.learning.application.ExamParticipationService;
import dev.crucible.learning.application.ExamSchedulingService;
import dev.crucible.learning.infrastructure.security.UserContext;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

/**
 * Controller REST cho kỳ thi đồng loạt, đặt trước tài nguyên, phòng chờ, vào thi, nộp bài và cộng giờ
 * (L04–L06, L16, Issue #45).
 */
@RestController
public class ExamController implements ExamsApi {

    private final ExamSchedulingService schedulingService;
    private final ExamParticipationService participationService;
    private final ExamMonitoringService monitoringService;
    private final UserContext userContext;

    public ExamController(ExamSchedulingService schedulingService,
                          ExamParticipationService participationService,
                          ExamMonitoringService monitoringService,
                          UserContext userContext) {
        this.schedulingService = schedulingService;
        this.participationService = participationService;
        this.monitoringService = monitoringService;
        this.userContext = userContext;
    }

    @Override
    public ResponseEntity<List<ExamItem>> listClassExams(UUID classId) {
        UUID userId = userContext.requireUserId();
        boolean isAdmin = userContext.hasRole("ADMIN");
        return ResponseEntity.ok(schedulingService.listClassExams(classId, userId, isAdmin));
    }

    @Override
    public ResponseEntity<ExamItem> createClassExam(UUID classId, CreateExamRequest createExamRequest) {
        UUID userId = userContext.requireUserId();
        boolean isAdmin = userContext.hasRole("ADMIN");
        ExamItem created = schedulingService.createClassExam(classId, createExamRequest, userId, isAdmin);
        return ResponseEntity.status(HttpStatus.CREATED).body(created);
    }

    @Override
    public ResponseEntity<ExamItem> getExam(UUID examId) {
        UUID userId = userContext.requireUserId();
        boolean isAdmin = userContext.hasRole("ADMIN");
        return ResponseEntity.ok(schedulingService.getExam(examId, userId, isAdmin));
    }

    @Override
    public ResponseEntity<ExamItem> updateExam(UUID examId, UpdateExamRequest updateExamRequest) {
        UUID userId = userContext.requireUserId();
        boolean isAdmin = userContext.hasRole("ADMIN");
        return ResponseEntity.ok(schedulingService.updateExam(examId, updateExamRequest, userId, isAdmin));
    }

    @Override
    public ResponseEntity<Void> cancelExam(UUID examId) {
        UUID userId = userContext.requireUserId();
        boolean isAdmin = userContext.hasRole("ADMIN");
        schedulingService.cancelExam(examId, userId, isAdmin);
        return ResponseEntity.noContent().build();
    }

    @Override
    public ResponseEntity<ExamItem> syncExamReservation(UUID examId) {
        UUID userId = userContext.requireUserId();
        boolean isAdmin = userContext.hasRole("ADMIN");
        return ResponseEntity.ok(schedulingService.syncExamReservation(examId, userId, isAdmin));
    }

    @Override
    public ResponseEntity<ExamConnectionCheckResponse> startExamConnectionCheck(UUID examId) {
        UUID userId = userContext.requireUserId();
        boolean isAdmin = userContext.hasRole("ADMIN");
        ExamConnectionCheckResponse resp = participationService.startConnectionCheck(examId, userId, isAdmin);
        return ResponseEntity.status(HttpStatus.CREATED).body(resp);
    }

    @Override
    public ResponseEntity<ExamAttemptResponse> startExamAttempt(UUID examId) {
        UUID userId = userContext.requireUserId();
        boolean isAdmin = userContext.hasRole("ADMIN");
        ExamAttemptResponse resp = participationService.startExamAttempt(examId, userId, isAdmin);
        return ResponseEntity.status(HttpStatus.CREATED).body(resp);
    }

    @Override
    public ResponseEntity<ExamAttemptResponse> submitExamAttempt(UUID examId) {
        UUID userId = userContext.requireUserId();
        boolean isAdmin = userContext.hasRole("ADMIN");
        return ResponseEntity.ok(participationService.submitExamAttempt(examId, userId, isAdmin));
    }

    @Override
    public ResponseEntity<List<ExamTimeAdjustmentItem>> listExamTimeAdjustments(UUID examId) {
        UUID userId = userContext.requireUserId();
        boolean isAdmin = userContext.hasRole("ADMIN");
        return ResponseEntity.ok(participationService.listExamTimeAdjustments(examId, userId, isAdmin));
    }

    @Override
    public ResponseEntity<ExamTimeAdjustmentItem> createExamTimeAdjustment(
            UUID examId, CreateExamTimeAdjustmentRequest createExamTimeAdjustmentRequest) {
        UUID userId = userContext.requireUserId();
        boolean isAdmin = userContext.hasRole("ADMIN");
        ExamTimeAdjustmentItem created = participationService.createExamTimeAdjustment(
                examId, createExamTimeAdjustmentRequest, userId, isAdmin
        );
        return ResponseEntity.status(HttpStatus.CREATED).body(created);
    }

    @Override
    public ResponseEntity<ExamTimeAdjustmentItem> decideExamTimeAdjustment(
            UUID adjustmentId, DecideExamTimeAdjustmentRequest decideExamTimeAdjustmentRequest) {
        UUID userId = userContext.requireUserId();
        boolean isAdmin = userContext.hasRole("ADMIN");
        return ResponseEntity.ok(participationService.decideExamTimeAdjustment(
                adjustmentId, decideExamTimeAdjustmentRequest, userId, isAdmin
        ));
    }

    @Override
    public ResponseEntity<ExamMonitorResponse> getExamMonitor(UUID examId) {
        UUID userId = userContext.requireUserId();
        boolean isAdmin = userContext.hasRole("ADMIN");
        return ResponseEntity.ok(monitoringService.getExamMonitor(examId, userId, isAdmin));
    }

    @Override
    public ResponseEntity<ExamViewTicketResponse> createExamParticipantViewTicket(UUID examId, UUID userId) {
        UUID viewerId = userContext.requireUserId();
        boolean isAdmin = userContext.hasRole("ADMIN");
        ExamViewTicketResponse resp = monitoringService.createViewTicket(examId, userId, viewerId, isAdmin);
        return ResponseEntity.status(HttpStatus.CREATED).body(resp);
    }

    @Override
    public ResponseEntity<AttemptRecordingResponse> getAttemptRecording(UUID attemptId) {
        UUID userId = userContext.requireUserId();
        boolean isAdmin = userContext.hasRole("ADMIN");
        return ResponseEntity.ok(monitoringService.getAttemptRecording(attemptId, userId, isAdmin));
    }
}
