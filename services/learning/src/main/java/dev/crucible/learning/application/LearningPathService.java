package dev.crucible.learning.application;

import dev.crucible.learning.api.ProblemException;
import dev.crucible.learning.api.generated.model.*;
import dev.crucible.learning.domain.*;
import dev.crucible.learning.domain.ClassRole;
import dev.crucible.learning.infrastructure.content.generated.AttemptsApi;
import dev.crucible.learning.infrastructure.content.generated.LabsApi;
import dev.crucible.learning.infrastructure.content.generated.model.Attempt;
import dev.crucible.learning.infrastructure.content.generated.model.AttemptContext;
import dev.crucible.learning.infrastructure.content.generated.model.AttemptCreate;
import dev.crucible.learning.infrastructure.content.generated.model.LabSummary;
import dev.crucible.learning.infrastructure.persistence.*;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.*;
import java.util.stream.Collectors;

@Service
public class LearningPathService {

    private static final Logger log = LoggerFactory.getLogger(LearningPathService.class);
    private static final String CLASS_NOT_FOUND_MESSAGE = "Không tìm thấy lớp học";
    private static final String ITEM_NOT_FOUND_MESSAGE = "Không tìm thấy chặng bài lab trong lộ trình";
    private static final int MAX_TITLE_LENGTH = 255;
    private static final int MAX_DESCRIPTION_LENGTH = 2000;
    private static final BigDecimal MAX_MIN_SCORE = BigDecimal.valueOf(10000);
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
    private final LearningPathRepository learningPathRepository;
    private final LearningPathItemRepository learningPathItemRepository;
    private final LearningAttemptRepository learningAttemptRepository;
    private final PublishedLabRepository publishedLabRepository;
    private final AttemptsApi attemptsApi;
    private final LabsApi labsApi;

    public LearningPathService(ClassRepository classRepository,
                               ClassMemberRepository classMemberRepository,
                               LearningPathRepository learningPathRepository,
                               LearningPathItemRepository learningPathItemRepository,
                               LearningAttemptRepository learningAttemptRepository,
                               PublishedLabRepository publishedLabRepository,
                               AttemptsApi attemptsApi,
                               LabsApi labsApi) {
        this.classRepository = classRepository;
        this.classMemberRepository = classMemberRepository;
        this.learningPathRepository = learningPathRepository;
        this.learningPathItemRepository = learningPathItemRepository;
        this.learningAttemptRepository = learningAttemptRepository;
        this.publishedLabRepository = publishedLabRepository;
        this.attemptsApi = attemptsApi;
        this.labsApi = labsApi;
    }

    @Transactional(readOnly = true)
    public LearningPathResponse getClassLearningPath(UUID classId, UUID requestingUserId, boolean isAdmin) {
        ClassEntity clazz = classRepository.findById(classId)
                .orElseThrow(() -> ProblemException.notFound(CLASS_NOT_FOUND_MESSAGE));

        if (!isAdmin && classMemberRepository.findByClazzIdAndUserId(classId, requestingUserId).isEmpty()) {
            throw ProblemException.notFound(CLASS_NOT_FOUND_MESSAGE);
        }

        Optional<LearningPathEntity> pathOpt = learningPathRepository.findByClassId(classId);
        if (pathOpt.isEmpty()) {
            return new LearningPathResponse(classId, clazz.getName(), List.of());
        }

        return buildLearningPathResponse(pathOpt.get(), requestingUserId);
    }

