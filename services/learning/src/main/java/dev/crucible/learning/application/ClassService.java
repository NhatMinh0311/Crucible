package dev.crucible.learning.application;

import dev.crucible.learning.api.ProblemException;
import dev.crucible.learning.api.generated.model.*;
import dev.crucible.learning.domain.ClassEntity;
import dev.crucible.learning.domain.ClassMemberEntity;
import dev.crucible.learning.domain.ClassRole;
import dev.crucible.learning.domain.ClassStatus;
import dev.crucible.learning.infrastructure.persistence.ClassMemberRepository;
import dev.crucible.learning.infrastructure.persistence.ClassRepository;
import dev.crucible.learning.infrastructure.runtime.generated.QuotaApi;
import dev.crucible.learning.infrastructure.runtime.generated.model.PutQuotaAccountRequest;
import dev.crucible.learning.infrastructure.runtime.generated.model.QuotaAccount;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.*;

@Service
public class ClassService {

    private static final Logger log = LoggerFactory.getLogger(ClassService.class);
    private static final int DEFAULT_WEEKLY_MINUTES = 1200;
    private static final int DEFAULT_MAX_CONCURRENT_SESSIONS = 30;
    private static final String CLASS_NOT_FOUND_MESSAGE = "Không tìm thấy lớp học";
    private static final JsonMapper JSON_MAPPER = JsonMapper.builder().build();
    private static final Set<String> FORWARDED_M1_CODES = Set.of(
            "QUOTA_EXHAUSTED",
            "QUOTA_CEILING_EXCEEDED",
            "RESERVATION_BUDGET_EXHAUSTED",
            "SESSION_LIMIT",
            "CAPACITY_UNAVAILABLE",
            "NOT_IMPLEMENTED");

    private final ClassRepository classRepository;
    private final ClassMemberRepository classMemberRepository;
    private final QuotaApi quotaApi;
    private final ExamReservationSyncService examReservationSyncService;

    public ClassService(ClassRepository classRepository,
            ClassMemberRepository classMemberRepository,
            QuotaApi quotaApi) {
        this(classRepository, classMemberRepository, quotaApi, null);
    }

    @Autowired
    public ClassService(ClassRepository classRepository,
            ClassMemberRepository classMemberRepository,
            QuotaApi quotaApi,
            ExamReservationSyncService examReservationSyncService) {
        this.classRepository = classRepository;
        this.classMemberRepository = classMemberRepository;
        this.quotaApi = quotaApi;
        this.examReservationSyncService = examReservationSyncService;
    }

    @Transactional
    public ClassItem createClass(CreateClassRequest request,
            UUID creatorUserId,
            String creatorFullName,
            String creatorEmail,
            String creatorLocale) {
        if (creatorEmail == null || creatorEmail.isBlank()) {
            throw ProblemException.validationFailed("Tài khoản người tạo lớp chưa có địa chỉ email");
        }

        String code = request.getCode() != null ? request.getCode().trim() : "";
        String name = request.getName() != null ? request.getName().trim() : "";
        String semester = request.getSemester() != null ? request.getSemester().trim() : "";
        if (code.isEmpty()) {
            throw ProblemException.validationFailed("Mã lớp học không được để trống");
        }
        if (name.isEmpty()) {
            throw ProblemException.validationFailed("Tên lớp học không được để trống");
        }
        if (semester.isEmpty()) {
            throw ProblemException.validationFailed("Học kỳ không được để trống");
        }

        if (classRepository.existsByCode(code)) {
            throw ProblemException.conflict("CLASS_CODE_ALREADY_EXISTS", "Mã lớp " + code + " đã tồn tại");
        }

        int weeklyMinutes = request.getWeeklyMinutes() != null ? request.getWeeklyMinutes() : DEFAULT_WEEKLY_MINUTES;
        int maxConcurrentSessions = request.getMaxConcurrentSessions() != null
                ? request.getMaxConcurrentSessions()
                : DEFAULT_MAX_CONCURRENT_SESSIONS;

        ClassEntity clazz = new ClassEntity(
                code,
                name,
                semester,
                creatorUserId,
                weeklyMinutes,
                maxConcurrentSessions);

        String displayName = (creatorFullName != null && !creatorFullName.isBlank()) ? creatorFullName.trim()
                : creatorEmail.trim();
        ClassMemberEntity instructor = new ClassMemberEntity(
                clazz,
                creatorUserId,
                ClassRole.INSTRUCTOR,
                null,
                displayName,
                creatorEmail,
                creatorLocale);
        clazz.addMember(instructor);

        ClassEntity saved = classRepository.save(clazz);
        syncClassQuotaAccount(saved);
        ClassItem item = toClassItem(saved, 1, ClassRole.INSTRUCTOR);
        populateInstructorQuota(item, saved.getLeadInstructorId());
        return item;
    }

