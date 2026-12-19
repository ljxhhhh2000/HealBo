package com.healbo.knowledge;

import com.healbo.booking.AuditDetails;
import com.healbo.booking.AuditService;
import com.healbo.common.ApiError;
import com.healbo.common.ApiErrorWriter;
import com.healbo.hospital.DepartmentRepository;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/admin/knowledge")
@PreAuthorize("hasRole('ADMIN')")
public class KnowledgeAdminController {
    private static final int INITIAL_VERSION = 1;

    private final KnowledgeDocumentRepository documents;
    private final DepartmentRepository departments;
    private final KnowledgeIndexService indexService;
    private final ApiErrorWriter errorWriter;
    private final AuditService audit;

    public KnowledgeAdminController(
        KnowledgeDocumentRepository documents,
        DepartmentRepository departments,
        KnowledgeIndexService indexService,
        ApiErrorWriter errorWriter,
        AuditService audit
    ) {
        this.documents = documents;
        this.departments = departments;
        this.indexService = indexService;
        this.errorWriter = errorWriter;
        this.audit = audit;
    }

    @GetMapping
    public List<KnowledgeView> list() {
        return documents.findAllByOrderByCreatedAtDesc().stream().map(KnowledgeView::from).toList();
    }

    @GetMapping("/summaries")
    public List<KnowledgeSummary> summaries() {
        return documents.findAllProjectedByOrderByCreatedAtDescIdDesc();
    }

    @GetMapping("/{id}")
    public KnowledgeView detail(@PathVariable Long id) {
        return documents.findById(id).map(KnowledgeView::from)
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "资料不存在"));
    }

    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<?> upload(
        @RequestParam("title") String title,
        @RequestParam("file") MultipartFile file,
        Authentication authentication,
        HttpServletRequest request,
        @RequestParam(value = "departmentId", required = false) Long departmentId
    ) throws IOException {
        String normalizedTitle = title == null ? "" : title.strip();
        if (normalizedTitle.isEmpty()) {
            throw badRequest("Title is required");
        }
        if (normalizedTitle.length() > 200) {
            throw badRequest("Title must be at most 200 characters");
        }
        if (file == null || file.isEmpty()) {
            throw badRequest("File is required");
        }

        String sourceName = file.getOriginalFilename();
        if (sourceName == null || sourceName.isBlank() || sourceName.length() > 255) {
            throw badRequest("File name is invalid");
        }
        String lowerName = sourceName.toLowerCase(Locale.ROOT);
        if (!lowerName.endsWith(".md") && !lowerName.endsWith(".txt")) {
            throw badRequest("Only UTF-8 .md or .txt files are accepted");
        }

        String content = decodeUtf8(file.getBytes());
        if (content.isBlank()) {
            throw badRequest("File content must not be blank");
        }
        if (content.indexOf('\0') >= 0) {
            throw badRequest("File must contain text only");
        }
        if (departmentId != null && departments.findByIdAndActiveTrue(departmentId).isEmpty()) {
            throw badRequest("Department does not exist or is inactive");
        }

        try {
            int nextVersion = documents.findFirstBySourceNameAndDepartmentIdOrderByVersionDesc(sourceName, departmentId)
                .map(existing -> Math.addExact(existing.getVersion(), 1))
                .orElse(INITIAL_VERSION);
            KnowledgeDocument document = new KnowledgeDocument(
                normalizedTitle, sourceName, content, authentication.getName(), nextVersion, departmentId);
            return ResponseEntity.status(HttpStatus.CREATED)
                .body(KnowledgeView.from(documents.save(document)));
        } catch (DataIntegrityViolationException exception) {
            if (isSourceVersionConflict(exception)) {
                return duplicateResponse(request);
            }
            throw unavailable("Knowledge upload is temporarily unavailable", exception);
        } catch (RuntimeException exception) {
            throw unavailable("Knowledge upload is temporarily unavailable", exception);
        }
    }

    @PostMapping("/{id}/approve")
    public KnowledgeView approve(@PathVariable Long id) {
        try {
            KnowledgeView view = indexService.approveAndIndex(id);
            audit.currentSuccess("KNOWLEDGE_APPROVE", "KNOWLEDGE", String.valueOf(id),
                new AuditDetails(null, "healbo-embedding-v1", Integer.toString(view.version()),
                    null, null, "approveAndIndex", "APPROVED", null, null, null, null));
            return view;
        } catch (RuntimeException exception) {
            audit.currentFailure("KNOWLEDGE_APPROVE", "KNOWLEDGE", String.valueOf(id),
                new AuditDetails(null, "healbo-embedding-v1", null, null, null,
                    "approveAndIndex", "FAILURE", null, null, null, null));
            throw exception;
        }
    }

    @PostMapping("/{id}/archive")
    public KnowledgeView archive(@PathVariable Long id) {
        try {
            KnowledgeView view = indexService.archive(id);
            audit.currentSuccess("KNOWLEDGE_ARCHIVE", "KNOWLEDGE", String.valueOf(id),
                new AuditDetails(null, null, Integer.toString(view.version()), null, null,
                    "archive", "ARCHIVED", null, null, null, null));
            return view;
        } catch (RuntimeException exception) {
            audit.currentFailure("KNOWLEDGE_ARCHIVE", "KNOWLEDGE", String.valueOf(id),
                new AuditDetails(null, null, null, null, null, "archive", "FAILURE",
                    null, null, null, null));
            throw exception;
        }
    }

    private String decodeUtf8(byte[] bytes) throws IOException {
        try {
            return StandardCharsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(bytes))
                .toString();
        } catch (CharacterCodingException exception) {
            throw badRequest("File must be valid UTF-8 text");
        }
    }

    private ResponseStatusException badRequest(String message) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
    }

    private ResponseStatusException unavailable(String message, RuntimeException cause) {
        return new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, message, cause);
    }

    private ResponseEntity<ApiError> duplicateResponse(HttpServletRequest request) {
        ApiError error = errorWriter.create(
            request, HttpStatus.CONFLICT, "DUPLICATE_RESOURCE",
            "A newer version of this source file already exists", null);
        return ResponseEntity.status(HttpStatus.CONFLICT)
            .header(ApiErrorWriter.TRACE_HEADER, error.traceId())
            .body(error);
    }

    private boolean isSourceVersionConflict(DataIntegrityViolationException exception) {
        Throwable cause = exception;
        while (cause != null) {
            String message = cause.getMessage();
            if (message != null
                    && (message.contains("uk_knowledge_source_version")
                    || message.toLowerCase(Locale.ROOT).contains("duplicate entry"))) {
                return true;
            }
            cause = cause.getCause();
        }
        return false;
    }
}
