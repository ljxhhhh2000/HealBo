package com.healbo.knowledge;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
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
    private final KnowledgeIndexService indexService;

    public KnowledgeAdminController(
        KnowledgeDocumentRepository documents,
        KnowledgeIndexService indexService
    ) {
        this.documents = documents;
        this.indexService = indexService;
    }

    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<KnowledgeView> upload(
        @RequestParam("title") String title,
        @RequestParam("file") MultipartFile file,
        Authentication authentication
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

        KnowledgeDocument document = new KnowledgeDocument(
            normalizedTitle, sourceName, content, authentication.getName(), INITIAL_VERSION);
        return ResponseEntity.status(HttpStatus.CREATED)
            .body(KnowledgeView.from(documents.save(document)));
    }

    @PostMapping("/{id}/approve")
    public KnowledgeView approve(@PathVariable Long id) {
        return indexService.approveAndIndex(id);
    }

    @PostMapping("/{id}/archive")
    public KnowledgeView archive(@PathVariable Long id) {
        return indexService.archive(id);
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
}
