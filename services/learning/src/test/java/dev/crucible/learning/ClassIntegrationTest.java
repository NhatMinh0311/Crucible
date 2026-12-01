package dev.crucible.learning;

import dev.crucible.learning.domain.ClassMemberEntity;
import dev.crucible.learning.infrastructure.persistence.ClassMemberRepository;
import dev.crucible.learning.infrastructure.persistence.ClassRepository;
import dev.crucible.learning.infrastructure.runtime.generated.QuotaApi;
import dev.crucible.learning.infrastructure.runtime.generated.model.QuotaAccount;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.client.RestClientResponseException;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.nio.charset.StandardCharsets;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/**
 * Kiểm thử tích hợp với PostgreSQL 18.6 (Testcontainers): tự gắn lớp, đồng bộ locale,
 * chống gắn dòng thứ hai trong cùng lớp, nhập và nhập lại CSV, phân quyền 404/403,
 * đồng bộ hạn mức BR-M3.26 và xử lý lỗi HTTP chuẩn RFC 9457 kèm W3C traceparent.
 */
@SpringBootTest(properties = "crucible.events.relay-interval=1h")
@Import(TestcontainersConfiguration.class)
class ClassIntegrationTest {

    @Autowired
    private WebApplicationContext context;

    @Autowired
    private ClassRepository classRepository;

    @Autowired
    private ClassMemberRepository classMemberRepository;

    @Autowired
    private JsonMapper jsonMapper;

    @MockitoBean
    private QuotaApi quotaApi;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(context)
                .apply(springSecurity())
                .build();
        classMemberRepository.deleteAll();
        classRepository.deleteAll();
        reset(quotaApi);

