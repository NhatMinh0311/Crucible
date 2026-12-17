package dev.crucible.learning.api;

import dev.crucible.learning.api.generated.AssignmentsApi;
import dev.crucible.learning.api.generated.model.*;
import dev.crucible.learning.application.AssignmentService;
import dev.crucible.learning.infrastructure.security.UserContext;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

@RestController
public class AssignmentController implements AssignmentsApi {

    private final AssignmentService assignmentService;
    private final UserContext userContext;

    public AssignmentController(AssignmentService assignmentService, UserContext userContext) {
        this.assignmentService = assignmentService;
        this.userContext = userContext;
    }

    @Override
    public ResponseEntity<List<AssignmentItem>> listClassAssignments(UUID classId) {
        UUID userId = userContext.requireUserId();
        boolean isAdmin = userContext.hasRole("ADMIN");
        return ResponseEntity.ok(assignmentService.listClassAssignments(classId, userId, isAdmin));
    }

    @Override
    public ResponseEntity<AssignmentMutationResponse> createClassAssignment(UUID classId,
                                                                            CreateAssignmentRequest createAssignmentRequest) {
        UUID userId = userContext.requireUserId();
        boolean isAdmin = userContext.hasRole("ADMIN");
        AssignmentMutationResponse result = assignmentService.createClassAssignment(classId, createAssignmentRequest, userId, isAdmin);
        HttpStatus status = Boolean.TRUE.equals(result.getSaved()) ? HttpStatus.CREATED : HttpStatus.ACCEPTED;
        return ResponseEntity.status(status).body(result);
    }

    @Override
    public ResponseEntity<AssignmentMutationResponse> updateAssignment(UUID assignmentId,
                                                                       UpdateAssignmentRequest updateAssignmentRequest) {
        UUID userId = userContext.requireUserId();
        boolean isAdmin = userContext.hasRole("ADMIN");
        AssignmentMutationResponse result = assignmentService.updateAssignment(assignmentId, updateAssignmentRequest, userId, isAdmin);
        HttpStatus status = Boolean.TRUE.equals(result.getSaved()) ? HttpStatus.OK : HttpStatus.ACCEPTED;
        return ResponseEntity.status(status).body(result);
    }

    @Override
    public ResponseEntity<AssignmentExtensionItem> grantAssignmentExtension(UUID assignmentId,
                                                                            GrantAssignmentExtensionRequest grantAssignmentExtensionRequest) {
        UUID userId = userContext.requireUserId();
        boolean isAdmin = userContext.hasRole("ADMIN");
        return ResponseEntity.ok(
                assignmentService.grantAssignmentExtension(assignmentId, grantAssignmentExtensionRequest, userId, isAdmin)
        );
    }

    @Override
    public ResponseEntity<AssignmentAttemptResponse> startAssignmentAttempt(UUID assignmentId, UUID idempotencyKey) {
        UUID userId = userContext.requireUserId();
        boolean isAdmin = userContext.hasRole("ADMIN");
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(assignmentService.startAssignmentAttempt(assignmentId, userId, isAdmin, idempotencyKey));
    }
}
