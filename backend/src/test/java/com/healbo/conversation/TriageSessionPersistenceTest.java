package com.healbo.conversation;

import static org.assertj.core.api.Assertions.assertThat;

import com.healbo.ai.TriageResult;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.data.mongo.DataMongoTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.util.ReflectionTestUtils;
import org.testcontainers.containers.MongoDBContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

@DataMongoTest
@Testcontainers
class TriageSessionPersistenceTest {
    @Container
    static MongoDBContainer mongo = new MongoDBContainer("mongo:7.0");

    @DynamicPropertySource
    static void mongoProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.data.mongodb.uri", mongo::getReplicaSetUrl);
    }

    @Autowired
    private TriageSessionRepository sessions;

    @Autowired private ConversationRepository conversations;
    @Autowired private MessageRepository messages;

    @Test
    void removalIsScopedAndCannotBeUndoneByLateReply() {
        String owner = "synthetic-owner";
        var chat = conversations.save(new ConversationDocument(owner, "原始标题"));
        String id = chat.getId();
        assertThat(conversations.rename(id, owner, "我的咨询", Instant.now())).isOne();
        assertThat(conversations.removeOwned(id, "other")).isZero();
        assertThat(conversations.removeOwned(id, owner)).isOne();
        assertThat(conversations.touchOwned(id, owner, Instant.now())).isZero();
        assertThat(conversations.findByPatientIdOrderByUpdatedAtDescIdAsc(owner)).isEmpty();
        assertThat(conversations.restoreOwned(id, owner)).isOne();
        assertThat(conversations.findByPatientIdOrderByUpdatedAtDescIdAsc(owner))
            .extracting(ConversationDocument::getTitle).containsExactly("我的咨询");
    }

    @Test
    void pagesRemainStableAcrossTimestampTiesAndBookingReceipts() {
        var page = org.springframework.data.domain.PageRequest.of(0, 50);
        var owner = "page-owner";
        var chats = conversations.saveAll(java.util.stream.IntStream.range(0, 200)
            .mapToObj(i -> new ConversationDocument(owner, "咨询" + i)).toList());
        var first = conversations.recent(owner, page);
        var after = conversations.older(owner, first.getLast().getUpdatedAt(), first.getLast().getId(), page);
        assertThat(first).hasSize(50);
        assertThat(after).hasSize(50);
        assertThat(java.util.stream.Stream.concat(first.stream(), after.stream())
            .map(ConversationDocument::getId)).doesNotHaveDuplicates();

        String chat = chats.getFirst().getId();
        var time = Instant.parse("2026-12-01T00:00:00Z");
        var receipt = MessageDocument.system(chat, "回执");
        receipt.preservePersistenceIdentity("receipt-42", time, java.util.Map.of());
        messages.insert(receipt);
        messages.insert(java.util.stream.IntStream.range(0, 499).mapToObj(i -> {
            var message = MessageDocument.assistant(chat, "测试" + i);
            message.setCreatedAt(time);
            if (i == 0) message.setMetadata(java.util.Map.of("triage", "snapshot"));
            return message;
        }).toList());
        var batch = messages.recent(chat, page);
        var ids = new java.util.HashSet<String>();
        for (int i = 0; i < 10; i++) {
            assertThat(batch).hasSize(50);
            batch.forEach(m -> assertThat(ids.add(m.getId())).isTrue());
            var last = batch.getLast();
            Object key = org.bson.types.ObjectId.isValid(last.getId())
                ? new org.bson.types.ObjectId(last.getId()) : last.getId();
            batch = messages.older(chat, last.getCreatedAt(), key, page);
        }
        assertThat(batch).isEmpty();
        assertThat(ids).contains("receipt-42");
        assertThat(messages.triageHistory(chat, page)).singleElement()
            .extracting(MessageDocument::getContent).isEqualTo("测试0");
    }

    @Test
    void persistsStructuredResultAndReturnsPatientSessionsNewestFirst() {
        TriageResult olderResult = new TriageResult(
            List.of(1L), "ROUTINE", List.of("症状较轻"), List.of(), 0.8, false);
        TriageResult newerResult = new TriageResult(
            List.of(), "EMERGENCY", List.of("请立即拨打 120"), List.of(), 1.0, true);
        TriageSessionDocument older = session("synthetic-patient-1", "507f1f77bcf86cd799439012", olderResult,
            Instant.parse("2026-01-01T00:00:00Z"));
        TriageSessionDocument newer = session("synthetic-patient-1", "507f1f77bcf86cd799439011", newerResult,
            Instant.parse("2026-01-02T00:00:00Z"));
        session("synthetic-patient-2", null, olderResult, Instant.parse("2026-01-03T00:00:00Z"));

        sessions.saveAll(List.of(older, newer));

        assertThat(older.getId()).isNotBlank();
        assertThat(newer.getId()).isNotBlank();
        assertThat(sessions.findByPatientIdOrderByCreatedAtDesc("synthetic-patient-1"))
            .extracting(TriageSessionDocument::getId)
            .containsExactly(newer.getId(), older.getId());
        assertThat(sessions.findById(newer.getId())).hasValueSatisfying(saved -> {
            assertThat(saved.getPatientId()).isEqualTo("synthetic-patient-1");
            assertThat(saved.getConversationId()).isEqualTo("507f1f77bcf86cd799439011");
            assertThat(saved.getSanitizedSummary()).isEqualTo("合成症状摘要");
            assertThat(saved.getResult()).isEqualTo(newerResult);
            assertThat(saved.getRuleVersion()).isEqualTo("1.1");
            assertThat(saved.getModelName()).isEqualTo("offline-triage-model");
            assertThat(saved.getCreatedAt()).isEqualTo(Instant.parse("2026-01-02T00:00:00Z"));
        });
    }

    private static TriageSessionDocument session(
            String patientId,
            String conversationId,
            TriageResult result,
            Instant createdAt
    ) {
        TriageSessionDocument document = new TriageSessionDocument(
            patientId, conversationId, "合成症状摘要", result, "1.1", "offline-triage-model");
        ReflectionTestUtils.setField(document, "createdAt", createdAt);
        return document;
    }
}
