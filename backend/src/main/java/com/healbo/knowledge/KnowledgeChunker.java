package com.healbo.knowledge;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

public final class KnowledgeChunker {
    private static final int MAX_CHUNK_LENGTH = 800;
    private static final int OVERLAP_LENGTH = 100;

    public List<KnowledgePiece> chunk(String content) {
        if (content == null || content.isBlank()) {
            throw new IllegalArgumentException("Knowledge content must not be blank");
        }

        List<String> paragraphs = Arrays.stream(content.split("\\R\\s*\\R"))
            .map(String::trim)
            .filter(paragraph -> !paragraph.isEmpty())
            .toList();
        List<String> contents = new ArrayList<>();
        for (String paragraph : paragraphs) {
            if (paragraph.length() <= MAX_CHUNK_LENGTH) {
                appendParagraph(contents, paragraph);
            } else {
                appendLongParagraph(contents, paragraph);
            }
        }

        List<KnowledgePiece> pieces = new ArrayList<>(contents.size());
        for (int index = 0; index < contents.size(); index++) {
            pieces.add(new KnowledgePiece(index, contents.get(index)));
        }
        return List.copyOf(pieces);
    }

    private void appendParagraph(List<String> chunks, String paragraph) {
        if (chunks.isEmpty()) {
            chunks.add(paragraph);
            return;
        }

        String previous = chunks.getLast();
        String separator = "\n\n";
        if (previous.length() + separator.length() + paragraph.length() <= MAX_CHUNK_LENGTH) {
            chunks.set(chunks.size() - 1, previous + separator + paragraph);
            return;
        }

        int overlap = Math.min(OVERLAP_LENGTH, MAX_CHUNK_LENGTH - paragraph.length());
        chunks.add(suffix(previous, overlap) + paragraph);
    }

    private void appendLongParagraph(List<String> chunks, String paragraph) {
        int offset = 0;
        while (offset < paragraph.length()) {
            String remaining = paragraph.substring(offset);
            String previous = chunks.isEmpty() ? null : chunks.getLast();
            int overlap = previous == null ? 0 : Math.min(OVERLAP_LENGTH, previous.length());
            String overlapPrefix = previous == null ? "" : suffix(previous, overlap);
            String segment = prefix(remaining, MAX_CHUNK_LENGTH - overlapPrefix.length());
            chunks.add(overlapPrefix + segment);
            offset += segment.length();
        }
    }

    private String prefix(String value, int maxLength) {
        int end = Math.min(value.length(), maxLength);
        if (end > 0 && end < value.length()
                && Character.isHighSurrogate(value.charAt(end - 1))
                && Character.isLowSurrogate(value.charAt(end))) {
            end--;
        }
        return value.substring(0, end);
    }

    private String suffix(String value, int maxLength) {
        int start = Math.max(0, value.length() - maxLength);
        if (start > 0 && start < value.length()
                && Character.isLowSurrogate(value.charAt(start))
                && Character.isHighSurrogate(value.charAt(start - 1))) {
            start++;
        }
        return value.substring(start);
    }

    public record KnowledgePiece(int index, String content) {}
}
