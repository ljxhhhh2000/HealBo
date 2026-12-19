package com.healbo.support;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class StaffHelpRequestDetectorTest {
    @org.junit.jupiter.api.Test
    void rejectsDenialButKeepsSubsequentRequest() {
        org.assertj.core.api.Assertions.assertThat(StaffHelpRequestDetector.requestsStaffHelp("不要转人工，我咳嗽三天了")).isFalse();
        org.assertj.core.api.Assertions.assertThat(StaffHelpRequestDetector.requestsStaffHelp("不用转人工，但现在请联系工作人员")).isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "请帮我联系人工客服",
        "我想找工作人员协助",
        "需要转接医护人员",
        "请客服回复我",
        "我要人工客服",
        "我需要人工帮助",
        "转人工",
        "I need to speak with human staff",
        "Can customer support help me?"
    })
    void recognizesExplicitStaffHelpRequests(String message) {
        assertThat(StaffHelpRequestDetector.requestsStaffHelp(message)).isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "医生一般什么时候上班",
        "人工关节疼怎么办",
        "客服电话是多少",
        "请问客服电话是多少",
        "人工客服回复时间多久",
        "What are the visiting hours?"
    })
    void doesNotTreatOrdinaryMentionsAsStaffHelpRequests(String message) {
        assertThat(StaffHelpRequestDetector.requestsStaffHelp(message)).isFalse();
    }
}
