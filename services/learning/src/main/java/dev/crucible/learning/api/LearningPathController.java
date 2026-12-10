package dev.crucible.learning.api;

import dev.crucible.learning.api.generated.LearningPathsApi;
import dev.crucible.learning.api.generated.model.LearningAttemptResponse;
import dev.crucible.learning.api.generated.model.LearningPathResponse;
import dev.crucible.learning.api.generated.model.PublishedLabSummary;
import dev.crucible.learning.api.generated.model.SaveLearningPathRequest;
import dev.crucible.learning.application.LearningPathService;
import dev.crucible.learning.infrastructure.security.UserContext;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

@RestController
public class LearningPathController implements LearningPathsApi {

    private final LearningPathService learningPathService;
    private final UserContext userContext;

    public LearningPathController(LearningPathService learningPathService, UserContext userContext) {
        this.learningPathService = learningPathService;
        this.userContext = userContext;
    }

    @Override
    public ResponseEntity<LearningPathResponse> getClassLearningPath(UUID classId) {
        UUID userId = userContext.requireUserId();
        boolean isAdmin = userContext.hasRole("ADMIN");
        return ResponseEntity.ok(learningPathService.getClassLearningPath(classId, userId, isAdmin));
    }

    @Override
    public ResponseEntity<LearningPathResponse> putClassLearningPath(UUID classId, SaveLearningPathRequest saveLearningPathRequest) {
        UUID userId = userContext.requireUserId();
        boolean isAdmin = userContext.hasRole("ADMIN");
        return ResponseEntity.ok(learningPathService.saveClassLearningPath(classId, saveLearningPathRequest, userId, isAdmin));
    }

    @Override
    public ResponseEntity<LearningAttemptResponse> startLearningPathAttempt(UUID itemId, UUID idempotencyKey) {
        UUID userId = userContext.requireUserId();
        boolean isAdmin = userContext.hasRole("ADMIN");
        LearningAttemptResponse created = learningPathService.startLearningPathAttempt(
                itemId, userId, isAdmin, idempotencyKey
        );
        return ResponseEntity.status(HttpStatus.CREATED).body(created);
    }

    @Override
    public ResponseEntity<List<PublishedLabSummary>> listAvailableLabs() {
        userContext.requireUserId();
        return ResponseEntity.ok(learningPathService.listAvailableLabs());
    }
}