    @Transactional
    public LearningPathResponse saveClassLearningPath(UUID classId,
                                                      SaveLearningPathRequest request,
                                                      UUID requestingUserId,
                                                      boolean isAdmin) {
        ClassEntity clazz = classRepository.findById(classId)
                .orElseThrow(() -> ProblemException.notFound(CLASS_NOT_FOUND_MESSAGE));

        if (!isAdmin) {
            ClassMemberEntity member = classMemberRepository.findByClazzIdAndUserId(classId, requestingUserId)
                    .orElseThrow(() -> ProblemException.notFound(CLASS_NOT_FOUND_MESSAGE));
            if (member.getRole() != ClassRole.INSTRUCTOR) {
                throw ProblemException.forbidden("Chỉ giảng viên phụ trách mới có quyền cấu hình lộ trình luyện tập");
            }
        }

        String title = request.getTitle() != null ? request.getTitle().trim() : "";
        if (title.isEmpty()) {
            throw ProblemException.validationFailed("Tiêu đề lộ trình không được để trống");
        }
        if (title.length() > MAX_TITLE_LENGTH) {
            throw ProblemException.validationFailed("Tiêu đề lộ trình vượt quá 255 ký tự");
        }
        String rawDescription = request.getDescription() != null ? request.getDescription().trim() : null;
        final String description = (rawDescription != null && !rawDescription.isEmpty()) ? rawDescription : null;
        if (description != null && description.length() > MAX_DESCRIPTION_LENGTH) {
            throw ProblemException.validationFailed("Mô tả lộ trình vượt quá 2000 ký tự");
        }

        List<SaveLearningPathItemInput> inputs = request.getItems() != null ? request.getItems() : List.of();
        Set<UUID> seenLabIds = new HashSet<>();
        for (SaveLearningPathItemInput input : inputs) {
            if (input.getLabId() == null) {
                throw ProblemException.validationFailed("Mã bài lab không được để trống");
            }
            if (!seenLabIds.add(input.getLabId())) {
                throw ProblemException.validationFailed("Một bài lab không được xuất hiện nhiều lần trong cùng lộ trình");
            }
            if (input.getMinScore() == null
                    || input.getMinScore().compareTo(BigDecimal.ZERO) < 0
                    || input.getMinScore().compareTo(MAX_MIN_SCORE) > 0) {
                throw ProblemException.validationFailed("Ngưỡng điểm tiên quyết phải nằm trong khoảng 0 đến 10000");
            }
        }

        LearningPathEntity path = learningPathRepository.findByClassId(classId)
                .orElseGet(() -> new LearningPathEntity(clazz.getId(), title, description));

        path.setTitle(title);
        path.setDescription(description);
        path.setUpdatedAt(Instant.now());

        Map<UUID, LearningPathItemEntity> existingByLabId = new HashMap<>();
        for (LearningPathItemEntity existing : path.getItems()) {
            existingByLabId.put(existing.getLabId(), existing);
        }

        // Giai đoạn 1: Gỡ khóa ngoại tiên quyết tạm thời và xóa các chặng đã bỏ khỏi lộ trình
        if (!path.getItems().isEmpty()) {
            for (LearningPathItemEntity existing : path.getItems()) {
                existing.setPrerequisiteItemId(null);
            }
            path.getItems().removeIf(item -> !seenLabIds.contains(item.getLabId()));
            learningPathRepository.saveAndFlush(path);
        }

        // Giai đoạn 2: Giữ nguyên id cho các bài lab còn lại để bảo toàn tiến độ sinh viên; thêm chặng mới trước khi nối khóa ngoại
        List<LearningPathItemEntity> orderedItems = new ArrayList<>(inputs.size());
        int order = 1;
        for (SaveLearningPathItemInput input : inputs) {
            ensurePublishedLabMetadata(input.getLabId());
            LearningPathItemEntity item = existingByLabId.get(input.getLabId());
            if (item != null) {
                item.setItemOrder(order++);
                item.setMinScore(input.getMinScore());
                item.setPrerequisiteItemId(null);
            } else {
                item = new LearningPathItemEntity(
                        path,
                        input.getLabId(),
                        order++,
                        input.getMinScore(),
                        null
                );
                path.addItem(item);
            }
            orderedItems.add(item);
        }
        learningPathRepository.saveAndFlush(path);

        // Giai đoạn 3: Thiết lập quan hệ tiên quyết tuần tự sau khi mọi chặng đã được ghi vào CSDL
        UUID previousItemId = null;
        for (LearningPathItemEntity item : orderedItems) {
            item.setPrerequisiteItemId(previousItemId);
            previousItemId = item.getId();
        }
        path.getItems().sort(Comparator.comparingInt(LearningPathItemEntity::getItemOrder));

        LearningPathEntity saved = learningPathRepository.saveAndFlush(path);
        return buildLearningPathResponse(saved != null ? saved : path, requestingUserId);
    }

