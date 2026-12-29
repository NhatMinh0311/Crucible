package dev.crucible.learning.application;

import dev.crucible.learning.api.ProblemException;
import dev.crucible.learning.api.generated.model.ClassGradebookResponse;
import dev.crucible.learning.api.generated.model.GradebookCell;
import dev.crucible.learning.api.generated.model.GradebookColumn;
import dev.crucible.learning.api.generated.model.GradebookRow;
import dev.crucible.learning.domain.*;
import dev.crucible.learning.infrastructure.persistence.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.*;
import java.util.stream.Collectors;

/**
 * Nghiệp vụ tổng hợp bảng điểm lớp (bài tập + kỳ thi) và xuất CSV UTF-8 BOM (L10, SCR-30).
 */
@Service
public class GradebookService {

    private static final String CLASS_NOT_FOUND = "Không tìm thấy lớp học";

    private final ClassRepository classRepository;
    private final ClassMemberRepository classMemberRepository;
    private final AssignmentRepository assignmentRepository;
    private final ExamRepository examRepository;
    private final LearningAttemptRepository learningAttemptRepository;
    private final IncidentReportRepository incidentReportRepository;

    public GradebookService(ClassRepository classRepository,
                            ClassMemberRepository classMemberRepository,
                            AssignmentRepository assignmentRepository,
                            ExamRepository examRepository,
                            LearningAttemptRepository learningAttemptRepository,
                            IncidentReportRepository incidentReportRepository) {
        this.classRepository = classRepository;
        this.classMemberRepository = classMemberRepository;
        this.assignmentRepository = assignmentRepository;
        this.examRepository = examRepository;
        this.learningAttemptRepository = learningAttemptRepository;
        this.incidentReportRepository = incidentReportRepository;
    }

    @Transactional(readOnly = true)
    public ClassGradebookResponse getClassGradebook(UUID classId, UUID requestingUserId, boolean isAdmin) {
        ClassEntity clazz = classRepository.findById(classId)
                .orElseThrow(() -> ProblemException.notFound(CLASS_NOT_FOUND));

        boolean canPublish = isAdmin;
        if (!isAdmin) {
            ClassMemberEntity member = classMemberRepository.findByClazzIdAndUserId(classId, requestingUserId)
                    .orElseThrow(() -> ProblemException.notFound(CLASS_NOT_FOUND));
            if (member.getRole() == ClassRole.STUDENT) {
                throw ProblemException.forbidden("Chỉ giảng viên và trợ giảng của lớp mới có quyền xem bảng điểm lớp");
            }
            canPublish = member.getRole() == ClassRole.INSTRUCTOR;
        }

        List<AssignmentEntity> assignments = assignmentRepository.findByClassIdOrderByDueAtAscCreatedAtAsc(classId);
        List<ExamEntity> exams = examRepository.findByClassIdOrderByStartTimeDesc(classId).stream()
                .filter(e -> e.getStatus() != ExamStatus.CANCELLED)
                .sorted(Comparator.comparing(ExamEntity::getStartTime))
                .toList();

        List<GradebookColumn> columns = new ArrayList<>();
        for (AssignmentEntity a : assignments) {
            GradebookColumn col = new GradebookColumn(
                    a.getId(), GradebookColumn.TypeEnum.ASSIGNMENT, a.getTitle(), BigDecimal.valueOf(100)
            );
            columns.add(col);
        }
        for (ExamEntity e : exams) {
            GradebookColumn col = new GradebookColumn(
                    e.getId(), GradebookColumn.TypeEnum.EXAM, e.getTitle(), BigDecimal.valueOf(100)
            );
            col.setStatus(e.getStatus().name());
            columns.add(col);
        }

        // Lượt bài tập: lấy điểm cao nhất (BR-M3.04)
        Map<String, LearningAttemptEntity> bestAssignmentAttempt = new HashMap<>();
        if (!assignments.isEmpty()) {
            List<UUID> assignmentIds = assignments.stream().map(AssignmentEntity::getId).toList();
            for (LearningAttemptEntity att : learningAttemptRepository
                    .findByContextTypeAndContextIdIn(AttemptContextType.ASSIGNMENT, assignmentIds)) {
                String key = att.getUserId() + ":" + att.getContextId();
                bestAssignmentAttempt.merge(key, att, (cur, next) -> {
                    BigDecimal curScore = effectiveScore(cur);
                    BigDecimal nextScore = effectiveScore(next);
                    if (curScore == null) return next;
                    if (nextScore == null) return cur;
                    return nextScore.compareTo(curScore) > 0 ? next : cur;
                });
            }
        }

        // Lượt thi + biên bản đã quyết định
        Map<String, LearningAttemptEntity> examAttemptMap = new HashMap<>();
        Map<String, IncidentConclusion> examIncidentMap = new HashMap<>();
        if (!exams.isEmpty()) {
            List<UUID> examIds = exams.stream().map(ExamEntity::getId).toList();
            for (LearningAttemptEntity att : learningAttemptRepository
                    .findByContextTypeAndContextIdIn(AttemptContextType.EXAM, examIds)) {
                String key = att.getUserId() + ":" + att.getContextId();
                examAttemptMap.merge(key, att, (a, b) -> a.getAttemptNumber() >= b.getAttemptNumber() ? a : b);
            }
            for (IncidentReportEntity r : incidentReportRepository.findByExamIdIn(examIds)) {
                if (r.getStatus() == IncidentStatus.DECIDED && r.getConclusion() != null) {
                    String key = r.getUserId() + ":" + r.getExamId();
                    // Ưu tiên VOIDED > WARNED > DISMISSED
                    examIncidentMap.merge(key, r.getConclusion(), (cur, next) ->
                            incidentSeverity(next) > incidentSeverity(cur) ? next : cur);
                }
            }
        }

        List<ClassMemberEntity> students = classMemberRepository.findByClazzIdAndRole(classId, ClassRole.STUDENT).stream()
                .sorted(Comparator
                        .comparing((ClassMemberEntity m) -> m.getStudentIdNumber() != null ? m.getStudentIdNumber() : "")
                        .thenComparing(m -> m.getFullName() != null ? m.getFullName() : ""))
                .toList();

        List<GradebookRow> rows = new ArrayList<>(students.size());
        for (ClassMemberEntity stu : students) {
            List<GradebookCell> cells = new ArrayList<>(columns.size());
            for (AssignmentEntity a : assignments) {
                LearningAttemptEntity att = stu.getUserId() != null
                        ? bestAssignmentAttempt.get(stu.getUserId() + ":" + a.getId()) : null;
                GradebookCell cell = new GradebookCell(a.getId());
                if (att != null) {
                    cell.setAttemptId(att.getAttemptId());
                    cell.setScore(effectiveScore(att));
                    cell.setMaxScore(att.getMaxScore());
                    cell.setState(att.getState().name());
                }
                cells.add(cell);
            }
            for (ExamEntity e : exams) {
                String key = stu.getUserId() != null ? stu.getUserId() + ":" + e.getId() : "";
                LearningAttemptEntity att = stu.getUserId() != null ? examAttemptMap.get(key) : null;
                GradebookCell cell = new GradebookCell(e.getId());
                if (att != null) {
                    cell.setAttemptId(att.getAttemptId());
                    cell.setScore(effectiveScore(att));
                    cell.setMaxScore(att.getMaxScore());
                    cell.setState(att.getState().name());
                }
                IncidentConclusion conclusion = examIncidentMap.get(key);
                if (conclusion != null) {
                    cell.setIncidentConclusion(dev.crucible.learning.api.generated.model.IncidentConclusion.fromValue(conclusion.name()));
                }
                cells.add(cell);
            }

            GradebookRow row = new GradebookRow(stu.getId(), stu.getFullName(), stu.getEmail(), cells);
            row.setUserId(stu.getUserId());
            row.setStudentIdNumber(stu.getStudentIdNumber());
            rows.add(row);
        }

        return new ClassGradebookResponse(
                clazz.getId(),
                clazz.getCode(),
                clazz.getName(),
                canPublish,
                columns,
                rows
        );
    }

