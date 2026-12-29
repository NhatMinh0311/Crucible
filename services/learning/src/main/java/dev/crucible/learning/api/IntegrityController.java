package dev.crucible.learning.api;

import dev.crucible.learning.api.generated.IntegrityApi;
import dev.crucible.learning.api.generated.model.*;
import dev.crucible.learning.application.IntegrityAndRegradeService;
import dev.crucible.learning.infrastructure.security.UserContext;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

/**
 * Controller REST cho công bố điểm, tín hiệu gian lận, biên bản xử lý và phúc khảo (Issue #48).
 */
@RestController
public class IntegrityController implements IntegrityApi {

    private final IntegrityAndRegradeService integrityService;
    private final UserContext userContext;

    public IntegrityController(IntegrityAndRegradeService integrityService, UserContext userContext) {
        this.integrityService = integrityService;
        this.userContext = userContext;
    }

    @Override
    public ResponseEntity<ExamItem> publishExam(UUID examId) {
        UUID userId = userContext.requireUserId();
        boolean isAdmin = userContext.hasRole("ADMIN");
        return ResponseEntity.ok(integrityService.publishExam(examId, userId, isAdmin));
    }

    @Override
    public ResponseEntity<ExamCheatingOverviewResponse> getExamCheatingOverview(UUID examId) {
        UUID userId = userContext.requireUserId();
        boolean isAdmin = userContext.hasRole("ADMIN");
        return ResponseEntity.ok(integrityService.getExamCheatingOverview(examId, userId, isAdmin));
    }

    @Override
    public ResponseEntity<IncidentReportItem> createIncidentReport(
            UUID examId, CreateIncidentReportRequest createIncidentReportRequest) {
        UUID userId = userContext.requireUserId();
        boolean isAdmin = userContext.hasRole("ADMIN");
        IncidentReportItem created = integrityService.createIncidentReport(
                examId, createIncidentReportRequest, userId, isAdmin
        );
        return ResponseEntity.status(HttpStatus.CREATED).body(created);
    }

    @Override
    public ResponseEntity<IncidentReportItem> decideIncidentReport(
            UUID reportId, DecideIncidentReportRequest decideIncidentReportRequest) {
        UUID userId = userContext.requireUserId();
        boolean isAdmin = userContext.hasRole("ADMIN");
        return ResponseEntity.ok(integrityService.decideIncidentReport(
                reportId, decideIncidentReportRequest, userId, isAdmin
        ));
    }

    @Override
    public ResponseEntity<List<RegradeRequestItem>> listExamRegradeRequests(UUID examId) {
        UUID userId = userContext.requireUserId();
        boolean isAdmin = userContext.hasRole("ADMIN");
        return ResponseEntity.ok(integrityService.listExamRegradeRequests(examId, userId, isAdmin));
    }

    @Override
    public ResponseEntity<RegradeRequestItem> createRegradeRequest(
            UUID examId, CreateRegradeRequest createRegradeRequest) {
        UUID userId = userContext.requireUserId();
        boolean isAdmin = userContext.hasRole("ADMIN");
        RegradeRequestItem created = integrityService.createRegradeRequest(
                examId, createRegradeRequest, userId, isAdmin
        );
        return ResponseEntity.status(HttpStatus.CREATED).body(created);
    }

    @Override
    public ResponseEntity<RegradeRequestItem> updateRegradeRequest(
            UUID requestId, UpdateRegradeRequest updateRegradeRequest) {
        UUID userId = userContext.requireUserId();
        boolean isAdmin = userContext.hasRole("ADMIN");
        return ResponseEntity.ok(integrityService.updateRegradeRequest(
                requestId, updateRegradeRequest, userId, isAdmin
        ));
    }
}
