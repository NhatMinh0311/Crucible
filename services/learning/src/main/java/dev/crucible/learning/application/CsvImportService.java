package dev.crucible.learning.application;

import dev.crucible.learning.api.ProblemException;
import dev.crucible.learning.api.generated.model.*;
import dev.crucible.learning.domain.ClassEntity;
import dev.crucible.learning.domain.ClassMemberEntity;
import dev.crucible.learning.domain.ClassRole;
import dev.crucible.learning.infrastructure.persistence.ClassMemberRepository;
import dev.crucible.learning.infrastructure.persistence.ClassRepository;
import org.apache.commons.csv.CSVFormat;
import org.apache.commons.csv.CSVParser;
import org.apache.commons.csv.CSVRecord;
import org.apache.commons.io.input.BOMInputStream;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.io.InputStream;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.regex.Pattern;

@Service
public class CsvImportService {

    private static final Pattern EMAIL_PATTERN = Pattern.compile("^[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}$");
    private static final int MAX_STUDENT_ID_LENGTH = 32;
    private static final int MAX_FULL_NAME_LENGTH = 255;
    private static final int MAX_EMAIL_LENGTH = 255;
    private static final String CLASS_NOT_FOUND_MESSAGE = "Không tìm thấy lớp học";

    private final ClassRepository classRepository;
    private final ClassMemberRepository classMemberRepository;
    private final ExamReservationSyncService examReservationSyncService;

    public CsvImportService(ClassRepository classRepository,
                            ClassMemberRepository classMemberRepository) {
        this(classRepository, classMemberRepository, null);
    }

    @Autowired
    public CsvImportService(ClassRepository classRepository,
                            ClassMemberRepository classMemberRepository,
                            ExamReservationSyncService examReservationSyncService) {
        this.classRepository = classRepository;
        this.classMemberRepository = classMemberRepository;
        this.examReservationSyncService = examReservationSyncService;
    }

    @Transactional(readOnly = true)
    public CsvImportPreviewResponse previewImport(UUID classId, InputStream csvInputStream, UUID requestingUserId, boolean isAdmin) {
        ClassEntity clazz = classRepository.findById(classId)
                .orElseThrow(() -> ProblemException.notFound(CLASS_NOT_FOUND_MESSAGE));

        requireInstructorPermission(clazz.getId(), requestingUserId, isAdmin);
        return parseAndValidate(classId, csvInputStream);
    }