    @Transactional(readOnly = true)
    public String exportClassGradebookCsv(UUID classId, UUID requestingUserId, boolean isAdmin) {
        ClassGradebookResponse gb = getClassGradebook(classId, requestingUserId, isAdmin);
        StringBuilder sb = new StringBuilder();
        sb.append('\uFEFF'); // UTF-8 BOM để mở tiếng Việt chuẩn trên Excel

        List<String> headers = new ArrayList<>();
        headers.add("MSSV");
        headers.add("Họ tên");
        headers.add("Email");
        for (GradebookColumn col : gb.getColumns()) {
            headers.add(col.getTitle());
        }
        sb.append(headers.stream().map(GradebookService::escapeCsv).collect(Collectors.joining(","))).append("\r\n");

        for (GradebookRow row : gb.getRows()) {
            List<String> values = new ArrayList<>();
            values.add(row.getStudentIdNumber() != null ? row.getStudentIdNumber() : "");
            values.add(row.getFullName() != null ? row.getFullName() : "");
            values.add(row.getEmail() != null ? row.getEmail() : "");
            for (GradebookCell cell : row.getCells()) {
                values.add(cell.getScore() != null ? cell.getScore().stripTrailingZeros().toPlainString() : "");
            }
            sb.append(values.stream().map(GradebookService::escapeCsv).collect(Collectors.joining(","))).append("\r\n");
        }
        return sb.toString();
    }

    private static BigDecimal effectiveScore(LearningAttemptEntity att) {
        return att.getFinalScore() != null ? att.getFinalScore() : att.getRawScore();
    }

    private static int incidentSeverity(IncidentConclusion c) {
        return switch (c) {
            case VOIDED -> 3;
            case WARNED -> 2;
            case DISMISSED -> 1;
        };
    }

    private static String escapeCsv(String raw) {
        if (raw == null) return "";
        if (raw.contains(",") || raw.contains("\"") || raw.contains("\n") || raw.contains("\r")) {
            return "\"" + raw.replace("\"", "\"\"") + "\"";
        }
        return raw;
    }
}