    /**
     * Kiểm tra ghi danh và điều kiện tiên quyết (BR-M3.01, AC-L1.1) rồi gọi createAttempt sang M2.
     */
    @Transactional
    public LearningAttemptResponse startLearningPathAttempt(UUID itemId, UUID userId, boolean isAdmin) {
        LearningPathItemEntity item = learningPathItemRepository.findById(itemId)
                .orElseThrow(() -> ProblemException.notFound(ITEM_NOT_FOUND_MESSAGE));

        LearningPathEntity path = item.getPath();
        UUID classId = path.getClassId();
        ClassEntity clazz = classRepository.findById(classId)
                .orElseThrow(() -> ProblemException.notFound(ITEM_NOT_FOUND_MESSAGE));

        if (!isAdmin) {
            ClassMemberEntity member = classMemberRepository.findByClazzIdAndUserIdForUpdate(classId, userId)
                    .orElseThrow(() -> ProblemException.notFound(ITEM_NOT_FOUND_MESSAGE));
            if (member.getRole() != ClassRole.STUDENT) {
                throw ProblemException.forbidden("Chỉ sinh viên của lớp mới có thể tạo lượt làm bài luyện tập");
            }
        }

        if (item.getPrerequisiteItemId() != null) {
            LearningPathItemEntity prerequisite = learningPathItemRepository.findById(item.getPrerequisiteItemId())
                    .orElse(null);
            if (prerequisite != null && !hasPassedItem(prerequisite, userId)) {
                throw new ProblemException(
                        HttpStatus.FORBIDDEN,
                        "PREREQUISITE_NOT_MET",
                        "Chưa đạt ngưỡng điểm của bài tiên quyết (" + prerequisite.getMinScore() + " điểm)"
                );
            }
        }

        int nextAttemptNumber = learningAttemptRepository.findMaxAttemptNumber(
                AttemptContextType.PRACTICE, item.getId(), userId
        ) + 1;
        String contextRef = "track:" + item.getId();

        AttemptCreate createReq = new AttemptCreate(
                item.getLabId(),
                userId,
                new AttemptContext(AttemptContext.TypeEnum.PRACTICE, contextRef),
                clazz.getQuotaAccountRef()
        )
                .hintsEnabled(true)
                .checkFeedback(AttemptCreate.CheckFeedbackEnum.FULL);

        Attempt createdAttempt = callCreateAttemptOnM2(createReq);

        UUID attemptId = createdAttempt.getId() != null ? createdAttempt.getId() : UUID.randomUUID();
        LearningAttemptEntity entity = new LearningAttemptEntity(
                attemptId,
                createdAttempt.getSessionId(),
                userId,
                classId,
                AttemptContextType.PRACTICE,
                contextRef,
                item.getId(),
                item.getLabId(),
                createdAttempt.getVersionId(),
                nextAttemptNumber
        );
        if (createdAttempt.getMaxScore() != null) {
            entity.setMaxScore(createdAttempt.getMaxScore());
        }
        if (createdAttempt.getSteps() != null) {
            entity.setStepsTotal(createdAttempt.getSteps().size());
        }

        LearningAttemptEntity saved = learningAttemptRepository.save(entity);

        LearningAttemptResponse response = new LearningAttemptResponse(
                saved.getAttemptId(),
                item.getId(),
                classId,
                saved.getLabId(),
                saved.getAttemptNumber(),
                LearningAttemptResponse.StateEnum.fromValue(saved.getState().name()),
                saved.getStartedAt().atOffset(ZoneOffset.UTC)
        );
        response.setSessionId(saved.getSessionId());
        response.setVersionId(saved.getVersionId());
        return response;
    }

    @Transactional(readOnly = true)
    public List<PublishedLabSummary> listAvailableLabs() {
        List<PublishedLabEntity> stored = publishedLabRepository.findAllByOrderByTitleAscVersionDesc();
        Map<UUID, PublishedLabEntity> latestByLab = new LinkedHashMap<>();
        for (PublishedLabEntity lab : stored) {
            latestByLab.putIfAbsent(lab.getLabId(), lab);
        }
        return latestByLab.values().stream()
                .map(lab -> new PublishedLabSummary(
                        lab.getLabId(),
                        lab.getVersionId(),
                        lab.getVersion(),
                        lab.getSlug(),
                        lab.getTitle(),
                        lab.getMaxScore(),
                        lab.getStepCount(),
                        lab.getProfile()
                ))
                .toList();
    }