    public CsvImportPreviewResponse parseAndValidate(UUID classId, InputStream csvInputStream) {
        classRepository.findById(classId)
                .orElseThrow(() -> ProblemException.notFound(CLASS_NOT_FOUND_MESSAGE));

        List<CsvRowError> errors = new ArrayList<>();
        List<CsvStudentRow> validRows = new ArrayList<>();

        Set<String> seenStudentIds = new HashSet<>();
        Set<String> seenEmails = new HashSet<>();

        Map<String, ClassMemberEntity> existingByEmail = new HashMap<>();
        Map<String, ClassMemberEntity> existingByStudentId = new HashMap<>();
        for (ClassMemberEntity m : classMemberRepository.findByClazzId(classId)) {
            if (m.getEmail() != null) {
                existingByEmail.put(m.getEmail().toLowerCase(Locale.ROOT), m);
            }
            if (m.getStudentIdNumber() != null) {
                existingByStudentId.put(m.getStudentIdNumber().toLowerCase(Locale.ROOT), m);
            }
        }

        int newRows = 0;
        int updatedRows = 0;
        int errorRowCount = 0;

        try (BOMInputStream bomStream = BOMInputStream.builder().setInputStream(csvInputStream).get()) {
            String rawContent = new String(bomStream.readAllBytes(), StandardCharsets.UTF_8);
            String content = rawContent.replace("\r\n", "\n").replace("\r", "\n");
            if (content.isBlank()) {
                throw ProblemException.badRequest("CSV_EMPTY", "Tệp CSV không chứa dữ liệu sinh viên");
            }

            char delimiter = detectDelimiter(content);

            try (CSVParser parser = CSVFormat.DEFAULT.builder()
                    .setDelimiter(delimiter)
                    .setTrim(true)
                    .setIgnoreEmptyLines(false)
                    .build()
                    .parse(new StringReader(content))) {

                boolean headerFound = false;
                int studentIdCol = -1;
                int fullNameCol = -1;
                int emailCol = -1;
                int dataRowCount = 0;
                int lastPos = 0;
                int currentLine = 1;

                for (CSVRecord record : parser) {
                    int currPos = (int) record.getCharacterPosition();
                    currentLine += countNewlinesBetween(content, lastPos, currPos);
                    lastPos = currPos;

                    if (isBlankRecord(record)) {
                        continue;
                    }

                    int lineNum = currentLine;

                    if (!headerFound) {
                        headerFound = true;
                        studentIdCol = findColumnIndex(record, "student_id", "mssv", "studentId");
                        fullNameCol = findColumnIndex(record, "full_name", "hoten", "name", "fullName");
                        emailCol = findColumnIndex(record, "email", "mail");

                        if (studentIdCol < 0 || fullNameCol < 0 || emailCol < 0) {
                            throw ProblemException.badRequest(
                                    "CSV_HEADER_INVALID",
                                    "Tiêu đề CSV không đúng định dạng. Cần chứa các cột: student_id, full_name, email");
                        }
                        continue;
                    }

                    dataRowCount++;
                    String studentId = getCell(record, studentIdCol);
                    String fullName = getCell(record, fullNameCol);
                    String email = getCell(record, emailCol).toLowerCase(Locale.ROOT);

                    boolean lineHasError = false;
                    String studentIdKey = studentId.toLowerCase(Locale.ROOT);
                    ClassMemberEntity existingStudent = !studentId.isEmpty() ? existingByStudentId.get(studentIdKey) : null;

                    if (studentId.isEmpty()) {
                        addError(errors, lineNum, CsvRowError.FieldEnum.STUDENT_ID, CsvRowErrorCode.MISSING_STUDENT_ID, null);
                        lineHasError = true;
                    } else if (studentId.length() > MAX_STUDENT_ID_LENGTH) {
                        addError(errors, lineNum, CsvRowError.FieldEnum.STUDENT_ID, CsvRowErrorCode.STUDENT_ID_TOO_LONG, studentId);
                        lineHasError = true;
                    } else if (!seenStudentIds.add(studentIdKey)) {
                        addError(errors, lineNum, CsvRowError.FieldEnum.STUDENT_ID, CsvRowErrorCode.DUPLICATE_STUDENT_ID_IN_FILE, studentId);
                        lineHasError = true;
                    }

                    if (fullName.isEmpty()) {
                        addError(errors, lineNum, CsvRowError.FieldEnum.FULL_NAME, CsvRowErrorCode.MISSING_FULL_NAME, null);
                        lineHasError = true;
                    } else if (fullName.length() > MAX_FULL_NAME_LENGTH) {
                        addError(errors, lineNum, CsvRowError.FieldEnum.FULL_NAME, CsvRowErrorCode.FULL_NAME_TOO_LONG, fullName);
                        lineHasError = true;
                    }

                    if (email.isEmpty()) {
                        addError(errors, lineNum, CsvRowError.FieldEnum.EMAIL, CsvRowErrorCode.MISSING_EMAIL, null);
                        lineHasError = true;
                    } else if (email.length() > MAX_EMAIL_LENGTH) {
                        addError(errors, lineNum, CsvRowError.FieldEnum.EMAIL, CsvRowErrorCode.EMAIL_TOO_LONG, email);
                        lineHasError = true;
                    } else if (!EMAIL_PATTERN.matcher(email).matches()) {
                        addError(errors, lineNum, CsvRowError.FieldEnum.EMAIL, CsvRowErrorCode.INVALID_EMAIL, email);
                        lineHasError = true;
                    } else if (!seenEmails.add(email)) {
                        addError(errors, lineNum, CsvRowError.FieldEnum.EMAIL, CsvRowErrorCode.DUPLICATE_EMAIL_IN_FILE, email);
                        lineHasError = true;
                    } else {
                        ClassMemberEntity emailOwner = existingByEmail.get(email);
                        if (emailOwner != null && !isSameMember(emailOwner, existingStudent)) {
                            addError(errors, lineNum, CsvRowError.FieldEnum.EMAIL, CsvRowErrorCode.DUPLICATE_EMAIL_IN_CLASS, email);
                            lineHasError = true;
                        }
                    }

                    if (lineHasError) {
                        errorRowCount++;
                    } else {
                        CsvRowAction action = (existingStudent != null) ? CsvRowAction.UPDATE : CsvRowAction.CREATE;
                        if (action == CsvRowAction.UPDATE) {
                            updatedRows++;
                        } else {
                            newRows++;
                        }
                        validRows.add(new CsvStudentRow(lineNum, studentId, fullName, email, action));
                    }
                }

                if (!headerFound || dataRowCount == 0) {
                    throw ProblemException.badRequest("CSV_EMPTY", "Tệp CSV không chứa dữ liệu sinh viên");
                }
            }
        } catch (ProblemException pe) {
            throw pe;
        } catch (Exception e) {
            throw ProblemException.badRequest("CSV_MALFORMED", "Lỗi đọc tệp CSV: " + e.getMessage());
        }

        int total = validRows.size() + errorRowCount;

        return new CsvImportPreviewResponse(total, validRows.size(), newRows, updatedRows, errorRowCount, validRows, errors);
    }

