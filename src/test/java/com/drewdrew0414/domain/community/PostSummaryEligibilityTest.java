package com.drewdrew0414.domain.community;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;

class PostSummaryEligibilityTest {
    static final String ARTICLE = """
        방과 후 동아리에서 센서의 온도를 수집하는 장치를 만들었습니다. 처음에는 센서가 멈췄다고 생각했는데
        기록한 값을 시간순으로 정리하니 매일 같은 시각에 짧은 공백이 있었습니다. 원인을 좁히려고 실험 날짜와
        전원 종류, 실행한 프로그램의 버전을 한 표에 적었습니다. 배터리 대신 외부 전원을 사용한 날에도 같은
        현상이 있었고, 센서를 교체해도 결과는 달라지지 않았습니다. 다음으로 데이터를 받는 쪽에서 파일을
        저장하는 동안에도 입력을 읽고 있는지 확인했습니다. 수신과 저장이 한 작업에서 차례로 실행되고 있어서
        파일을 쓰는 시간만큼 새로운 측정값을 놓치고 있었습니다. 해결을 위해 작은 대기열을 두고 저장 작업을
        분리하니 실험실에서 누락되는 값이 줄었습니다. 다만 전송 속도를 두 배로 높인 조건에서는 여전히
        일부 기록이 빠집니다. 대기열이 가득 찼을 때의 길이와 처리 시간을 함께 남기면 다음 실험에서
        병목을 더 정확하게 찾을 수 있을 것 같습니다. 비슷한 장치를 운영하시는 분들은 입력이 몰릴 때
        측정 시각과 저장 시각을 어떻게 구분해서 기록하시는지 경험을 공유해 주시면 좋겠습니다.
        """;

    static Stream<String> paddingAndFloods() {
        return Stream.of(null, "짧은 게시글입니다.", " \t\n　".repeat(500), "가".repeat(800),
            "ㅋ ㅋ\n".repeat(500), "·★☆、!? 🙂".repeat(120), "1234567890".repeat(200),
            "qwer asdf zxcv poiuytrewq".repeat(70), "앜ㅁㄴㅇㄹㅂㅈㄷㄱ ㄷㅈㅈㅋ".repeat(120),
            "반가워요\n반 가 워 요!!!\n".repeat(60), ARTICLE.repeat(5),
            " ".repeat(1000) + "분량보다 짧은 문장입니다.",
            "교육".repeat(1800) + ARTICLE, "그래프를 탐색해요 ".repeat(60) + "글 끝",
            ARTICLE.replaceAll("([^\\s])", "$1 "));
    }

    @ParameterizedTest @MethodSource("paddingAndFloods")
    void skipsBodiesWithoutEnoughDistinctProse(String body) {
        assertFalse(PostSummaryEligibility.accepts(body));
    }

    @Test void acceptsTechnicalPostsIncludingCodeAndKeyboardExamples() {
        assertTrue(PostSummaryEligibility.accepts(ARTICLE));
        assertTrue(PostSummaryEligibility.accepts("CSS { display: grid; }\nqwerty ㅋㅋㅋㅋ\n" + ARTICLE));
        assertTrue(PostSummaryEligibility.accepts("""
            The worker receives measurements through a queue and writes them to storage after checking the timestamp.
            During a workshop we discovered that pausing the consumer made our dashboard look healthy even though
            several temperature readings had gone missing. We added a counter for dropped samples and compared
            the event clock with the arrival clock. Has anyone measured how a larger buffer affects latency
            when sampling frequency changes throughout the day? Here is what we tried on our development board.
            """));
    }
}
