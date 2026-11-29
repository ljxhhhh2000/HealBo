package com.healbo.knowledge;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

class KnowledgeChunkerTest {
    private final KnowledgeChunker chunker = new KnowledgeChunker();

    @Test
    void mergesShortParagraphsAndPreservesStableChunkIndexes() {
        var chunks = chunker.chunk("第一段内容。\n\n第二段内容。");

        assertThat(chunks).hasSize(1);
        assertThat(chunks.get(0).index()).isZero();
        assertThat(chunks.get(0).content()).isEqualTo("第一段内容。\n\n第二段内容。");
    }

    @Test
    void mergesParagraphsThroughTheExact800CharacterBoundary() {
        var chunks = chunker.chunk("A".repeat(400) + "\n\n" + "B".repeat(398));

        assertThat(chunks).singleElement().satisfies(chunk -> {
            assertThat(chunk.index()).isZero();
            assertThat(chunk.content()).hasSize(800).endsWith("B".repeat(398));
        });
    }

    @Test
    void overlapsPreviousContentWhenAParagraphStartsANewChunk() {
        var chunks = chunker.chunk("A".repeat(120) + "\n\n" + "B".repeat(700));

        assertThat(chunks).hasSize(2);
        assertThat(chunks.get(0).content()).isEqualTo("A".repeat(120));
        assertThat(chunks.get(1).index()).isEqualTo(1);
        assertThat(chunks.get(1).content()).hasSize(800)
            .startsWith("A".repeat(100))
            .endsWith("B".repeat(700));
    }

    @Test
    void splitsOversizedParagraphsDeterministicallyWithOverlap() {
        var chunks = chunker.chunk("A".repeat(800) + "B".repeat(700) + "C".repeat(100));

        assertThat(chunks).hasSize(3);
        assertThat(chunks.get(0).content()).isEqualTo("A".repeat(800));
        assertThat(chunks.get(1).content()).isEqualTo("A".repeat(100) + "B".repeat(700));
        assertThat(chunks.get(2).content()).isEqualTo("B".repeat(100) + "C".repeat(100));
        assertThat(chunks).extracting(KnowledgeChunker.KnowledgePiece::index)
            .containsExactly(0, 1, 2);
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