    @Transactional
    public CsvImportCommitResponse commitImport(UUID classId, InputStream csvInputStream, UUID requestingUserId, boolean isAdmin) {
        return commitImport(classId, csvInputStream, false, requestingUserId, isAdmin);
    }

    @Transactional
    public CsvImportCommitResponse commitImport(UUID classId,
                                                InputStream csvInputStream,
                                                boolean skipErrors,
                                                UUID requestingUserId,
                                                boolean isAdmin) {
        ClassEntity clazz = classRepository.findById(classId)
                .orElseThrow(() -> ProblemException.notFound(CLASS_NOT_FOUND_MESSAGE));

        requireInstructorPermission(classId, requestingUserId, isAdmin);

        CsvImportPreviewResponse preview = parseAndValidate(classId, csvInputStream);
        if (!preview.getErrors().isEmpty() && !skipErrors) {
            throw ProblemException.badRequest(
                    "CSV_HAS_ROW_ERRORS",
                    "Tệp CSV có " + preview.getErrorRows() + " dòng lỗi, không thể nhập danh sách");
        }
        if (preview.getValidStudents().isEmpty()) {
            throw ProblemException.badRequest("CSV_EMPTY", "Không có dòng sinh viên hợp lệ nào để nhập");
        }

        Map<String, ClassMemberEntity> existingByStudentId = new HashMap<>();
        for (ClassMemberEntity m : classMemberRepository.findByClazzId(classId)) {
            if (m.getStudentIdNumber() != null) {
                existingByStudentId.put(m.getStudentIdNumber().toLowerCase(Locale.ROOT), m);
            }
        }

        List<ClassMemberEntity> toSave = new ArrayList<>();
        int createdCount = 0;
        int updatedCount = 0;

        for (CsvStudentRow row : preview.getValidStudents()) {
            String key = row.getStudentId().toLowerCase(Locale.ROOT);
            ClassMemberEntity existing = existingByStudentId.get(key);
            if (existing != null) {
                existing.setFullName(row.getFullName());
                existing.setEmail(row.getEmail());
                toSave.add(existing);
                updatedCount++;
            } else {
                toSave.add(new ClassMemberEntity(
                        clazz,
                        null,
                        ClassRole.STUDENT,
                        row.getStudentId(),
                        row.getFullName(),
                        row.getEmail()
                ));
                createdCount++;
            }
        }

        classMemberRepository.saveAll(toSave);
        if (createdCount > 0 && examReservationSyncService != null) {
            classMemberRepository.flush();
            examReservationSyncService.syncClassActiveExamsQuietly(classId);
        }
        return new CsvImportCommitResponse(toSave.size())
                .createdCount(createdCount)
                .updatedCount(updatedCount);
    }