    private boolean hasPassedItem(LearningPathItemEntity prerequisiteItem, UUID userId) {
        List<LearningAttemptEntity> attempts = learningAttemptRepository.findByContextTypeAndContextIdAndUserId(
                AttemptContextType.PRACTICE, prerequisiteItem.getId(), userId
        );
        BigDecimal requiredScore = prerequisiteItem.getMinScore() != null ? prerequisiteItem.getMinScore() : BigDecimal.ZERO;
        return attempts.stream()
                .filter(a -> a.getState() == LearningAttemptState.GRADED && a.getFinalScore() != null)
                .anyMatch(a -> a.getFinalScore().compareTo(requiredScore) >= 0);
    }

    private Attempt callCreateAttemptOnM2(AttemptCreate request) {
        try {
            ResponseEntity<Attempt> resp = attemptsApi.createAttempt(UUID.randomUUID(), request);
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
            if (code == null || code.isBlank()) {
                code = switch (status) {
                    case PAYMENT_REQUIRED -> "QUOTA_EXHAUSTED";
                    case CONFLICT -> "SESSION_LIMIT";
                    case NOT_IMPLEMENTED -> "NOT_IMPLEMENTED";
                    default -> null;
                };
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

    private void ensurePublishedLabMetadata(UUID labId) {
        if (publishedLabRepository.findFirstByLabIdOrderByVersionDesc(labId).isPresent()) {
            return;
        }
        try {
            ResponseEntity<LabSummary> resp = labsApi.getLabSummary(labId);
            if (resp != null && resp.getBody() != null) {
                LabSummary summary = resp.getBody();
                PublishedLabEntity entity = new PublishedLabEntity(
                        summary.getVersionId() != null ? summary.getVersionId() : UUID.randomUUID(),
                        labId,
                        summary.getVersion() != null ? summary.getVersion() : 1,
                        summary.getSlug() != null ? summary.getSlug() : "lab-" + labId,
                        summary.getTitle() != null ? summary.getTitle() : "Lab " + labId,
                        summary.getMaxScore() != null ? summary.getMaxScore() : BigDecimal.valueOf(100),
                        summary.getStepCount() != null ? summary.getStepCount() : 1,
                        summary.getImage() != null && !summary.getImage().isBlank() ? summary.getImage() : "ubuntu-nginx",
                        summary.getProfile() != null ? summary.getProfile().getValue() : "small",
                        Instant.now()
                );
                publishedLabRepository.save(entity);
            }
        } catch (Exception ex) {
            log.warn("Could not fetch lab summary for {} from content-service: {}", labId, ex.getMessage());
        }
    }

    private LearningPathResponse buildLearningPathResponse(LearningPathEntity path, UUID requestingUserId) {
        List<LearningPathItemEntity> items = path.getItems().stream()
                .sorted(Comparator.comparingInt(LearningPathItemEntity::getItemOrder))
                .toList();
        List<UUID> itemIds = items.stream().map(LearningPathItemEntity::getId).toList();
        List<UUID> labIds = items.stream().map(LearningPathItemEntity::getLabId).distinct().toList();

        List<LearningAttemptEntity> allAttempts = itemIds.isEmpty()
                ? List.of()
                : learningAttemptRepository.findByContextTypeAndContextIdIn(AttemptContextType.PRACTICE, itemIds);

        Map<UUID, List<LearningAttemptEntity>> attemptsByItem = allAttempts.stream()
                .collect(Collectors.groupingBy(LearningAttemptEntity::getContextId));

        Map<UUID, PublishedLabEntity> latestLabByLabId = new HashMap<>();
        if (!labIds.isEmpty()) {
            for (PublishedLabEntity lab : publishedLabRepository.findByLabIdInOrderByVersionDesc(labIds)) {
                latestLabByLabId.putIfAbsent(lab.getLabId(), lab);
            }
        }

        int totalStudents = Math.toIntExact(classMemberRepository.countByClazzIdAndRole(path.getClassId(), ClassRole.STUDENT));
        Set<UUID> studentUserIds = new HashSet<>(classMemberRepository.findUserIdsByClazzIdAndRole(path.getClassId(), ClassRole.STUDENT));

        Map<UUID, Boolean> userPassedItemMap = new HashMap<>();
        for (LearningPathItemEntity item : items) {
            List<LearningAttemptEntity> itemAttempts = attemptsByItem.getOrDefault(item.getId(), List.of());
            BigDecimal reqScore = item.getMinScore() != null ? item.getMinScore() : BigDecimal.ZERO;
            boolean passed = itemAttempts.stream()
                    .filter(a -> a.getUserId().equals(requestingUserId)
                            && a.getState() == LearningAttemptState.GRADED
                            && a.getFinalScore() != null)
                    .anyMatch(a -> a.getFinalScore().compareTo(reqScore) >= 0);
            userPassedItemMap.put(item.getId(), passed);
        }

        List<LearningPathItemView> itemViews = new ArrayList<>();
        for (LearningPathItemEntity item : items) {
            PublishedLabEntity labMeta = latestLabByLabId.get(item.getLabId());
            String labTitle = labMeta != null ? labMeta.getTitle() : "Lab " + item.getLabId().toString().substring(0, 8);
            String labSlug = labMeta != null ? labMeta.getSlug() : "lab-" + item.getLabId().toString().substring(0, 8);
            BigDecimal maxScore = labMeta != null ? labMeta.getMaxScore() : BigDecimal.valueOf(100);
            int stepCount = labMeta != null ? labMeta.getStepCount() : 1;

            boolean unlocked = item.getPrerequisiteItemId() == null
                    || Boolean.TRUE.equals(userPassedItemMap.get(item.getPrerequisiteItemId()));
            boolean completed = Boolean.TRUE.equals(userPassedItemMap.get(item.getId()));

            List<LearningAttemptEntity> itemAttempts = attemptsByItem.getOrDefault(item.getId(), List.of());
            List<LearningAttemptEntity> userAttempts = itemAttempts.stream()
                    .filter(a -> a.getUserId().equals(requestingUserId))
                    .toList();

            BigDecimal bestScore = userAttempts.stream()
                    .filter(a -> a.getState() == LearningAttemptState.GRADED && a.getFinalScore() != null)
                    .map(LearningAttemptEntity::getFinalScore)
                    .max(BigDecimal::compareTo)
                    .orElse(null);

            UUID activeAttemptId = userAttempts.stream()
                    .filter(a -> a.getState() == LearningAttemptState.ACTIVE || a.getState() == LearningAttemptState.LOST)
                    .max(Comparator.comparing(LearningAttemptEntity::getAttemptNumber))
                    .map(LearningAttemptEntity::getAttemptId)
                    .orElse(null);

            BigDecimal reqScore = item.getMinScore() != null ? item.getMinScore() : BigDecimal.ZERO;
            int completedStudentCount = (int) itemAttempts.stream()
                    .filter(a -> studentUserIds.contains(a.getUserId())
                            && a.getState() == LearningAttemptState.GRADED
                            && a.getFinalScore() != null
                            && a.getFinalScore().compareTo(reqScore) >= 0)
                    .map(LearningAttemptEntity::getUserId)
                    .distinct()
                    .count();

            LearningPathItemView view = new LearningPathItemView(
                    item.getId(),
                    item.getLabId(),
                    labTitle,
                    labSlug,
                    maxScore,
                    stepCount,
                    item.getItemOrder(),
                    reqScore,
                    unlocked,
                    completed,
                    userAttempts.size(),
                    completedStudentCount,
                    totalStudents
            );
            view.setPrerequisiteItemId(item.getPrerequisiteItemId());
            view.setBestScore(bestScore);
            view.setActiveAttemptId(activeAttemptId);
            itemViews.add(view);
        }

        LearningPathResponse response = new LearningPathResponse(path.getClassId(), path.getTitle(), itemViews);
        response.setId(path.getId());
        response.setDescription(path.getDescription());
        if (path.getUpdatedAt() != null) {
            response.setUpdatedAt(path.getUpdatedAt().atOffset(ZoneOffset.UTC));
        }
        return response;
    }
}