    @Transactional
    public ClassItem updateClass(UUID classId,
            UpdateClassRequest request,
            UUID requestingUserId,
            boolean isAdmin) {
        ClassEntity clazz = classRepository.findById(classId)
                .orElseThrow(() -> ProblemException.notFound(CLASS_NOT_FOUND_MESSAGE));

        ClassMemberEntity requester = requireInstructorPermission(classId, requestingUserId, isAdmin);

        if (request == null || (request.getName() == null
                && request.getSemester() == null
                && request.getLeadInstructorId() == null
                && request.getWeeklyMinutes() == null
                && request.getMaxConcurrentSessions() == null
                && request.getStatus() == null)) {
            throw ProblemException.validationFailed("Yêu cầu cập nhật lớp học phải có ít nhất một trường thay đổi");
        }

        if (request.getName() != null) {
            String trimmedName = request.getName().trim();
            if (trimmedName.isEmpty()) {
                throw ProblemException.validationFailed("Tên lớp học không được để trống");
            }
            clazz.setName(trimmedName);
        }
        if (request.getSemester() != null) {
            String trimmedSemester = request.getSemester().trim();
            if (trimmedSemester.isEmpty()) {
                throw ProblemException.validationFailed("Học kỳ không được để trống");
            }
            clazz.setSemester(trimmedSemester);
        }
        if (request.getStatus() != null) {
            clazz.setStatus(ClassStatus.valueOf(request.getStatus().getValue()));
        }

        boolean quotaNeedSync = false;

        if (request.getLeadInstructorId() != null
                && !request.getLeadInstructorId().equals(clazz.getLeadInstructorId())) {
            if (!isAdmin && !clazz.getLeadInstructorId().equals(requestingUserId)) {
                throw ProblemException.forbidden(
                        "Chỉ giảng viên phụ trách chính hiện tại hoặc quản trị viên mới được đổi giảng viên phụ trách chính");
            }
            ClassMemberEntity targetMember = classMemberRepository
                    .findByClazzIdAndUserId(classId, request.getLeadInstructorId())
                    .orElseThrow(() -> ProblemException.validationFailed(
                            "Giảng viên phụ trách chính mới phải là thành viên đã liên kết trong lớp"));
            if (targetMember.getRole() != ClassRole.INSTRUCTOR) {
                throw ProblemException
                        .validationFailed("Người được chọn làm giảng viên phụ trách chính phải có vai trò INSTRUCTOR");
            }
            clazz.setLeadInstructorId(request.getLeadInstructorId());
            quotaNeedSync = true;
        }

        if (request.getWeeklyMinutes() != null && request.getWeeklyMinutes() != clazz.getWeeklyMinutes()) {
            clazz.setWeeklyMinutes(request.getWeeklyMinutes());
            quotaNeedSync = true;
        }
        if (request.getMaxConcurrentSessions() != null
                && request.getMaxConcurrentSessions() != clazz.getMaxConcurrentSessions()) {
            clazz.setMaxConcurrentSessions(request.getMaxConcurrentSessions());
            quotaNeedSync = true;
        }

        clazz.setUpdatedAt(Instant.now());
        ClassEntity saved = classRepository.save(clazz);

        if (quotaNeedSync) {
            syncClassQuotaAccount(saved);
        }

        int memberCount = countMembersOfClass(saved);
        ClassRole myRole = requester != null ? requester.getRole() : null;
        ClassItem item = toClassItem(saved, memberCount, myRole);
        if (myRole == ClassRole.INSTRUCTOR) {
            populateInstructorQuota(item, saved.getLeadInstructorId());
        }
        return item;
    }

