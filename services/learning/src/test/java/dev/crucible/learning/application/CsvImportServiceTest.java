package dev.crucible.learning.application;

import dev.crucible.learning.api.ProblemException;
import dev.crucible.learning.api.generated.model.CsvImportCommitResponse;
import dev.crucible.learning.api.generated.model.CsvImportPreviewResponse;
import dev.crucible.learning.api.generated.model.CsvRowAction;
import dev.crucible.learning.api.generated.model.CsvRowError;
import dev.crucible.learning.api.generated.model.CsvRowErrorCode;
import dev.crucible.learning.domain.ClassEntity;
import dev.crucible.learning.domain.ClassMemberEntity;
import dev.crucible.learning.domain.ClassRole;
import dev.crucible.learning.infrastructure.persistence.ClassMemberRepository;
import dev.crucible.learning.infrastructure.persistence.ClassRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class CsvImportServiceTest {

    @Mock
    private ClassRepository classRepository;

    @Mock
    private ClassMemberRepository classMemberRepository;

    @InjectMocks
    private CsvImportService csvImportService;

    private UUID classId;
    private UUID instructorId;
    private ClassEntity clazz;

    @BeforeEach
    void setUp() {
        classId = UUID.randomUUID();
        instructorId = UUID.randomUUID();
        clazz = new ClassEntity("IT4060", "Hệ điều hành", "2026.1", instructorId, 1200, 30);
        clazz.setId(classId);
    }

    @Test
    @DisplayName("AC_L1_5 UC11: Phân tích CSV phát hiện mã lỗi theo từng dòng và phân biệt dòng thêm mới (CREATE) / cập nhật (UPDATE)")
    void parseAndValidate_detectsLineByLineErrorsAndDistinguishesCreateUpdate_AC_L1_5() {
        when(classRepository.findById(classId)).thenReturn(Optional.of(clazz));

        ClassMemberEntity existingStudent1 = new ClassMemberEntity(
                clazz, UUID.randomUUID(), ClassRole.STUDENT, "20210001", "Đã Có 1", "existing1@sis.hust.edu.vn"
        );
        existingStudent1.setId(UUID.randomUUID());

        ClassMemberEntity existingStudent2 = new ClassMemberEntity(
                clazz, null, ClassRole.STUDENT, "20210099", "Đã Có 2", "existing2@sis.hust.edu.vn"
        );
        existingStudent2.setId(UUID.randomUUID());

        when(classMemberRepository.findByClazzId(classId)).thenReturn(List.of(existingStudent1, existingStudent2));

        String csvContent = """
                student_id,full_name,email
                20210002,Nguyễn Văn Hợp Lệ,hop.le@sis.hust.edu.vn
                ,Trần Thiếu Mã,thieu.ma@sis.hust.edu.vn
                20210003,Lê Sai Email,email-khong-hop-le
                20210002,Phạm Trùng Mã Tệp,trung.tep@sis.hust.edu.vn
                20210001,Đã Có 1 Cập Nhật,updated1@sis.hust.edu.vn
                20210004,Đỗ Trùng Email Lớp,existing2@sis.hust.edu.vn
                """;

        CsvImportPreviewResponse result = csvImportService.parseAndValidate(
                classId, new ByteArrayInputStream(csvContent.getBytes(StandardCharsets.UTF_8))
        );

        assertThat(result.getTotalRows()).isEqualTo(6);
        assertThat(result.getValidRows()).isEqualTo(2);
        assertThat(result.getNewRows()).isEqualTo(1);
        assertThat(result.getUpdatedRows()).isEqualTo(1);
        assertThat(result.getErrorRows()).isEqualTo(4);
        assertThat(result.getValidStudents()).hasSize(2);
        assertThat(result.getValidStudents().get(0).getStudentId()).isEqualTo("20210002");
        assertThat(result.getValidStudents().get(0).getAction()).isEqualTo(CsvRowAction.CREATE);
        assertThat(result.getValidStudents().get(1).getStudentId()).isEqualTo("20210001");
        assertThat(result.getValidStudents().get(1).getAction()).isEqualTo(CsvRowAction.UPDATE);

        assertThat(result.getErrors()).anyMatch(e ->
                e.getLine() == 3
                        && e.getField() == CsvRowError.FieldEnum.STUDENT_ID
                        && e.getCode() == CsvRowErrorCode.MISSING_STUDENT_ID);
        assertThat(result.getErrors()).anyMatch(e ->
                e.getLine() == 4
                        && e.getField() == CsvRowError.FieldEnum.EMAIL
                        && e.getCode() == CsvRowErrorCode.INVALID_EMAIL
                        && "email-khong-hop-le".equals(e.getValue()));
        assertThat(result.getErrors()).anyMatch(e ->
                e.getLine() == 5
                        && e.getField() == CsvRowError.FieldEnum.STUDENT_ID
                        && e.getCode() == CsvRowErrorCode.DUPLICATE_STUDENT_ID_IN_FILE
                        && "20210002".equals(e.getValue()));
        assertThat(result.getErrors()).anyMatch(e ->
                e.getLine() == 7
                        && e.getField() == CsvRowError.FieldEnum.EMAIL
                        && e.getCode() == CsvRowErrorCode.DUPLICATE_EMAIL_IN_CLASS
                        && "existing2@sis.hust.edu.vn".equals(e.getValue()));
    }

    @Test
    @DisplayName("SC_002: Tự nhận diện dấu chấm phẩy (;), báo đúng số dòng thực tế sau dòng trống, kiểm tra độ dài cột")
    void parseAndValidate_semicolonDelimiterBlankLinesAndMaxLengths_SC_002() {
        when(classRepository.findById(classId)).thenReturn(Optional.of(clazz));
        when(classMemberRepository.findByClazzId(classId)).thenReturn(List.of());

        String longStudentId = "S".repeat(40);
        String longName = "N".repeat(300);
        String csvContent = "student_id;full_name;email\n"
                + "20220001;Nguyễn Văn A;a@sis.hust.edu.vn\n"
                + "\n"
                + "   \n"
                + ";Thiếu Mã Ở Dòng 5;b@sis.hust.edu.vn\n"
                + longStudentId + ";" + longName + ";c@sis.hust.edu.vn\n";

        CsvImportPreviewResponse result = csvImportService.parseAndValidate(
                classId, new ByteArrayInputStream(csvContent.getBytes(StandardCharsets.UTF_8))
        );

        assertThat(result.getTotalRows()).isEqualTo(3);
        assertThat(result.getValidRows()).isEqualTo(1);
        assertThat(result.getErrorRows()).isEqualTo(2);
        assertThat(result.getErrors()).anyMatch(e ->
                e.getLine() == 5 && e.getCode() == CsvRowErrorCode.MISSING_STUDENT_ID);
        assertThat(result.getErrors()).anyMatch(e ->
                e.getLine() == 6 && e.getCode() == CsvRowErrorCode.STUDENT_ID_TOO_LONG);
        assertThat(result.getErrors()).anyMatch(e ->
                e.getLine() == 6 && e.getCode() == CsvRowErrorCode.FULL_NAME_TOO_LONG);
    }

    @Test
    @DisplayName("Tệp CSV chỉ có dòng tiêu đề trả 400 CSV_EMPTY")
    void parseAndValidate_headerOnly_throwsCsvEmpty() {
        when(classRepository.findById(classId)).thenReturn(Optional.of(clazz));
        when(classMemberRepository.findByClazzId(classId)).thenReturn(List.of());

        String headerOnlyCsv = "student_id,full_name,email\n   \n";

        assertThatThrownBy(() -> csvImportService.parseAndValidate(
                classId, new ByteArrayInputStream(headerOnlyCsv.getBytes(StandardCharsets.UTF_8))
        ))
                .isInstanceOf(ProblemException.class)
                .satisfies(ex -> assertThat(((ProblemException) ex).getCode()).isEqualTo("CSV_EMPTY"));
    }

    @Test
    @DisplayName("Từ chối tệp CSV sai cú pháp (ngoặc kép không đóng) với mã CSV_MALFORMED")
    void parseAndValidate_unclosedQuote_throwsCsvMalformed() {
        when(classRepository.findById(classId)).thenReturn(Optional.of(clazz));
        when(classMemberRepository.findByClazzId(classId)).thenReturn(List.of());

        String malformedCsv = "student_id,full_name,email\n20220001,\"Nguyen Van A,a@sis.hust.edu.vn";

        assertThatThrownBy(() -> csvImportService.parseAndValidate(
                classId, new ByteArrayInputStream(malformedCsv.getBytes(StandardCharsets.UTF_8))
        ))
                .isInstanceOf(ProblemException.class)
                .satisfies(ex -> assertThat(((ProblemException) ex).getCode()).isEqualTo("CSV_MALFORMED"));
    }

    @Test
    @DisplayName("Hiệu năng O(N): Phân tích tệp CSV ~1,9 MB (~68.000 dòng) hoàn thành dưới 1,5 giây")
    void parseAndValidate_near2MbFile_completesUnder1500Ms() {
        when(classRepository.findById(classId)).thenReturn(Optional.of(clazz));
        when(classMemberRepository.findByClazzId(classId)).thenReturn(List.of());

        StringBuilder sb = new StringBuilder(2_000_000);
        sb.append("student_id,full_name,email\n");
        int rows = 0;
        while (sb.length() < 1_900_000) {
            rows++;
            sb.append(rows).append(",SV ").append(rows).append(",s").append(rows).append("@hust.vn\n");
        }
        byte[] csvBytes = sb.toString().getBytes(StandardCharsets.UTF_8);

        long startNanos = System.nanoTime();
        CsvImportPreviewResponse preview = csvImportService.parseAndValidate(
                classId, new ByteArrayInputStream(csvBytes)
        );
        long elapsedMs = (System.nanoTime() - startNanos) / 1_000_000;

        assertThat(preview.getTotalRows()).isEqualTo(rows);
        assertThat(preview.getValidRows()).isEqualTo(rows);
        assertThat(elapsedMs).isLessThan(1500L);
    }

    @Test
    @DisplayName("UC11 nhánh 2a & 3a: commitImport với skipErrors=true bỏ qua dòng lỗi, cập nhật dòng trùng mã SV và giữ nguyên user_id")
    @SuppressWarnings("unchecked")
    void commitImport_skipErrorsAndUpsertExistingStudent_preservesUserId() {
        when(classRepository.findById(classId)).thenReturn(Optional.of(clazz));
        ClassMemberEntity instructor = new ClassMemberEntity(clazz, instructorId, ClassRole.INSTRUCTOR, null, "GV", "gv@hust.edu.vn");
        when(classMemberRepository.findByClazzIdAndUserId(classId, instructorId)).thenReturn(Optional.of(instructor));

        UUID linkedUserId = UUID.randomUUID();
        ClassMemberEntity existingStudent = new ClassMemberEntity(
                clazz, linkedUserId, ClassRole.STUDENT, "20210001", "Tên Cũ", "old@sis.hust.edu.vn"
        );
        existingStudent.setId(UUID.randomUUID());
        when(classMemberRepository.findByClazzId(classId)).thenReturn(List.of(instructor, existingStudent));

        String csvContent = """
                student_id,full_name,email
                20210001,Tên Mới Đã Sửa,new@sis.hust.edu.vn
                20210002,Sinh Viên Mới,sv2@sis.hust.edu.vn
                ,Dòng Lỗi Bị Bỏ Qua,bad@sis.hust.edu.vn
                """;

        CsvImportCommitResponse response = csvImportService.commitImport(
                classId,
                new ByteArrayInputStream(csvContent.getBytes(StandardCharsets.UTF_8)),
                true,
                instructorId,
                false
        );

        assertThat(response.getImportedCount()).isEqualTo(2);
        assertThat(response.getCreatedCount()).isEqualTo(1);
        assertThat(response.getUpdatedCount()).isEqualTo(1);

        ArgumentCaptor<List<ClassMemberEntity>> captor = ArgumentCaptor.forClass(List.class);
        verify(classMemberRepository).saveAll(captor.capture());
        List<ClassMemberEntity> saved = captor.getValue();
        assertThat(saved).hasSize(2);
        assertThat(existingStudent.getFullName()).isEqualTo("Tên Mới Đã Sửa");
        assertThat(existingStudent.getEmail()).isEqualTo("new@sis.hust.edu.vn");
        assertThat(existingStudent.getUserId()).isEqualTo(linkedUserId);
    }

    @Test
    @DisplayName("AC_L1_5: Đọc tệp CSV UTF-8 có BOM (EF BB BF) xuất từ Excel không bị báo lỗi tiêu đề")
    void parseAndValidate_handlesUtf8BomFromExcel_AC_L1_5() {
        when(classRepository.findById(classId)).thenReturn(Optional.of(clazz));
        when(classMemberRepository.findByClazzId(classId)).thenReturn(List.of());

        String csvWithBom = "\uFEFFstudent_id,full_name,email\r\n20225001,Nguyễn Văn Ánh,anh.nv225001@sis.hust.edu.vn\r\n";
        byte[] bytes = csvWithBom.getBytes(StandardCharsets.UTF_8);

        CsvImportPreviewResponse result = csvImportService.parseAndValidate(
                classId, new ByteArrayInputStream(bytes)
        );

        assertThat(result.getTotalRows()).isEqualTo(1);
        assertThat(result.getValidRows()).isEqualTo(1);
        assertThat(result.getErrorRows()).isEqualTo(0);
        assertThat(result.getValidStudents().getFirst().getStudentId()).isEqualTo("20225001");
        assertThat(result.getValidStudents().getFirst().getFullName()).isEqualTo("Nguyễn Văn Ánh");
    }

    @Test
    @DisplayName("Từ chối tệp CSV thiếu cột tiêu đề bắt buộc với mã CSV_HEADER_INVALID")
    void parseAndValidate_invalidHeader_throwsCsvHeaderInvalid() {
        when(classRepository.findById(classId)).thenReturn(Optional.of(clazz));
        when(classMemberRepository.findByClazzId(classId)).thenReturn(List.of());

        String badCsv = "id,ten\n1,Nguyen A";

        assertThatThrownBy(() -> csvImportService.parseAndValidate(
                classId, new ByteArrayInputStream(badCsv.getBytes(StandardCharsets.UTF_8))
        ))
                .isInstanceOf(ProblemException.class)
                .satisfies(ex -> assertThat(((ProblemException) ex).getCode()).isEqualTo("CSV_HEADER_INVALID"));
    }

    @Test
    @DisplayName("Xem trước CSV kiểm tra quyền: người ngoài lớp nhận 404 NOT_FOUND, trợ giảng nhận 403 FORBIDDEN")
    void previewImport_outsiderGets404_assistantGets403() {
        UUID outsiderId = UUID.randomUUID();
        UUID assistantId = UUID.randomUUID();
        ClassMemberEntity assistant = new ClassMemberEntity(clazz, assistantId, ClassRole.TEACHING_ASSISTANT, null, "TA", "ta@hust.edu.vn");

        when(classRepository.findById(classId)).thenReturn(Optional.of(clazz));
        when(classMemberRepository.findByClazzIdAndUserId(classId, outsiderId)).thenReturn(Optional.empty());
        when(classMemberRepository.findByClazzIdAndUserId(classId, assistantId)).thenReturn(Optional.of(assistant));

        String csvContent = "student_id,full_name,email\n20210002,Nguyen A,a@sis.hust.edu.vn";

        assertThatThrownBy(() -> csvImportService.previewImport(
                classId,
                new ByteArrayInputStream(csvContent.getBytes(StandardCharsets.UTF_8)),
                outsiderId,
                false
        ))
                .isInstanceOf(ProblemException.class)
                .satisfies(ex -> assertThat(((ProblemException) ex).getCode()).isEqualTo("NOT_FOUND"));

        assertThatThrownBy(() -> csvImportService.previewImport(
                classId,
                new ByteArrayInputStream(csvContent.getBytes(StandardCharsets.UTF_8)),
                assistantId,
                false
        ))
                .isInstanceOf(ProblemException.class)
                .satisfies(ex -> assertThat(((ProblemException) ex).getCode()).isEqualTo("FORBIDDEN"));
    }
}
