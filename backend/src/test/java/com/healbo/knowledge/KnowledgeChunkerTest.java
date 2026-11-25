package com.healbo.knowledge;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

class KnowledgeChunkerTest {
    private final KnowledgeChunker chunker = new KnowledgeChunker();

    @Test
    void preservesStableChunkIndexes() {
        var chunks = chunker.chunk("第一段内容。\n\n第二段内容。");

        assertThat(chunks).hasSize(2);
        assertThat(chunks.get(0).index()).isZero();
        assertThat(chunks.get(1).index()).isEqualTo(1);
        assertThat(chunks.get(0).content()).contains("第一段");
        assertThat(chunks.get(1).content()).contains("第二段");
    }

    @Test
    void rejectsBlankContent() {
        assertThatThrownBy(() -> chunker.chunk("   \n"))
            .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void splitsSingleParagraphsWithoutSplittingSurrogatePairs() {
        String first = "A".repeat(798) + "😀";
        String tail = "B".repeat(50);

        var chunks = chunker.chunk(first + tail);

        assertThat(chunks).hasSize(2);
        assertThat(chunks.get(0).content()).hasSize(800).endsWith("😀");
        assertThat(chunks.get(1).content()).hasSize(150).startsWith(first.substring(700));
        assertThat(chunks.get(1).content()).endsWith(tail);
    }
}