    @Transactional(readOnly = true)
    public ClassItem getClassDetail(UUID classId, UUID requestingUserId, boolean isAdmin) {
        ClassEntity clazz = classRepository.findById(classId)
                .orElseThrow(() -> ProblemException.notFound(CLASS_NOT_FOUND_MESSAGE));

        Optional<ClassMemberEntity> memberOpt = classMemberRepository.findByClazzIdAndUserId(classId, requestingUserId);
        if (!isAdmin && memberOpt.isEmpty()) {
            throw ProblemException.notFound(CLASS_NOT_FOUND_MESSAGE);
        }

        int memberCount = countMembersOfClass(clazz);
        ClassRole myRole = memberOpt.map(ClassMemberEntity::getRole).orElse(null);
        ClassItem item = toClassItem(clazz, memberCount, myRole);
        if (myRole == ClassRole.INSTRUCTOR) {
            populateInstructorQuota(item, clazz.getLeadInstructorId());
        }
        return item;
    }

    @Transactional(readOnly = true)
    public List<ClassItem> getMyClasses(UUID userId, boolean isAdmin) {
        List<ClassEntity> classes = isAdmin
                ? classRepository.findAll()
                : classRepository.findByMemberUserId(userId);
        if (classes.isEmpty()) {
            return List.of();
        }

        List<UUID> classIds = classes.stream().map(ClassEntity::getId).filter(Objects::nonNull).toList();
        Map<UUID, Integer> countMap = new HashMap<>();
        Map<UUID, ClassRole> roleMap = new HashMap<>();

        if (!classIds.isEmpty()) {
            for (Object[] row : classMemberRepository.countByClazzIds(classIds)) {
                if (row != null && row.length >= 2 && row[0] instanceof UUID id && row[1] instanceof Number num) {
                    countMap.put(id, num.intValue());
                }
            }
            for (Object[] row : classMemberRepository.findRolesByClazzIdsAndUserId(classIds, userId)) {
                if (row != null && row.length >= 2 && row[0] instanceof UUID id && row[1] instanceof ClassRole r) {
                    roleMap.put(id, r);
                }
            }
        }

        return classes.stream()
                .map(c -> toClassItem(c, countMap.getOrDefault(c.getId(), 0), roleMap.get(c.getId())))
                .toList();
    }

    @Transactional(readOnly = true)
    public List<ClassMember> getClassMembers(UUID classId, UUID requestingUserId, ClassRole roleFilter,
            boolean isAdmin) {
        if (!classRepository.existsById(classId)) {
            throw ProblemException.notFound(CLASS_NOT_FOUND_MESSAGE);
        }
        if (!isAdmin && classMemberRepository.findByClazzIdAndUserId(classId, requestingUserId).isEmpty()) {
            throw ProblemException.notFound(CLASS_NOT_FOUND_MESSAGE);
        }

        List<ClassMemberEntity> members = roleFilter != null
                ? classMemberRepository.findByClazzIdAndRole(classId, roleFilter)
                : classMemberRepository.findByClazzId(classId);

        return members.stream().map(ClassService::toClassMember).toList();
    }

