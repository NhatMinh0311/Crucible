package dev.crucible.learning.api;

import dev.crucible.learning.api.generated.GradebookApi;
import dev.crucible.learning.api.generated.model.ClassGradebookResponse;
import dev.crucible.learning.application.GradebookService;
import dev.crucible.learning.infrastructure.security.UserContext;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RestController;

import java.nio.charset.StandardCharsets;
import java.util.UUID;

/**
 * Controller REST cho bảng điểm tổng hợp và xuất CSV (L10, SCR-30, Issue #48).
 */
@RestController
public class GradebookController implements GradebookApi {

    private final GradebookService gradebookService;
    private final UserContext userContext;

    public GradebookController(GradebookService gradebookService, UserContext userContext) {
        this.gradebookService = gradebookService;
        this.userContext = userContext;
    }

    @Override
    public ResponseEntity<ClassGradebookResponse> getClassGradebook(UUID classId) {
        UUID userId = userContext.requireUserId();
        boolean isAdmin = userContext.hasRole("ADMIN");
        return ResponseEntity.ok(gradebookService.getClassGradebook(classId, userId, isAdmin));
    }

    @Override
    public ResponseEntity<String> exportClassGradebookCsv(UUID classId) {
        UUID userId = userContext.requireUserId();
        boolean isAdmin = userContext.hasRole("ADMIN");
        String csv = gradebookService.exportClassGradebookCsv(classId, userId, isAdmin);
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(new MediaType("text", "csv", StandardCharsets.UTF_8));
        headers.setContentDisposition(ContentDisposition.attachment().filename("gradebook-" + classId + ".csv").build());
        return ResponseEntity.ok().headers(headers).body(csv);
    }
}