        QuotaAccount instructorAccount = new QuotaAccount(
                "instructor:default",
                6000,
                100,
                120,
                2,
                OffsetDateTime.now()
        ).allocatedWeeklyMinutes(1200);
        when(quotaApi.getQuotaAccount(any())).thenReturn(org.springframework.http.ResponseEntity.ok(instructorAccount));
    }

    private SecurityMockMvcRequestPostProcessors.JwtRequestPostProcessor tokenOf(
            UUID userId, String email, String name, String locale, String... roles) {
        org.springframework.security.core.GrantedAuthority[] authorities = java.util.Arrays.stream(roles)
                .map(r -> new SimpleGrantedAuthority("ROLE_" + r))
                .toArray(org.springframework.security.core.GrantedAuthority[]::new);
        return jwt()
                .jwt(j -> {
                    j.subject(userId.toString());
                    if (email != null) j.claim("email", email);
                    if (name != null) j.claim("name", name);
                    if (locale != null) j.claim("locale", locale);
                    j.claim("realm_access", Map.of("roles", List.of(roles)));
                })
                .authorities(authorities);
    }

    private UUID createSampleClass(UUID instructorId, String code) throws Exception {
        String body = String.format("""
                {
                  "code": "%s",
                  "name": "Hệ điều hành Linux",
                  "semester": "2026.1",
                  "weeklyMinutes": 1200,
                  "maxConcurrentSessions": 30
                }
                """, code);
        MvcResult res = mockMvc.perform(post("/v1/classes")
                        .with(tokenOf(instructorId, "gv@sis.hust.edu.vn", "Giảng Viên Chính", "vi", "INSTRUCTOR"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.instructorWeeklyMinutes").value(6000))
                .andExpect(jsonPath("$.instructorAllocatedWeeklyMinutes").value(1200))
                .andReturn();
        JsonNode json = jsonMapper.readTree(res.getResponse().getContentAsString(StandardCharsets.UTF_8));
        return UUID.fromString(json.get("id").asString());
    }

    @Test
    @DisplayName("BR_M3_05 AC_L1_5: Người dùng vừa được thêm vào lớp (kể cả đã gọi API trước đó) lập tức được tự gắn lớp và đổi được locale")
    void autoEnroll_afterMemberAddedAndLocaleChanged_updatesDatabaseImmediately() throws Exception {
        UUID instructorId = UUID.randomUUID();
        UUID studentUserId = UUID.randomUUID();
        String studentEmail = "sv.moi@sis.hust.edu.vn";

        UUID classId = createSampleClass(instructorId, "IT3070-20261");

        // Trước khi được thêm vào lớp, sinh viên gọi GET /v1/classes/{classId} nhận 404 NOT_FOUND
        mockMvc.perform(get("/v1/classes/{classId}", classId)
                        .with(tokenOf(studentUserId, studentEmail, "Sinh Viên Mới", "vi", "STUDENT")))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("NOT_FOUND"))
                .andExpect(jsonPath("$.detail").value("Không tìm thấy lớp học"));

        // Giảng viên nhập CSV thêm sinh viên vào lớp
        MockMultipartFile csvFile = new MockMultipartFile(
                "file", "students.csv", "text/csv",
                ("student_id,full_name,email\n20220001,Sinh Viên Mới," + studentEmail).getBytes(StandardCharsets.UTF_8)
        );
        mockMvc.perform(multipart("/v1/classes/{classId}/members/csv-import", classId)
                        .file(csvFile)
                        .with(tokenOf(instructorId, "gv@sis.hust.edu.vn", "Giảng Viên Chính", "vi", "INSTRUCTOR")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.importedCount").value(1));

        // Ngay ở yêu cầu kế tiếp, sinh viên gọi GET /v1/classes/{classId} phải được tự gắn user_id và nhận 200 OK
        mockMvc.perform(get("/v1/classes/{classId}", classId)
                        .with(tokenOf(studentUserId, studentEmail, "Sinh Viên Mới", "vi", "STUDENT")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(classId.toString()))
                .andExpect(jsonPath("$.myRole").value("STUDENT"))
                .andExpect(jsonPath("$.instructorWeeklyMinutes").doesNotExist());

        ClassMemberEntity linked = classMemberRepository.findByClazzIdAndUserId(classId, studentUserId).orElseThrow();
        assertThat(linked.getUserId()).isEqualTo(studentUserId);
        assertThat(linked.getLocale()).isEqualTo("vi");
        assertThat(linked.getJoinedAt()).isNotNull();

        // Sinh viên đổi ngôn ngữ sang 'en', gọi lại API -> cột locale trong CSDL được cập nhật thành 'en'
        mockMvc.perform(get("/v1/classes/{classId}", classId)
                        .with(tokenOf(studentUserId, studentEmail, "Sinh Viên Mới", "en", "STUDENT")))
                .andExpect(status().isOk());

        ClassMemberEntity afterLocaleChange = classMemberRepository.findByClazzIdAndUserId(classId, studentUserId).orElseThrow();
        assertThat(afterLocaleChange.getLocale()).isEqualTo("en");
    }

    @Test
    @DisplayName("BR_M3_05: Một tài khoản khớp hai dòng email cũ và mới trong cùng một lớp không gắn dòng thứ hai và không gây lỗi 500")
    void autoEnroll_whenUserEmailChangedToAnotherUnlinkedRowInSameClass_doesNotLinkSecondRow() throws Exception {
        UUID instructorId = UUID.randomUUID();
        UUID studentUserId = UUID.randomUUID();
        UUID classId = createSampleClass(instructorId, "IT3080-20261");

        String csv = """
                student_id,full_name,email
                20220001,Nguyễn Văn A,old.email@sis.hust.edu.vn
                20220002,Nguyễn Văn A Bản Ghi 2,new.email@sis.hust.edu.vn
                """;
        MockMultipartFile csvFile = new MockMultipartFile(
                "file", "students.csv", "text/csv", csv.getBytes(StandardCharsets.UTF_8)
        );
        mockMvc.perform(multipart("/v1/classes/{classId}/members/csv-import", classId)
                        .file(csvFile)
                        .with(tokenOf(instructorId, "gv@sis.hust.edu.vn", "GV", "vi", "INSTRUCTOR")))
                .andExpect(status().isOk());

        // Đăng nhập bằng email cũ -> gắn dòng 1
        mockMvc.perform(get("/v1/classes/{classId}", classId)
                        .with(tokenOf(studentUserId, "old.email@sis.hust.edu.vn", "Nguyễn Văn A", "vi", "STUDENT")))
                .andExpect(status().isOk());

        // Quản trị đổi email của cùng tài khoản studentUserId sang new.email@sis.hust.edu.vn -> không gắn dòng 2, không lỗi 500
        mockMvc.perform(get("/v1/classes/{classId}", classId)
                        .with(tokenOf(studentUserId, "new.email@sis.hust.edu.vn", "Nguyễn Văn A", "en", "STUDENT")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(classId.toString()));

        List<ClassMemberEntity> allMembers = classMemberRepository.findByClazzId(classId);
        long linkedForStudent = allMembers.stream()
                .filter(m -> studentUserId.equals(m.getUserId()))
                .count();
        assertThat(linkedForStudent).isEqualTo(1);
    }

    @Test
    @DisplayName("UC11 nhánh 2a & 3a: Nhập và nhập lại CSV với dấu chấm phẩy, dòng trống, cập nhật dòng trùng mã SV, bỏ qua dòng lỗi và giữ nguyên SV cũ")
    void csvImport_andReimport_upsertsAndSkipsErrorsCorrectly() throws Exception {
        UUID instructorId = UUID.randomUUID();
        UUID student1UserId = UUID.randomUUID();
        UUID classId = createSampleClass(instructorId, "IT4060-CSV");

        // Lần 1: Nhập 2 sinh viên
        String csv1 = """
                student_id,full_name,email
                20221001,Trần Văn Một,mot@sis.hust.edu.vn
                20221002,Lê Thị Hai,hai@sis.hust.edu.vn
                """;
        mockMvc.perform(multipart("/v1/classes/{classId}/members/csv-import", classId)
                        .file(new MockMultipartFile("file", "s1.csv", "text/csv", csv1.getBytes(StandardCharsets.UTF_8)))
                        .with(tokenOf(instructorId, "gv@sis.hust.edu.vn", "GV", "vi", "INSTRUCTOR")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.importedCount").value(2));

        // Sinh viên 1 đăng nhập để gắn user_id
        mockMvc.perform(get("/v1/classes/{classId}", classId)
                        .with(tokenOf(student1UserId, "mot@sis.hust.edu.vn", "Trần Văn Một", "vi", "STUDENT")))
                .andExpect(status().isOk());

        // Lần 2: Tệp phân tách bằng ';', có 2 dòng trống ở dòng 3-4, lỗi ở dòng 5 (trùng email với SV 2) và dòng 6 (mã SV 40 ký tự),
        // cập nhật SV 1 (20221001), thêm mới SV 3 (20221003), không có SV 2 trong tệp
        String longId = "X".repeat(40);
        String csv2 = "student_id;full_name;email\n"
                + "20221001;Trần Văn Một Đã Sửa;mot.new@sis.hust.edu.vn\n"
                + "\n"
                + "\n"
                + "20221009;Trùng Email Với SV 2;hai@sis.hust.edu.vn\n"
                + longId + ";Mã Quá Dài;long@sis.hust.edu.vn\n"
                + "20221003;Phạm Văn Ba;ba@sis.hust.edu.vn\n";

        MockMultipartFile file2 = new MockMultipartFile("file", "s2.csv", "text/csv", csv2.getBytes(StandardCharsets.UTF_8));

        // Xem trước: 2 hợp lệ (1 CREATE, 1 UPDATE), 2 dòng lỗi ở đúng dòng 5 và dòng 6
        mockMvc.perform(multipart("/v1/classes/{classId}/members/csv-preview", classId)
                        .file(file2)
                        .with(tokenOf(instructorId, "gv@sis.hust.edu.vn", "GV", "vi", "INSTRUCTOR")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalRows").value(4))
                .andExpect(jsonPath("$.validRows").value(2))
                .andExpect(jsonPath("$.newRows").value(1))
                .andExpect(jsonPath("$.updatedRows").value(1))
                .andExpect(jsonPath("$.errorRows").value(2))
                .andExpect(jsonPath("$.errors[0].line").value(5))
                .andExpect(jsonPath("$.errors[0].code").value("DUPLICATE_EMAIL_IN_CLASS"))
                .andExpect(jsonPath("$.errors[1].line").value(6))
                .andExpect(jsonPath("$.errors[1].code").value("STUDENT_ID_TOO_LONG"));

        // Nhập khi skipErrors=false phải trả 400 CSV_HAS_ROW_ERRORS
        mockMvc.perform(multipart("/v1/classes/{classId}/members/csv-import", classId)
                        .file(file2)
                        .with(tokenOf(instructorId, "gv@sis.hust.edu.vn", "GV", "vi", "INSTRUCTOR")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("CSV_HAS_ROW_ERRORS"));

        // Nhập khi skipErrors=true phải bỏ qua 2 dòng lỗi, cập nhật SV 1 (giữ user_id), thêm SV 3, giữ nguyên SV 2
        mockMvc.perform(multipart("/v1/classes/{classId}/members/csv-import", classId)
                        .file(file2)
                        .param("skipErrors", "true")
                        .with(tokenOf(instructorId, "gv@sis.hust.edu.vn", "GV", "vi", "INSTRUCTOR")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.importedCount").value(2))
                .andExpect(jsonPath("$.createdCount").value(1))
                .andExpect(jsonPath("$.updatedCount").value(1));

        List<ClassMemberEntity> members = classMemberRepository.findByClazzId(classId);
        // Tổng thành viên: 1 GV + 3 SV = 4
        assertThat(members).hasSize(4);

        ClassMemberEntity sv1 = members.stream()
                .filter(m -> "20221001".equals(m.getStudentIdNumber()))
                .findFirst().orElseThrow();
        assertThat(sv1.getFullName()).isEqualTo("Trần Văn Một Đã Sửa");
        assertThat(sv1.getEmail()).isEqualTo("mot.new@sis.hust.edu.vn");
        assertThat(sv1.getUserId()).isEqualTo(student1UserId);

        assertThat(members).anyMatch(m -> "20221002".equals(m.getStudentIdNumber()) && "hai@sis.hust.edu.vn".equals(m.getEmail()));
        assertThat(members).anyMatch(m -> "20221003".equals(m.getStudentIdNumber()) && "ba@sis.hust.edu.vn".equals(m.getEmail()));
    }

    @Test
    @DisplayName("Bảng 3.1 & 3.4 & 5.2 & 5.3: Xử lý lỗi HTTP chuẩn RFC 9457 (400, 401, 404, 405, 413) kèm traceId từ W3C traceparent")
    void errorHandling_matchesTable3_1AndW3CTraceparent() throws Exception {
        UUID instructorId = UUID.randomUUID();
        UUID classId = createSampleClass(instructorId, "IT4060-ERR");
        String traceparent = "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01";
        String expectedTraceId = "4bf92f3577b34da6a3ce929d0e0e4736";

        // 0. Không có token xác thực -> 401 UNAUTHENTICATED kèm đúng traceId từ traceparent
        mockMvc.perform(get("/v1/classes")
                        .header("traceparent", traceparent))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"))
                .andExpect(jsonPath("$.traceId").value(expectedTraceId));

        // 1. JSON hỏng -> 400 VALIDATION_FAILED
        mockMvc.perform(post("/v1/classes")
                        .header("traceparent", traceparent)
                        .with(tokenOf(instructorId, "gv@sis.hust.edu.vn", "GV", "vi", "INSTRUCTOR"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{invalid-json"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.traceId").value(expectedTraceId));

        // 2. role ngoài enum -> 400 VALIDATION_FAILED
        mockMvc.perform(post("/v1/classes/{classId}/staff", classId)
                        .header("traceparent", traceparent)
                        .with(tokenOf(instructorId, "gv@sis.hust.edu.vn", "GV", "vi", "INSTRUCTOR"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"a@sis.hust.edu.vn\",\"fullName\":\"A\",\"role\":\"SUPER_USER\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.traceId").value(expectedTraceId));

        // 3. classId không phải UUID -> 400 VALIDATION_FAILED
        mockMvc.perform(get("/v1/classes/not-a-uuid")
                        .header("traceparent", traceparent)
                        .with(tokenOf(instructorId, "gv@sis.hust.edu.vn", "GV", "vi", "INSTRUCTOR")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.traceId").value(expectedTraceId));

        // 4. Thiếu phần file -> 400 VALIDATION_FAILED
        mockMvc.perform(multipart("/v1/classes/{classId}/members/csv-preview", classId)
                        .header("traceparent", traceparent)
                        .with(tokenOf(instructorId, "gv@sis.hust.edu.vn", "GV", "vi", "INSTRUCTOR")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.traceId").value(expectedTraceId));

        // 5. Đường dẫn không tồn tại -> 404 NOT_FOUND
        mockMvc.perform(get("/v1/non-existent-endpoint")
                        .header("traceparent", traceparent)
                        .with(tokenOf(instructorId, "gv@sis.hust.edu.vn", "GV", "vi", "INSTRUCTOR")))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("NOT_FOUND"))
                .andExpect(jsonPath("$.traceId").value(expectedTraceId));

        // 6. Sai phương thức -> 405 METHOD_NOT_ALLOWED
        mockMvc.perform(put("/v1/classes")
                        .header("traceparent", traceparent)
                        .with(tokenOf(instructorId, "gv@sis.hust.edu.vn", "GV", "vi", "INSTRUCTOR"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isMethodNotAllowed())
                .andExpect(jsonPath("$.code").value("METHOD_NOT_ALLOWED"))
                .andExpect(jsonPath("$.traceId").value(expectedTraceId));

        // 7. Mã lớp chỉ gồm khoảng trắng -> 400 VALIDATION_FAILED
        mockMvc.perform(post("/v1/classes")
                        .header("traceparent", traceparent)
                        .with(tokenOf(instructorId, "gv@sis.hust.edu.vn", "GV", "vi", "INSTRUCTOR"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"code\":\"   \",\"name\":\"Lớp\",\"semester\":\"2026.1\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.traceId").value(expectedTraceId));

        // 8. PATCH với thân {} -> 400 VALIDATION_FAILED
        mockMvc.perform(patch("/v1/classes/{classId}", classId)
                        .header("traceparent", traceparent)
                        .with(tokenOf(instructorId, "gv@sis.hust.edu.vn", "GV", "vi", "INSTRUCTOR"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.traceId").value(expectedTraceId));

        // 9. Tệp CSV chỉ có dòng tiêu đề -> 400 CSV_EMPTY
        MockMultipartFile headerOnly = new MockMultipartFile(
                "file", "empty.csv", "text/csv", "student_id,full_name,email\n".getBytes(StandardCharsets.UTF_8)
        );
        mockMvc.perform(multipart("/v1/classes/{classId}/members/csv-preview", classId)
                        .file(headerOnly)
                        .header("traceparent", traceparent)
                        .with(tokenOf(instructorId, "gv@sis.hust.edu.vn", "GV", "vi", "INSTRUCTOR")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("CSV_EMPTY"))
                .andExpect(jsonPath("$.traceId").value(expectedTraceId));

        // 10. Tệp ~1,9 MB (~68.000 dòng) được nhận (200 OK) và xử lý nhanh dưới 2 giây
        StringBuilder sb = new StringBuilder(2_000_000);
        sb.append("student_id,full_name,email\n");
        int idx = 1;
        while (sb.length() < 1_900_000) {
            sb.append(idx).append(",SV ").append(idx).append(",s").append(idx).append("@hust.vn\n");
            idx++;
        }
        MockMultipartFile file19Mb = new MockMultipartFile(
                "file", "1.9mb.csv", "text/csv", sb.toString().getBytes(StandardCharsets.UTF_8)
        );
        long startNanos = System.nanoTime();
        mockMvc.perform(multipart("/v1/classes/{classId}/members/csv-preview", classId)
                        .file(file19Mb)
                        .with(tokenOf(instructorId, "gv@sis.hust.edu.vn", "GV", "vi", "INSTRUCTOR")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.validRows").value(idx - 1));
        long elapsedMs = (System.nanoTime() - startNanos) / 1_000_000;
        assertThat(elapsedMs).isLessThan(2000L);

        // 11. Tệp 3 MB bị từ chối với 413 PAYLOAD_TOO_LARGE
        MockMultipartFile file3Mb = new MockMultipartFile(
                "file", "3mb.csv", "text/csv", new byte[3 * 1024 * 1024]
        );
        mockMvc.perform(multipart("/v1/classes/{classId}/members/csv-preview", classId)
                        .file(file3Mb)
                        .header("traceparent", traceparent)
                        .with(tokenOf(instructorId, "gv@sis.hust.edu.vn", "GV", "vi", "INSTRUCTOR")))
                .andExpect(status().isPayloadTooLarge())
                .andExpect(jsonPath("$.code").value("PAYLOAD_TOO_LARGE"))
                .andExpect(jsonPath("$.traceId").value(expectedTraceId));
    }

    @Test
    @DisplayName("BR_M3_26: Khi M1 từ chối 422 QUOTA_CEILING_EXCEEDED hoặc lỗi xác thực dịch vụ 401/403, giao dịch tạo lớp được rollback")
    void createClass_whenM1Fails_rollsBackTransactionAndReturnsExpectedError() throws Exception {
        UUID instructorId = UUID.randomUUID();

        // Trường hợp 1: M1 trả 422 QUOTA_CEILING_EXCEEDED -> chuyển tiếp 422 và rollback lớp
        doThrow(new RestClientResponseException(
                "422", 422, "Unprocessable Entity", HttpHeaders.EMPTY,
                "{\"code\":\"QUOTA_CEILING_EXCEEDED\",\"detail\":\"Exceeded\"}".getBytes(StandardCharsets.UTF_8),
                StandardCharsets.UTF_8
        )).when(quotaApi).putQuotaAccount(any(), any());

        mockMvc.perform(post("/v1/classes")
                        .with(tokenOf(instructorId, "gv@sis.hust.edu.vn", "GV", "vi", "INSTRUCTOR"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"code\":\"IT-ROLLBACK-1\",\"name\":\"HĐH\",\"semester\":\"2026.1\"}"))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("QUOTA_CEILING_EXCEEDED"));

        assertThat(classRepository.existsByCode("IT-ROLLBACK-1")).isFalse();

        // Trường hợp 2: M1 trả 401 cho token dịch vụ -> trả 500 INTERNAL (không trả 401 cho người dùng) và rollback lớp
        reset(quotaApi);
        doThrow(new RestClientResponseException(
                "401", 401, "Unauthorized", HttpHeaders.EMPTY,
                "{\"code\":\"UNAUTHENTICATED\",\"detail\":\"Invalid service token\"}".getBytes(StandardCharsets.UTF_8),
                StandardCharsets.UTF_8
        )).when(quotaApi).putQuotaAccount(any(), any());

        mockMvc.perform(post("/v1/classes")
                        .with(tokenOf(instructorId, "gv@sis.hust.edu.vn", "GV", "vi", "INSTRUCTOR"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"code\":\"IT-ROLLBACK-2\",\"name\":\"HĐH\",\"semester\":\"2026.1\"}"))
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.code").value("INTERNAL"));

        assertThat(classRepository.existsByCode("IT-ROLLBACK-2")).isFalse();
    }
}