    @Transactional
    public ClassMember addClassStaff(UUID classId, AddClassStaffRequest request, UUID requestingUserId,
            boolean isAdmin) {
        ClassEntity clazz = classRepository.findById(classId)
                .orElseThrow(() -> ProblemException.notFound(CLASS_NOT_FOUND_MESSAGE));

        requireInstructorPermission(classId, requestingUserId, isAdmin);

        if (request.getRole() == dev.crucible.learning.api.generated.model.ClassRole.STUDENT) {
            throw ProblemException
                    .validationFailed("Chỉ được thêm vai trò INSTRUCTOR hoặc TEACHING_ASSISTANT qua API này");
        }

        String email = request.getEmail() != null ? request.getEmail().trim().toLowerCase(Locale.ROOT) : "";
        String fullName = request.getFullName() != null ? request.getFullName().trim() : "";
        if (email.isEmpty() || fullName.isEmpty()) {
            throw ProblemException.validationFailed("Email và họ tên không được để trống");
        }

        if (classMemberRepository.existsByClazzIdAndEmail(classId, email)) {
            throw ProblemException.conflict("MEMBER_ALREADY_EXISTS",
                    "Thành viên với email " + email + " đã có trong lớp");
        }

        ClassMemberEntity newMember = new ClassMemberEntity(
                clazz,
                null,
                ClassRole.valueOf(request.getRole().getValue()),
                null,
                fullName,
                email);

        ClassMemberEntity saved = classMemberRepository.save(newMember);
        return toClassMember(saved);
    }

    @Transactional
    public void removeClassMember(UUID classId, UUID memberId, UUID requestingUserId, boolean isAdmin) {
        ClassEntity clazz = classRepository.findById(classId)
                .orElseThrow(() -> ProblemException.notFound(CLASS_NOT_FOUND_MESSAGE));

        requireInstructorPermission(classId, requestingUserId, isAdmin);

        ClassMemberEntity member = classMemberRepository.findByIdAndClazzId(memberId, classId)
                .orElseThrow(() -> ProblemException.notFound("Không tìm thấy thành viên trong lớp"));

        if (member.getUserId() != null && member.getUserId().equals(clazz.getLeadInstructorId())) {
            throw ProblemException.validationFailed("Không thể xóa giảng viên phụ trách chính của lớp");
        }

        ClassRole removedRole = member.getRole();
        classMemberRepository.delete(member);
        if (removedRole == ClassRole.STUDENT && examReservationSyncService != null) {
            classMemberRepository.flush();
            examReservationSyncService.syncClassActiveExamsQuietly(classId);
        }
    }

    private ClassMemberEntity requireInstructorPermission(UUID classId, UUID requestingUserId, boolean isAdmin) {
        Optional<ClassMemberEntity> memberOpt = classMemberRepository.findByClazzIdAndUserId(classId, requestingUserId);
        if (!isAdmin) {
            ClassMemberEntity requester = memberOpt
                    .orElseThrow(() -> ProblemException.notFound(CLASS_NOT_FOUND_MESSAGE));
            if (requester.getRole() != ClassRole.INSTRUCTOR) {
                throw ProblemException.forbidden("Chỉ giảng viên phụ trách mới có quyền thực hiện thao tác này");
            }
            return requester;
        }
        return memberOpt.orElse(null);
    }

