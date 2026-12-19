package com.healbo.knowledge;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.healbo.booking.AuditService;
import com.healbo.common.ApiErrorWriter;
import com.healbo.config.SecurityConfig;
import com.healbo.hospital.Department;
import com.healbo.hospital.DepartmentRepository;
import com.healbo.identity.CustomUserDetailsService;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.server.ResponseStatusException;

@WebMvcTest(KnowledgeAdminController.class)
@Import({SecurityConfig.class, ApiErrorWriter.class})
class KnowledgeAdminControllerTest {
    @Autowired
    private MockMvc mvc;

    @MockitoBean
    private KnowledgeIndexService indexService;

    @MockitoBean
    private KnowledgeDocumentRepository documents;

    @MockitoBean
    private DepartmentRepository departments;

    @MockitoBean
    private CustomUserDetailsService userDetailsService;

    @MockitoBean
    private AuditService audit;

    @Test
    @WithMockUser(roles = "ADMIN")
    void adminListsKnowledgeAcrossStatuses() throws Exception {
        KnowledgeDocument draft = document(1L);
        KnowledgeDocument approved = document(2L);
        approved.approve(Instant.parse("2026-01-01T00:00:00Z"));
        KnowledgeDocument archived = document(3L);
        archived.archive();
        when(documents.findAllByOrderByCreatedAtDesc()).thenReturn(List.of(draft, approved, archived));

        mvc.perform(get("/api/admin/knowledge"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$[0].status").value("DRAFT"))
            .andExpect(jsonPath("$[1].status").value("APPROVED"))
            .andExpect(jsonPath("$[2].status").value("ARCHIVED"));

        verify(documents).findAllByOrderByCreatedAtDesc();
        verifyNoInteractions(indexService);
    }

    @Test
    @WithMockUser(roles = "PATIENT")
    void patientCannotListKnowledge() throws Exception {
        mvc.perform(get("/api/admin/knowledge"))
            .andExpect(status().isForbidden())
            .andExpect(jsonPath("$.code").value("FORBIDDEN"));

        verifyNoInteractions(documents, indexService);
    }

    @Test
    @WithMockUser(roles = "PATIENT")
    void patientCannotApproveKnowledge() throws Exception {
        mvc.perform(post("/api/admin/knowledge/1/approve").with(csrf()))
            .andExpect(status().isForbidden())
            .andExpect(jsonPath("$.code").value("FORBIDDEN"));

        verifyNoInteractions(indexService);
    }

    @Test
    @WithMockUser(roles = "ADMIN")
    void adminCanApproveKnowledge() throws Exception {
        KnowledgeDocument document = document(1L);
        document.approve(Instant.parse("2026-01-01T00:00:00Z"));
        when(indexService.approveAndIndex(1L)).thenReturn(KnowledgeView.from(document));

        mvc.perform(post("/api/admin/knowledge/1/approve").with(csrf()))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.id").value(1))
            .andExpect(jsonPath("$.status").value("APPROVED"));

        verify(indexService).approveAndIndex(1L);
    }

    @Test
    @WithMockUser(username = "admin01", roles = "ADMIN")
    void adminUploadsUtf8MarkdownAsDraft() throws Exception {
        when(documents.save(any(KnowledgeDocument.class))).thenAnswer(invocation -> {
            KnowledgeDocument document = invocation.getArgument(0);
            ReflectionTestUtils.setField(document, "id", 7L);
            return document;
        });
        MockMultipartFile file = new MockMultipartFile(
            "file", "rules.md", "text/markdown", "周六可预约".getBytes(StandardCharsets.UTF_8));

        mvc.perform(multipart("/api/admin/knowledge")
                .file(file)
                .param("title", "挂号规则")
                .with(csrf()))
            .andExpect(status().isCreated())
            .andExpect(jsonPath("$.id").value(7))
            .andExpect(jsonPath("$.title").value("挂号规则"))
            .andExpect(jsonPath("$.sourceName").value("rules.md"))
            .andExpect(jsonPath("$.content").value("周六可预约"))
            .andExpect(jsonPath("$.version").value(1))
            .andExpect(jsonPath("$.status").value("DRAFT"))
            .andExpect(jsonPath("$.uploadedBy").value("admin01"));

        ArgumentCaptor<KnowledgeDocument> saved = ArgumentCaptor.forClass(KnowledgeDocument.class);
        verify(documents).save(saved.capture());
        assertThat(saved.getValue().getContent()).isEqualTo("周六可预约");
        assertThat(saved.getValue().getStatus()).isEqualTo(KnowledgeStatus.DRAFT);
        verifyNoInteractions(indexService);
    }

    @Test
    @WithMockUser(roles = "ADMIN")
    void secondUploadOfSameSourceFilenameUsesVersionTwo() throws Exception {
        when(documents.findFirstBySourceNameAndDepartmentIdOrderByVersionDesc("rules.md", null))
            .thenReturn(Optional.of(document(1L)));
        when(documents.save(any(KnowledgeDocument.class))).thenAnswer(invocation -> {
            KnowledgeDocument document = invocation.getArgument(0);
            ReflectionTestUtils.setField(document, "id", 8L);
            return document;
        });
        MockMultipartFile file = new MockMultipartFile(
            "file", "rules.md", "text/markdown", "新内容".getBytes(StandardCharsets.UTF_8));

        mvc.perform(multipart("/api/admin/knowledge")
                .file(file)
                .param("title", "挂号规则")
                .with(csrf()))
            .andExpect(status().isCreated())
            .andExpect(jsonPath("$.id").value(8))
            .andExpect(jsonPath("$.sourceName").value("rules.md"))
            .andExpect(jsonPath("$.content").value("新内容"))
            .andExpect(jsonPath("$.version").value(2))
            .andExpect(jsonPath("$.status").value("DRAFT"));

        ArgumentCaptor<KnowledgeDocument> saved = ArgumentCaptor.forClass(KnowledgeDocument.class);
        verify(documents).save(saved.capture());
        assertThat(saved.getValue().getVersion()).isEqualTo(2);
        assertThat(saved.getValue().getStatus()).isEqualTo(KnowledgeStatus.DRAFT);
        verifyNoInteractions(indexService);
    }

    @Test
    @WithMockUser(roles = "ADMIN")
    void uploadPersistsActiveDepartmentWhenProvided() throws Exception {
        when(departments.findByIdAndActiveTrue(7L)).thenReturn(Optional.of(new Department("内科", "内科说明")));
        when(documents.save(any(KnowledgeDocument.class))).thenAnswer(invocation -> {
            KnowledgeDocument document = invocation.getArgument(0);
            ReflectionTestUtils.setField(document, "id", 9L);
            return document;
        });
        MockMultipartFile file = new MockMultipartFile(
            "file", "department.md", "text/markdown", "内科资料".getBytes(StandardCharsets.UTF_8));

        mvc.perform(multipart("/api/admin/knowledge").file(file)
                .param("title", "内科资料").param("departmentId", "7").with(csrf()))
            .andExpect(status().isCreated())
            .andExpect(jsonPath("$.departmentId").value(7));

        ArgumentCaptor<KnowledgeDocument> saved = ArgumentCaptor.forClass(KnowledgeDocument.class);
        verify(documents).save(saved.capture());
        assertThat(saved.getValue().getDepartmentId()).isEqualTo(7L);
    }

    @Test
    @WithMockUser(roles = "ADMIN")
    void uploadRejectsMissingOrInactiveDepartmentBeforeSaving() throws Exception {
        MockMultipartFile file = new MockMultipartFile(
            "file", "department.md", "text/markdown", "内科资料".getBytes(StandardCharsets.UTF_8));

        mvc.perform(multipart("/api/admin/knowledge").file(file)
                .param("title", "内科资料").param("departmentId", "999").with(csrf()))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.code").value("BAD_REQUEST"));

        verifyNoInteractions(documents, indexService);
    }

    @Test
    @WithMockUser(roles = "ADMIN")
    void uploadRejectsInactiveDepartmentBeforeSaving() throws Exception {
        when(departments.findByIdAndActiveTrue(7L)).thenReturn(Optional.empty());
        MockMultipartFile file = new MockMultipartFile(
            "file", "department.md", "text/markdown", "内科资料".getBytes(StandardCharsets.UTF_8));

        mvc.perform(multipart("/api/admin/knowledge").file(file)
                .param("title", "内科资料").param("departmentId", "7").with(csrf()))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.code").value("BAD_REQUEST"));

        verifyNoInteractions(documents, indexService);
    }

    @Test
    @WithMockUser(roles = "ADMIN")
    void uploadVersionUniquenessRaceReturnsDuplicateResource409() throws Exception {
        when(documents.save(any(KnowledgeDocument.class))).thenThrow(
            new DataIntegrityViolationException("uk_knowledge_source_version"));
        MockMultipartFile file = new MockMultipartFile(
            "file", "rules.md", "text/markdown", "content".getBytes(StandardCharsets.UTF_8));

        mvc.perform(multipart("/api/admin/knowledge")
                .file(file)
                .param("title", "挂号规则")
                .with(csrf()))
            .andExpect(status().isConflict())
            .andExpect(jsonPath("$.code").value("DUPLICATE_RESOURCE"));
    }

    @Test
    @WithMockUser(roles = "ADMIN")
    void uploadInitialRepositoryFailureReturnsStable503() throws Exception {
        when(documents.findFirstBySourceNameAndDepartmentIdOrderByVersionDesc("rules.md", null))
            .thenThrow(new IllegalStateException("database down"));
        MockMultipartFile file = new MockMultipartFile(
            "file", "rules.md", "text/markdown", "content".getBytes(StandardCharsets.UTF_8));

        mvc.perform(multipart("/api/admin/knowledge")
                .file(file)
                .param("title", "挂号规则")
                .with(csrf()))
            .andExpect(status().isServiceUnavailable())
            .andExpect(jsonPath("$.code").value("SERVICE_UNAVAILABLE"));
    }

    @Test
    @WithMockUser(roles = "ADMIN")
    void uploadRejectsUnsupportedFileExtensions() throws Exception {
        MockMultipartFile file = new MockMultipartFile(
            "file", "rules.pdf", "application/pdf", "content".getBytes(StandardCharsets.UTF_8));

        mvc.perform(multipart("/api/admin/knowledge")
                .file(file)
                .param("title", "挂号规则")
                .with(csrf()))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.code").value("BAD_REQUEST"));

        verifyNoInteractions(documents, indexService);
    }

    @Test
    @WithMockUser(roles = "ADMIN")
    void uploadRejectsMalformedUtf8() throws Exception {
        MockMultipartFile file = new MockMultipartFile(
            "file", "rules.txt", "text/plain", new byte[] {(byte) 0xC3, (byte) 0x28});

        mvc.perform(multipart("/api/admin/knowledge")
                .file(file)
                .param("title", "挂号规则")
                .with(csrf()))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.code").value("BAD_REQUEST"));

        verifyNoInteractions(documents, indexService);
    }

    @Test
    @WithMockUser(roles = "ADMIN")
    void uploadRejectsBlankTitle() throws Exception {
        MockMultipartFile file = new MockMultipartFile(
            "file", "rules.txt", "text/plain", "content".getBytes(StandardCharsets.UTF_8));

        mvc.perform(multipart("/api/admin/knowledge")
                .file(file)
                .param("title", "   ")
                .with(csrf()))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.code").value("BAD_REQUEST"));

        verifyNoInteractions(documents, indexService);
    }

    @Test
    @WithMockUser(roles = "ADMIN")
    void indexingFailureReturnsStable503() throws Exception {
        when(indexService.approveAndIndex(1L)).thenThrow(new ResponseStatusException(
            HttpStatus.SERVICE_UNAVAILABLE, "Knowledge indexing is temporarily unavailable"));

        mvc.perform(post("/api/admin/knowledge/1/approve").with(csrf()))
            .andExpect(status().isServiceUnavailable())
            .andExpect(jsonPath("$.code").value("SERVICE_UNAVAILABLE"));
    }

    @Test
    @WithMockUser(roles = "ADMIN")
    void missingDocumentReturns404() throws Exception {
        when(indexService.approveAndIndex(1L)).thenThrow(new NoSuchElementException("Knowledge document not found"));

        mvc.perform(post("/api/admin/knowledge/1/approve").with(csrf()))
            .andExpect(status().isNotFound())
            .andExpect(jsonPath("$.code").value("NOT_FOUND"));
    }

    @Test
    @WithMockUser(roles = "ADMIN")
    void adminCanArchiveKnowledge() throws Exception {
        KnowledgeDocument document = document(1L);
        document.archive();
        when(indexService.archive(1L)).thenReturn(KnowledgeView.from(document));

        mvc.perform(post("/api/admin/knowledge/1/archive").with(csrf()))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.status").value("ARCHIVED"));

        verify(indexService).archive(1L);
    }

    private KnowledgeDocument document(Long id) {
        KnowledgeDocument document = new KnowledgeDocument(
            "挂号规则", "rules.md", "周六可预约", "admin01", 1);
        ReflectionTestUtils.setField(document, "id", id);
        return document;
    }
}
