package dev.crucible.learning.application;

import com.sun.net.httpserver.HttpServer;
import dev.crucible.learning.api.ProblemException;
import dev.crucible.learning.api.generated.model.LearningAttemptResponse;
import dev.crucible.learning.api.generated.model.LearningPathResponse;
import dev.crucible.learning.api.generated.model.SaveLearningPathItemInput;
import dev.crucible.learning.api.generated.model.SaveLearningPathRequest;
import dev.crucible.learning.domain.*;
import dev.crucible.learning.infrastructure.content.generated.AttemptsApi;
import dev.crucible.learning.infrastructure.content.generated.LabsApi;
import dev.crucible.learning.infrastructure.persistence.*;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.support.RestClientAdapter;
import org.springframework.web.service.invoker.HttpServiceProxyFactory;

import java.io.IOException;
import java.io.OutputStream;
import java.math.BigDecimal;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class LearningPathServiceTest {

    @Mock
    private ClassRepository classRepository;

    @Mock
    private ClassMemberRepository classMemberRepository;

    @Mock
    private LearningPathRepository learningPathRepository;

    @Mock
    private LearningPathItemRepository learningPathItemRepository;

    @Mock
    private LearningAttemptRepository learningAttemptRepository;

    @Mock
    private PublishedLabRepository publishedLabRepository;

    private HttpServer mockContentServer;
    private final AtomicReference<String> lastCreateAttemptBody = new AtomicReference<>();
    private final AtomicReference<String> lastIdempotencyKeyHeader = new AtomicReference<>();
    private final AtomicInteger mockAttemptStatus = new AtomicInteger(201);
    private final AtomicReference<String> mockAttemptResponseBody = new AtomicReference<>();
    private final AtomicInteger mockLabSummaryStatus = new AtomicInteger(404);
    private final AtomicReference<String> mockLabSummaryBody = new AtomicReference<>("{\"code\":\"NOT_FOUND\"}");

    private LearningPathService learningPathService;

    private UUID classId;
    private UUID instructorId;
    private UUID studentId;
    private UUID lab1Id;
    private UUID lab2Id;
    private ClassEntity clazz;

    @BeforeEach
    void setUp() throws IOException {
        classId = UUID.randomUUID();
        instructorId = UUID.randomUUID();
        studentId = UUID.randomUUID();
        lab1Id = UUID.randomUUID();
        lab2Id = UUID.randomUUID();

        clazz = new ClassEntity("IT4060", "Hệ điều hành", "2026.1", instructorId, 1200, 30);
        clazz.setId(classId);

        UUID defaultAttemptId = UUID.randomUUID();
        UUID defaultSessionId = UUID.randomUUID();
        UUID defaultVersionId = UUID.randomUUID();
        mockAttemptResponseBody.set(String.format("""
                {
                  "id": "%s",
                  "labId": "%s",
                  "versionId": "%s",
                  "userId": "%s",
                  "context": { "type": "PRACTICE", "ref": "track:test" },
                  "state": "IN_PROGRESS",
                  "sessionId": "%s",
                  "score": 0,
                  "maxScore": 100,
                  "steps": [],
                  "createdAt": "2026-11-22T00:00:00Z"
                }
                """, defaultAttemptId, lab1Id, defaultVersionId, studentId, defaultSessionId));

        mockContentServer = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        mockContentServer.createContext("/v1/attempts", exchange -> {
            lastIdempotencyKeyHeader.set(exchange.getRequestHeaders().getFirst("Idempotency-Key"));
            lastCreateAttemptBody.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            int status = mockAttemptStatus.get();
            byte[] respBytes = mockAttemptResponseBody.get().getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", status >= 400 ? "application/problem+json" : "application/json");
            exchange.sendResponseHeaders(status, respBytes.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(respBytes);
            }
        });
        mockContentServer.createContext("/v1/labs", exchange -> {
            int status = mockLabSummaryStatus.get();
            byte[] respBytes = mockLabSummaryBody.get().getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", status >= 400 ? "application/problem+json" : "application/json");
            exchange.sendResponseHeaders(status, respBytes.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(respBytes);
            }
        });
        mockContentServer.start();

        String baseUrl = "http://127.0.0.1:" + mockContentServer.getAddress().getPort();
        RestClient restClient = RestClient.builder().baseUrl(baseUrl).build();
        HttpServiceProxyFactory factory = HttpServiceProxyFactory.builderFor(RestClientAdapter.create(restClient)).build();
        AttemptsApi attemptsApi = factory.createClient(AttemptsApi.class);
        LabsApi labsApi = factory.createClient(LabsApi.class);

        learningPathService = new LearningPathService(
                classRepository,
                classMemberRepository,
                learningPathRepository,
                learningPathItemRepository,
                learningAttemptRepository,
                publishedLabRepository,
                attemptsApi,
                labsApi
        );
    }

    @AfterEach
    void tearDown() {
        if (mockContentServer != null) {
            mockContentServer.stop(0);
        }
    }

    @Test
    @DisplayName("L02: Giảng viên lưu lộ trình gồm 2 chặng, tự động thiết lập quan hệ tiên quyết theo thứ tự")
    void saveClassLearningPath_setsSequentialPrerequisites() {
        ClassMemberEntity instructorMember = new ClassMemberEntity(
                clazz, instructorId, ClassRole.INSTRUCTOR, null, "GV", "gv@hust.edu.vn");

        PublishedLabEntity lab1Meta = new PublishedLabEntity(UUID.randomUUID(), lab1Id, 1, "linux-1", "Bài 1", BigDecimal.valueOf(100), 4, "img", "small", Instant.now());
        PublishedLabEntity lab2Meta = new PublishedLabEntity(UUID.randomUUID(), lab2Id, 1, "linux-2", "Bài 2", BigDecimal.valueOf(100), 5, "img", "small", Instant.now());

        when(classRepository.findById(classId)).thenReturn(Optional.of(clazz));
        when(classMemberRepository.findByClazzIdAndUserId(classId, instructorId)).thenReturn(Optional.of(instructorMember));
        when(learningPathRepository.findByClassId(classId)).thenReturn(Optional.empty());
        when(publishedLabRepository.findFirstByLabIdOrderByVersionDesc(lab1Id)).thenReturn(Optional.of(lab1Meta));
        when(publishedLabRepository.findFirstByLabIdOrderByVersionDesc(lab2Id)).thenReturn(Optional.of(lab2Meta));
        when(publishedLabRepository.findByLabIdInOrderByVersionDesc(any())).thenReturn(List.of(lab1Meta, lab2Meta));
        when(learningPathRepository.saveAndFlush(any(LearningPathEntity.class))).thenAnswer(inv -> inv.getArgument(0));
        when(classMemberRepository.countByClazzIdAndRole(classId, ClassRole.STUDENT)).thenReturn(1L);
        when(classMemberRepository.findUserIdsByClazzIdAndRole(classId, ClassRole.STUDENT)).thenReturn(List.of(studentId));

        SaveLearningPathRequest req = new SaveLearningPathRequest(
                "Lộ trình Linux cơ bản",
                List.of(
                        new SaveLearningPathItemInput(lab1Id, BigDecimal.valueOf(70)),
                        new SaveLearningPathItemInput(lab2Id, BigDecimal.valueOf(80))
                )
        ).description("Làm lần lượt từ bài 1 đến bài 2");

        LearningPathResponse resp = learningPathService.saveClassLearningPath(classId, req, instructorId, false);

        assertThat(resp.getTitle()).isEqualTo("Lộ trình Linux cơ bản");
        assertThat(resp.getItems()).hasSize(2);
        assertThat(resp.getItems().get(0).getPrerequisiteItemId()).isNull();
        assertThat(resp.getItems().get(0).getUnlocked()).isTrue();
        assertThat(resp.getItems().get(1).getPrerequisiteItemId()).isEqualTo(resp.getItems().get(0).getId());
        assertThat(resp.getItems().get(1).getUnlocked()).isFalse();
    }

    @Test
    @DisplayName("L02: Cập nhật lộ trình giữ nguyên itemId của các bài lab cũ để bảo toàn tiến độ sinh viên")
    void saveClassLearningPath_updatePreservesExistingItemIds() {
        ClassMemberEntity instructorMember = new ClassMemberEntity(
                clazz, instructorId, ClassRole.INSTRUCTOR, null, "GV", "gv@hust.edu.vn");

        LearningPathEntity existingPath = new LearningPathEntity(classId, "Lộ trình cũ", null);
        LearningPathItemEntity existingItem1 = new LearningPathItemEntity(existingPath, lab1Id, 1, BigDecimal.valueOf(70), null);
        UUID originalItem1Id = existingItem1.getId();
        existingPath.addItem(existingItem1);

        UUID lab3Id = UUID.randomUUID();
        when(classRepository.findById(classId)).thenReturn(Optional.of(clazz));
        when(classMemberRepository.findByClazzIdAndUserId(classId, instructorId)).thenReturn(Optional.of(instructorMember));
        when(learningPathRepository.findByClassId(classId)).thenReturn(Optional.of(existingPath));
        when(publishedLabRepository.findFirstByLabIdOrderByVersionDesc(any())).thenReturn(Optional.of(
                new PublishedLabEntity(UUID.randomUUID(), lab1Id, 1, "linux-1", "Bài 1", BigDecimal.valueOf(100), 4, "img", "small", Instant.now())
        ));
        when(publishedLabRepository.findByLabIdInOrderByVersionDesc(any())).thenReturn(List.of());
        when(learningPathRepository.saveAndFlush(any(LearningPathEntity.class))).thenAnswer(inv -> inv.getArgument(0));
        when(classMemberRepository.countByClazzIdAndRole(classId, ClassRole.STUDENT)).thenReturn(1L);
        when(classMemberRepository.findUserIdsByClazzIdAndRole(classId, ClassRole.STUDENT)).thenReturn(List.of(studentId));

        SaveLearningPathRequest req = new SaveLearningPathRequest(
                "Lộ trình cập nhật",
                List.of(
                        new SaveLearningPathItemInput(lab1Id, BigDecimal.valueOf(75)),
                        new SaveLearningPathItemInput(lab3Id, BigDecimal.valueOf(80))
                )
        );

        LearningPathResponse resp = learningPathService.saveClassLearningPath(classId, req, instructorId, false);

        assertThat(resp.getItems()).hasSize(2);
        assertThat(resp.getItems().get(0).getId()).isEqualTo(originalItem1Id);
        assertThat(resp.getItems().get(0).getMinScore()).isEqualByComparingTo("75");
        assertThat(resp.getItems().get(1).getPrerequisiteItemId()).isEqualTo(originalItem1Id);
    }

    @Test
    @DisplayName("L02: Từ chối 400 VALIDATION_FAILED khi tiêu đề chỉ gồm khoảng trắng, quá 255 ký tự, trùng lab hoặc minScore ngoài khoảng")
    void saveClassLearningPath_invalidInputs_throw400() {
        ClassMemberEntity instructorMember = new ClassMemberEntity(
                clazz, instructorId, ClassRole.INSTRUCTOR, null, "GV", "gv@hust.edu.vn");
        when(classRepository.findById(classId)).thenReturn(Optional.of(clazz));
        when(classMemberRepository.findByClazzIdAndUserId(classId, instructorId)).thenReturn(Optional.of(instructorMember));

        assertThatThrownBy(() -> learningPathService.saveClassLearningPath(
                classId, new SaveLearningPathRequest("   ", List.of()), instructorId, false))
                .isInstanceOf(ProblemException.class)
                .satisfies(ex -> assertThat(((ProblemException) ex).getCode()).isEqualTo("VALIDATION_FAILED"));

        assertThatThrownBy(() -> learningPathService.saveClassLearningPath(
                classId, new SaveLearningPathRequest("A".repeat(256), List.of()), instructorId, false))
                .isInstanceOf(ProblemException.class)
                .satisfies(ex -> assertThat(((ProblemException) ex).getCode()).isEqualTo("VALIDATION_FAILED"));

        assertThatThrownBy(() -> learningPathService.saveClassLearningPath(
                classId, new SaveLearningPathRequest("Trùng bài", List.of(
                        new SaveLearningPathItemInput(lab1Id, BigDecimal.TEN),
                        new SaveLearningPathItemInput(lab1Id, BigDecimal.TEN)
                )), instructorId, false))
                .isInstanceOf(ProblemException.class)
                .satisfies(ex -> assertThat(((ProblemException) ex).getCode()).isEqualTo("VALIDATION_FAILED"));

        assertThatThrownBy(() -> learningPathService.saveClassLearningPath(
                classId, new SaveLearningPathRequest("Điểm vượt ngưỡng", List.of(
                        new SaveLearningPathItemInput(lab1Id, BigDecimal.valueOf(10001))
                )), instructorId, false))
                .isInstanceOf(ProblemException.class)
                .satisfies(ex -> assertThat(((ProblemException) ex).getCode()).isEqualTo("VALIDATION_FAILED"));
    }

    @Test
    @DisplayName("AC_L1_1 BR_M3_01: Sinh viên chưa đạt ngưỡng điểm bài tiên quyết bị từ chối với 403 PREREQUISITE_NOT_MET")
    void startLearningPathAttempt_whenPrerequisiteNotMet_throws403PrerequisiteNotMet_AC_L1_1() {
        LearningPathEntity path = new LearningPathEntity(classId, "Lộ trình", null);
        LearningPathItemEntity item1 = new LearningPathItemEntity(path, lab1Id, 1, BigDecimal.valueOf(70), null);
        LearningPathItemEntity item2 = new LearningPathItemEntity(path, lab2Id, 2, BigDecimal.valueOf(80), item1.getId());

        ClassMemberEntity studentMember = new ClassMemberEntity(
                clazz, studentId, ClassRole.STUDENT, "20220001", "SV", "sv@hust.edu.vn");

        LearningAttemptEntity lowScoreAttempt = new LearningAttemptEntity(
                UUID.randomUUID(), UUID.randomUUID(), studentId, classId,
                AttemptContextType.PRACTICE, "track:" + item1.getId(), item1.getId(), lab1Id, UUID.randomUUID(), 1
        );
        lowScoreAttempt.setState(LearningAttemptState.GRADED);
        lowScoreAttempt.setFinalScore(BigDecimal.valueOf(60));

        when(learningPathItemRepository.findById(item2.getId())).thenReturn(Optional.of(item2));
        when(classRepository.findById(classId)).thenReturn(Optional.of(clazz));
        when(classMemberRepository.findByClazzIdAndUserIdForUpdate(classId, studentId)).thenReturn(Optional.of(studentMember));
        when(learningPathItemRepository.findById(item1.getId())).thenReturn(Optional.of(item1));
        when(learningAttemptRepository.findByContextTypeAndContextIdAndUserId(AttemptContextType.PRACTICE, item1.getId(), studentId))
                .thenReturn(List.of(lowScoreAttempt));

        assertThatThrownBy(() -> learningPathService.startLearningPathAttempt(item2.getId(), studentId, false))
                .isInstanceOf(ProblemException.class)
                .satisfies(ex -> {
                    ProblemException pe = (ProblemException) ex;
                    assertThat(pe.getStatus()).isEqualTo(HttpStatus.FORBIDDEN);
                    assertThat(pe.getCode()).isEqualTo("PREREQUISITE_NOT_MET");
                });
    }

    @Test
    @DisplayName("AC_L1_1 BR_M3_01: Sinh viên đã đạt ngưỡng điểm bài tiên quyết gọi createAttempt sang M2 thành công")
    void startLearningPathAttempt_whenPrerequisiteMet_callsCreateAttemptOnM2_AC_L1_1() {
        LearningPathEntity path = new LearningPathEntity(classId, "Lộ trình", null);
        LearningPathItemEntity item1 = new LearningPathItemEntity(path, lab1Id, 1, BigDecimal.valueOf(70), null);
        LearningPathItemEntity item2 = new LearningPathItemEntity(path, lab2Id, 2, BigDecimal.valueOf(80), item1.getId());

        ClassMemberEntity studentMember = new ClassMemberEntity(
                clazz, studentId, ClassRole.STUDENT, "20220001", "SV", "sv@hust.edu.vn");

        LearningAttemptEntity passedAttempt = new LearningAttemptEntity(
                UUID.randomUUID(), UUID.randomUUID(), studentId, classId,
                AttemptContextType.PRACTICE, "track:" + item1.getId(), item1.getId(), lab1Id, UUID.randomUUID(), 1
        );
        passedAttempt.setState(LearningAttemptState.GRADED);
        passedAttempt.setFinalScore(BigDecimal.valueOf(75));

        when(learningPathItemRepository.findById(item2.getId())).thenReturn(Optional.of(item2));
        when(classRepository.findById(classId)).thenReturn(Optional.of(clazz));
        when(classMemberRepository.findByClazzIdAndUserIdForUpdate(classId, studentId)).thenReturn(Optional.of(studentMember));
        when(learningPathItemRepository.findById(item1.getId())).thenReturn(Optional.of(item1));
        when(learningAttemptRepository.findByContextTypeAndContextIdAndUserId(AttemptContextType.PRACTICE, item1.getId(), studentId))
                .thenReturn(List.of(passedAttempt));
        when(learningAttemptRepository.findMaxAttemptNumber(AttemptContextType.PRACTICE, item2.getId(), studentId))
                .thenReturn(0);
        when(learningAttemptRepository.save(any(LearningAttemptEntity.class))).thenAnswer(inv -> inv.getArgument(0));

        LearningAttemptResponse resp = learningPathService.startLearningPathAttempt(item2.getId(), studentId, false);

        assertThat(resp.getItemId()).isEqualTo(item2.getId());
        assertThat(resp.getAttemptNumber()).isEqualTo(1);
        assertThat(resp.getState()).isEqualTo(LearningAttemptResponse.StateEnum.ACTIVE);
        assertThat(lastCreateAttemptBody.get())
                .contains("\"type\":\"PRACTICE\"")
                .contains("\"ref\":\"track:" + item2.getId() + "\"")
                .contains("\"quotaAccountRef\":\"class:" + classId + "\"");
    }

    @Test
    @DisplayName("AC_L1_1: Người ngoài lớp gọi bắt đầu bài lab bị từ chối với 404 NOT_FOUND cùng thông điệp với chặng không tồn tại (CR-DOC-03 mục 3.2)")
    void startLearningPathAttempt_outsider_throws404NotFoundWithSameMessage_AC_L1_1() {
        LearningPathEntity path = new LearningPathEntity(classId, "Lộ trình", null);
        LearningPathItemEntity item1 = new LearningPathItemEntity(path, lab1Id, 1, BigDecimal.valueOf(70), null);
        UUID outsiderId = UUID.randomUUID();

        when(learningPathItemRepository.findById(item1.getId())).thenReturn(Optional.of(item1));
        when(classRepository.findById(classId)).thenReturn(Optional.of(clazz));
        when(classMemberRepository.findByClazzIdAndUserIdForUpdate(classId, outsiderId)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> learningPathService.startLearningPathAttempt(item1.getId(), outsiderId, false))
                .isInstanceOf(ProblemException.class)
                .satisfies(ex -> {
                    ProblemException pe = (ProblemException) ex;
                    assertThat(pe.getStatus()).isEqualTo(HttpStatus.NOT_FOUND);
                    assertThat(pe.getCode()).isEqualTo("NOT_FOUND");
                    assertThat(pe.getDetail()).isEqualTo("Không tìm thấy chặng bài lab trong lộ trình");
                });
    }

    @Test
    @DisplayName("BR_M3_01: Giảng viên hoặc trợ giảng của lớp gọi tạo lượt luyện tập bị từ chối 403 FORBIDDEN")
    void startLearningPathAttempt_instructorOrTa_throws403Forbidden_BR_M3_01() {
        LearningPathEntity path = new LearningPathEntity(classId, "Lộ trình", null);
        LearningPathItemEntity item1 = new LearningPathItemEntity(path, lab1Id, 1, BigDecimal.ZERO, null);
        ClassMemberEntity taMember = new ClassMemberEntity(
                clazz, instructorId, ClassRole.TEACHING_ASSISTANT, null, "TA", "ta@hust.edu.vn");

        when(learningPathItemRepository.findById(item1.getId())).thenReturn(Optional.of(item1));
        when(classRepository.findById(classId)).thenReturn(Optional.of(clazz));
        when(classMemberRepository.findByClazzIdAndUserIdForUpdate(classId, instructorId)).thenReturn(Optional.of(taMember));

        assertThatThrownBy(() -> learningPathService.startLearningPathAttempt(item1.getId(), instructorId, false))
                .isInstanceOf(ProblemException.class)
                .satisfies(ex -> {
                    ProblemException pe = (ProblemException) ex;
                    assertThat(pe.getStatus()).isEqualTo(HttpStatus.FORBIDDEN);
                    assertThat(pe.getCode()).isEqualTo("FORBIDDEN");
                });
    }

    @Test
    @DisplayName("Chuyển tiếp nguyên mã lỗi 402 QUOTA_EXHAUSTED hoặc 409 SESSION_LIMIT từ M2 về giao diện")
    void startLearningPathAttempt_whenM2Returns409SessionLimit_forwardsError() {
        LearningPathEntity path = new LearningPathEntity(classId, "Lộ trình", null);
        LearningPathItemEntity item1 = new LearningPathItemEntity(path, lab1Id, 1, BigDecimal.ZERO, null);
        ClassMemberEntity studentMember = new ClassMemberEntity(
                clazz, studentId, ClassRole.STUDENT, "20220001", "SV", "sv@hust.edu.vn");

        when(learningPathItemRepository.findById(item1.getId())).thenReturn(Optional.of(item1));
        when(classRepository.findById(classId)).thenReturn(Optional.of(clazz));
        when(classMemberRepository.findByClazzIdAndUserIdForUpdate(classId, studentId)).thenReturn(Optional.of(studentMember));

        mockAttemptStatus.set(409);
        mockAttemptResponseBody.set("""
                {
                  "type": "about:blank",
                  "title": "Conflict",
                  "status": 409,
                  "code": "SESSION_LIMIT",
                  "detail": "Học viên đã có phiên luyện tập đang chạy"
                }
                """);

        assertThatThrownBy(() -> learningPathService.startLearningPathAttempt(item1.getId(), studentId, false))
                .isInstanceOf(ProblemException.class)
                .satisfies(ex -> {
                    ProblemException pe = (ProblemException) ex;
                    assertThat(pe.getStatus()).isEqualTo(HttpStatus.CONFLICT);
                    assertThat(pe.getCode()).isEqualTo("SESSION_LIMIT");
                });
    }

    @Test
    @DisplayName("Lỗi 403 token dịch vụ từ M2 không bị chuyển tiếp thành lỗi người dùng mà trở thành 500 INTERNAL")
    void startLearningPathAttempt_whenM2Returns403ServiceAuthError_mapsTo500Internal() {
        LearningPathEntity path = new LearningPathEntity(classId, "Lộ trình", null);
        LearningPathItemEntity item1 = new LearningPathItemEntity(path, lab1Id, 1, BigDecimal.ZERO, null);
        ClassMemberEntity studentMember = new ClassMemberEntity(
                clazz, studentId, ClassRole.STUDENT, "20220001", "SV", "sv@hust.edu.vn");

        when(learningPathItemRepository.findById(item1.getId())).thenReturn(Optional.of(item1));
        when(classRepository.findById(classId)).thenReturn(Optional.of(clazz));
        when(classMemberRepository.findByClazzIdAndUserIdForUpdate(classId, studentId)).thenReturn(Optional.of(studentMember));

        mockAttemptStatus.set(403);
        mockAttemptResponseBody.set("""
                {
                  "type": "about:blank",
                  "title": "Forbidden",
                  "status": 403,
                  "code": "FORBIDDEN",
                  "detail": "Missing content.attempts.write scope"
                }
                """);

        assertThatThrownBy(() -> learningPathService.startLearningPathAttempt(item1.getId(), studentId, false))
                .isInstanceOf(ProblemException.class)
                .satisfies(ex -> {
                    ProblemException pe = (ProblemException) ex;
                    assertThat(pe.getStatus()).isEqualTo(HttpStatus.INTERNAL_SERVER_ERROR);
                    assertThat(pe.getCode()).isEqualTo("INTERNAL");
                    assertThat(pe.getDetail()).doesNotContain("127.0.0.1");
                });
    }

    @Test
    @DisplayName("Nhận xét PR #57 #2 (BR_M3_01): Quản trị viên (ADMIN) không được tạo lượt luyện tập -> 403 FORBIDDEN")
    void startLearningPathAttempt_admin_throws403Forbidden_BR_M3_01() {
        UUID adminId = UUID.randomUUID();
        LearningPathEntity path = new LearningPathEntity(classId, "Lộ trình", null);
        LearningPathItemEntity item1 = new LearningPathItemEntity(path, lab1Id, 1, BigDecimal.ZERO, null);

        when(learningPathItemRepository.findById(item1.getId())).thenReturn(Optional.of(item1));
        when(classRepository.findById(classId)).thenReturn(Optional.of(clazz));
        when(classMemberRepository.findByClazzIdAndUserIdForUpdate(classId, adminId)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> learningPathService.startLearningPathAttempt(item1.getId(), adminId, true))
                .isInstanceOf(ProblemException.class)
                .satisfies(ex -> {
                    ProblemException pe = (ProblemException) ex;
                    assertThat(pe.getStatus()).isEqualTo(HttpStatus.FORBIDDEN);
                    assertThat(pe.getCode()).isEqualTo("FORBIDDEN");
                });
    }

    @Test
    @DisplayName("Nhận xét PR #57 #3 & #8: Từ chối 422 VALIDATION_FAILED khi labId không tồn tại trên M2 (404) hoặc minScore > maxScore")
    void saveClassLearningPath_missingLabOrMinScoreExceedsMax_throws422() {
        ClassMemberEntity instructorMember = new ClassMemberEntity(
                clazz, instructorId, ClassRole.INSTRUCTOR, null, "GV", "gv@hust.edu.vn");
        when(classRepository.findById(classId)).thenReturn(Optional.of(clazz));
        when(classMemberRepository.findByClazzIdAndUserId(classId, instructorId)).thenReturn(Optional.of(instructorMember));

        // 1) labId không có trong published_labs và M2 trả 404 -> 422 VALIDATION_FAILED
        UUID missingLabId = UUID.randomUUID();
        when(publishedLabRepository.findFirstByLabIdOrderByVersionDesc(missingLabId)).thenReturn(Optional.empty());
        mockLabSummaryStatus.set(404);

        assertThatThrownBy(() -> learningPathService.saveClassLearningPath(
                classId,
                new SaveLearningPathRequest("Lộ trình sai lab", List.of(
                        new SaveLearningPathItemInput(missingLabId, BigDecimal.valueOf(50))
                )),
                instructorId, false
        ))
                .isInstanceOf(ProblemException.class)
                .satisfies(ex -> {
                    ProblemException pe = (ProblemException) ex;
                    assertThat(pe.getStatus()).isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT);
                    assertThat(pe.getCode()).isEqualTo("VALIDATION_FAILED");
                });

        // 2) minScore (120) > maxScore (100) của bài lab -> 422 VALIDATION_FAILED
        PublishedLabEntity lab1Meta = new PublishedLabEntity(
                UUID.randomUUID(), lab1Id, 1, "linux-1", "Bài 1", BigDecimal.valueOf(100), 4, "img", "small", Instant.now()
        );
        when(publishedLabRepository.findFirstByLabIdOrderByVersionDesc(lab1Id)).thenReturn(Optional.of(lab1Meta));

        assertThatThrownBy(() -> learningPathService.saveClassLearningPath(
                classId,
                new SaveLearningPathRequest("Lộ trình vượt điểm tối đa", List.of(
                        new SaveLearningPathItemInput(lab1Id, BigDecimal.valueOf(120))
                )),
                instructorId, false
        ))
                .isInstanceOf(ProblemException.class)
                .satisfies(ex -> {
                    ProblemException pe = (ProblemException) ex;
                    assertThat(pe.getStatus()).isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT);
                    assertThat(pe.getCode()).isEqualTo("VALIDATION_FAILED");
                });
    }

    @Test
    @DisplayName("Nhận xét PR #57 #4, #5, #9: Chuyển tiếp Idempotency-Key; M2 trả 409 thiếu code hoặc thiếu attemptId đều trả 500 INTERNAL")
    void startLearningPathAttempt_idempotencyKeyAndStrictM2Responses() {
        LearningPathEntity path = new LearningPathEntity(classId, "Lộ trình", null);
        LearningPathItemEntity item1 = new LearningPathItemEntity(path, lab1Id, 1, BigDecimal.ZERO, null);
        ClassMemberEntity studentMember = new ClassMemberEntity(
                clazz, studentId, ClassRole.STUDENT, "20220001", "SV", "sv@hust.edu.vn");

        when(learningPathItemRepository.findById(item1.getId())).thenReturn(Optional.of(item1));
        when(classRepository.findById(classId)).thenReturn(Optional.of(clazz));
        when(classMemberRepository.findByClazzIdAndUserIdForUpdate(classId, studentId)).thenReturn(Optional.of(studentMember));
        when(learningAttemptRepository.findMaxAttemptNumber(AttemptContextType.PRACTICE, item1.getId(), studentId))
                .thenReturn(0);
        when(learningAttemptRepository.save(any(LearningAttemptEntity.class))).thenAnswer(inv -> inv.getArgument(0));

        // #4: Idempotency-Key truyền vào được gửi y nguyên sang M2
        UUID clientKey = UUID.randomUUID();
        learningPathService.startLearningPathAttempt(item1.getId(), studentId, false, clientKey);
        assertThat(lastIdempotencyKeyHeader.get()).isEqualTo(clientKey.toString());

        // #5: M2 trả 409 không có trường code -> không đoán SESSION_LIMIT mà trả 500 INTERNAL
        mockAttemptStatus.set(409);
        mockAttemptResponseBody.set("{\"title\":\"Conflict\",\"status\":409}");
        assertThatThrownBy(() -> learningPathService.startLearningPathAttempt(item1.getId(), studentId, false, clientKey))
                .isInstanceOf(ProblemException.class)
                .satisfies(ex -> {
                    ProblemException pe = (ProblemException) ex;
                    assertThat(pe.getStatus()).isEqualTo(HttpStatus.INTERNAL_SERVER_ERROR);
                    assertThat(pe.getCode()).isEqualTo("INTERNAL");
                });

        // #9: Phản hồi 201 từ M2 thiếu id -> 500 INTERNAL thay vì sinh UUID giả
        mockAttemptStatus.set(201);
        mockAttemptResponseBody.set(String.format("""
                {
                  "labId": "%s",
                  "versionId": "%s",
                  "userId": "%s",
                  "context": { "type": "PRACTICE", "ref": "track:test" },
                  "state": "IN_PROGRESS",
                  "score": 0,
                  "maxScore": 100,
                  "steps": [],
                  "createdAt": "2026-11-22T00:00:00Z"
                }
                """, lab1Id, UUID.randomUUID(), studentId));
        assertThatThrownBy(() -> learningPathService.startLearningPathAttempt(item1.getId(), studentId, false, clientKey))
                .isInstanceOf(ProblemException.class)
                .satisfies(ex -> {
                    ProblemException pe = (ProblemException) ex;
                    assertThat(pe.getStatus()).isEqualTo(HttpStatus.INTERNAL_SERVER_ERROR);
                    assertThat(pe.getCode()).isEqualTo("INTERNAL");
                });
    }

    @Test
    @DisplayName("Nhận xét PR #57 #7: Sinh viên xem lộ trình không nhận completedStudentCount/totalStudentCount; trợ giảng thì có")
    void getClassLearningPath_hidesClassProgressFromStudentOnly() {
        LearningPathEntity path = new LearningPathEntity(classId, "Lộ trình", null);
        LearningPathItemEntity item1 = new LearningPathItemEntity(path, lab1Id, 1, BigDecimal.valueOf(70), null);
        path.addItem(item1);

        ClassMemberEntity studentMember = new ClassMemberEntity(clazz, studentId, ClassRole.STUDENT, "20220001", "SV", "sv@hust.edu.vn");
        UUID taId = UUID.randomUUID();
        ClassMemberEntity taMember = new ClassMemberEntity(clazz, taId, ClassRole.TEACHING_ASSISTANT, null, "TA", "ta@hust.edu.vn");

        when(classRepository.findById(classId)).thenReturn(Optional.of(clazz));
        when(learningPathRepository.findByClassId(classId)).thenReturn(Optional.of(path));
        when(learningAttemptRepository.findByContextTypeAndContextIdIn(eq(AttemptContextType.PRACTICE), any())).thenReturn(List.of());
        when(publishedLabRepository.findByLabIdInOrderByVersionDesc(any())).thenReturn(List.of());

        when(classMemberRepository.findByClazzIdAndUserId(classId, studentId)).thenReturn(Optional.of(studentMember));
        LearningPathResponse studentResp = learningPathService.getClassLearningPath(classId, studentId, false);
        assertThat(studentResp.getItems().getFirst().getCompletedStudentCount()).isNull();
        assertThat(studentResp.getItems().getFirst().getTotalStudentCount()).isNull();

        when(classMemberRepository.findByClazzIdAndUserId(classId, taId)).thenReturn(Optional.of(taMember));
        when(classMemberRepository.countByClazzIdAndRole(classId, ClassRole.STUDENT)).thenReturn(12L);
        when(classMemberRepository.findUserIdsByClazzIdAndRole(classId, ClassRole.STUDENT)).thenReturn(List.of(studentId));
        LearningPathResponse taResp = learningPathService.getClassLearningPath(classId, taId, false);
        assertThat(taResp.getItems().getFirst().getCompletedStudentCount()).isEqualTo(0);
        assertThat(taResp.getItems().getFirst().getTotalStudentCount()).isEqualTo(12);
    }

    @Test
    @DisplayName("Nhận xét PR #61 #2 (CR-DOC-03 mục 3.3): Lặp lại cùng Idempotency-Key ở lộ trình trả lượt cũ, không ghi đè")
    void startLearningPathAttempt_idempotentRetry_returnsExistingWithoutOverwriting() {
        LearningPathEntity path = new LearningPathEntity(classId, "Lộ trình", null);
        LearningPathItemEntity item1 = new LearningPathItemEntity(path, lab1Id, 1, BigDecimal.ZERO, null);
        ClassMemberEntity studentMember = new ClassMemberEntity(
                clazz, studentId, ClassRole.STUDENT, "20220001", "SV", "sv@hust.edu.vn");

        UUID existingAttemptId = UUID.randomUUID();
        LearningAttemptEntity existing = new LearningAttemptEntity(
                existingAttemptId, UUID.randomUUID(), studentId, classId,
                AttemptContextType.PRACTICE, "track:" + item1.getId(), item1.getId(), lab1Id, UUID.randomUUID(), 1
        );
        existing.setState(LearningAttemptState.GRADED);
        existing.setFinalScore(BigDecimal.valueOf(95));

        when(learningPathItemRepository.findById(item1.getId())).thenReturn(Optional.of(item1));
        when(classRepository.findById(classId)).thenReturn(Optional.of(clazz));
        when(classMemberRepository.findByClazzIdAndUserIdForUpdate(classId, studentId)).thenReturn(Optional.of(studentMember));
        when(learningAttemptRepository.findMaxAttemptNumber(AttemptContextType.PRACTICE, item1.getId(), studentId))
                .thenReturn(1);
        when(learningAttemptRepository.findById(existingAttemptId)).thenReturn(Optional.of(existing));

        mockAttemptStatus.set(201);
        mockAttemptResponseBody.set(String.format("""
                {
                  "id": "%s",
                  "labId": "%s",
                  "versionId": "%s",
                  "userId": "%s",
                  "context": { "type": "PRACTICE", "ref": "track:%s" },
                  "state": "IN_PROGRESS",
                  "score": 0,
                  "maxScore": 100,
                  "steps": [],
                  "createdAt": "2026-11-22T00:00:00Z"
                }
                """, existingAttemptId, lab1Id, existing.getVersionId(), studentId, item1.getId()));

        LearningAttemptResponse resp = learningPathService.startLearningPathAttempt(
                item1.getId(), studentId, false, UUID.randomUUID()
        );
        assertThat(resp.getAttemptId()).isEqualTo(existingAttemptId);
        assertThat(resp.getAttemptNumber()).isEqualTo(1);
        assertThat(resp.getState()).isEqualTo(LearningAttemptResponse.StateEnum.GRADED);
        verify(learningAttemptRepository, never()).save(any());

        // Tra cứu theo cột idempotency_key trước khi gọi M2; khác chặng trả 422 IDEMPOTENCY_KEY_REUSED
        UUID storedKey = UUID.randomUUID();
        existing.setIdempotencyKey(storedKey);
        when(learningAttemptRepository.findByUserIdAndIdempotencyKey(studentId, storedKey))
                .thenReturn(Optional.of(existing));

        LearningAttemptResponse byKeyResp = learningPathService.startLearningPathAttempt(
                item1.getId(), studentId, false, storedKey
        );
        assertThat(byKeyResp.getAttemptId()).isEqualTo(existingAttemptId);
        assertThat(byKeyResp.getAttemptNumber()).isEqualTo(1);

        LearningPathItemEntity item2 = new LearningPathItemEntity(path, lab2Id, 2, BigDecimal.ZERO, null);
        when(learningPathItemRepository.findById(item2.getId())).thenReturn(Optional.of(item2));
        assertThatThrownBy(() -> learningPathService.startLearningPathAttempt(item2.getId(), studentId, false, storedKey))
                .isInstanceOf(ProblemException.class)
                .satisfies(ex -> {
                    ProblemException pe = (ProblemException) ex;
                    assertThat(pe.getStatus()).isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT);
                    assertThat(pe.getCode()).isEqualTo("IDEMPOTENCY_KEY_REUSED");
                });
    }
}