    private void syncClassQuotaAccount(ClassEntity clazz) {
        PutQuotaAccountRequest quotaReq = new PutQuotaAccountRequest(
                clazz.getWeeklyMinutes(),
                clazz.getMaxConcurrentSessions()).parentRef("instructor:" + clazz.getLeadInstructorId());

        try {
            quotaApi.putQuotaAccount(clazz.getQuotaAccountRef(), quotaReq);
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
                    // Phản hồi từ M1 không phải JSON hợp lệ
                }
            }
            if (code == null || code.isBlank()) {
                code = switch (status) {
                    case UNPROCESSABLE_CONTENT -> "QUOTA_CEILING_EXCEEDED";
                    case NOT_IMPLEMENTED -> "NOT_IMPLEMENTED";
                    default -> null;
                };
            }
            if (code != null && FORWARDED_M1_CODES.contains(code)) {
                if (detail == null || detail.isBlank()) {
                    detail = "Lỗi tài khoản hạn mức của lớp bên M1 (" + code + ")";
                }
                throw new ProblemException(status, code, detail);
            }
            log.error("Runtime quota sync failed for {} with status {} (code={})", clazz.getQuotaAccountRef(),
                    statusCode, code, ex);
            throw new ProblemException(
                    HttpStatus.INTERNAL_SERVER_ERROR,
                    "INTERNAL",
                    "Lỗi nội bộ khi đồng bộ tài khoản hạn mức của lớp");
        } catch (RestClientException ex) {
            log.error("Failed to connect to runtime-api for {}: {}", clazz.getQuotaAccountRef(), ex.getMessage(), ex);
            throw new ProblemException(
                    HttpStatus.INTERNAL_SERVER_ERROR,
                    "INTERNAL",
                    "Không thể kết nối tới dịch vụ quản lý tài nguyên");
        }
    }

    private void populateInstructorQuota(ClassItem item, UUID leadInstructorId) {
        if (leadInstructorId == null) {
            return;
        }
        try {
            var response = quotaApi.getQuotaAccount("instructor:" + leadInstructorId);
            QuotaAccount account = response != null ? response.getBody() : null;
            if (account != null) {
                item.setInstructorWeeklyMinutes(account.getWeeklyMinutes());
                item.setInstructorAllocatedWeeklyMinutes(
                        account.getAllocatedWeeklyMinutes() != null ? account.getAllocatedWeeklyMinutes() : 0);
            }
        } catch (Exception ex) {
            log.warn("Could not read instructor quota account instructor:{}: {}", leadInstructorId, ex.getMessage());
        }
    }

    private int countMembersOfClass(ClassEntity clazz) {
        if (clazz.getId() == null) {
            return 0;
        }
        return (int) classMemberRepository.countByClazzId(clazz.getId());
    }

    public static ClassItem toClassItem(ClassEntity entity) {
        return toClassItem(entity, 0, null);
    }

    public static ClassItem toClassItem(ClassEntity entity, int memberCount, ClassRole myRole) {
        ClassItem item = new ClassItem(
                entity.getId(),
                entity.getCode(),
                entity.getName(),
                entity.getSemester(),
                entity.getLeadInstructorId(),
                entity.getQuotaAccountRef(),
                entity.getWeeklyMinutes(),
                entity.getMaxConcurrentSessions(),
                dev.crucible.learning.api.generated.model.ClassStatus.fromValue(entity.getStatus().name()),
                memberCount,
                toOffsetDateTime(entity.getCreatedAt()),
                toOffsetDateTime(entity.getUpdatedAt()));
        if (myRole != null) {
            item.setMyRole(dev.crucible.learning.api.generated.model.ClassRole.fromValue(myRole.name()));
        }
        return item;
    }

    public static ClassMember toClassMember(ClassMemberEntity entity) {
        ClassMember member = new ClassMember(
                entity.getId(),
                entity.getClazz().getId(),
                dev.crucible.learning.api.generated.model.ClassRole.fromValue(entity.getRole().name()),
                entity.getFullName(),
                entity.getEmail(),
                ClassMember.LocaleEnum.fromValue(ClassMemberEntity.normalizeLocale(entity.getLocale())),
                toOffsetDateTime(entity.getCreatedAt()));
        member.setUserId(entity.getUserId());
        member.setStudentIdNumber(entity.getStudentIdNumber());
        member.setJoinedAt(toOffsetDateTime(entity.getJoinedAt()));
        return member;
    }

    private static OffsetDateTime toOffsetDateTime(Instant instant) {
        return instant != null ? instant.atOffset(ZoneOffset.UTC) : null;
    }
}