    private void requireInstructorPermission(UUID classId, UUID requestingUserId, boolean isAdmin) {
        if (!isAdmin) {
            ClassMemberEntity requester = classMemberRepository.findByClazzIdAndUserId(classId, requestingUserId)
                    .orElseThrow(() -> ProblemException.notFound(CLASS_NOT_FOUND_MESSAGE));
            if (requester.getRole() != ClassRole.INSTRUCTOR) {
                throw ProblemException.forbidden("Chỉ giảng viên phụ trách mới có quyền nhập danh sách sinh viên");
            }
        }
    }

    private static void addError(List<CsvRowError> errors,
                                 int line,
                                 CsvRowError.FieldEnum field,
                                 CsvRowErrorCode code,
                                 String value) {
        CsvRowError err = new CsvRowError(line, field, code);
        if (value != null) {
            err.setValue(value);
        }
        errors.add(err);
    }

    private static boolean isSameMember(ClassMemberEntity a, ClassMemberEntity b) {
        if (a == null || b == null) {
            return false;
        }
        if (a == b) {
            return true;
        }
        if (a.getId() != null && b.getId() != null) {
            return a.getId().equals(b.getId());
        }
        if (a.getStudentIdNumber() != null && b.getStudentIdNumber() != null) {
            return a.getStudentIdNumber().equalsIgnoreCase(b.getStudentIdNumber());
        }
        return false;
    }

    private static char detectDelimiter(String content) {
        int start = 0;
        int len = content.length();
        while (start < len) {
            int end = content.indexOf('\n', start);
            if (end < 0) {
                end = len;
            }
            String line = content.substring(start, end).trim();
            if (!line.isEmpty()) {
                int commas = countChar(line, ',');
                int semicolons = countChar(line, ';');
                int tabs = countChar(line, '\t');
                if (semicolons > commas && semicolons >= 2) {
                    return ';';
                }
                if (tabs > commas && tabs >= 2) {
                    return '\t';
                }
                return ',';
            }
            start = end + 1;
        }
        return ',';
    }

    private static int countChar(String s, char ch) {
        int count = 0;
        for (int i = 0; i < s.length(); i++) {
            if (s.charAt(i) == ch) {
                count++;
            }
        }
        return count;
    }

    private static int countNewlinesBetween(String content, int from, int to) {
        int start = Math.max(0, from);
        int end = Math.min(Math.max(start, to), content.length());
        int count = 0;
        for (int i = start; i < end; i++) {
            if (content.charAt(i) == '\n') {
                count++;
            }
        }
        return count;
    }

    private static boolean isBlankRecord(CSVRecord record) {
        if (record.size() == 0) {
            return true;
        }
        for (String val : record) {
            if (val != null && !val.trim().isEmpty()) {
                return false;
            }
        }
        return true;
    }

    private static int findColumnIndex(CSVRecord headerRecord, String... candidates) {
        for (String c : candidates) {
            for (int i = 0; i < headerRecord.size(); i++) {
                String h = headerRecord.get(i);
                if (h != null && h.trim().equalsIgnoreCase(c)) {
                    return i;
                }
            }
        }
        return -1;
    }

    private static String getCell(CSVRecord record, int index) {
        if (index < 0 || index >= record.size()) {
            return "";
        }
        String raw = record.get(index);
        return raw != null ? raw.trim() : "";
    }
}
