package com.drewdrew0414.global.openai;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class ResponsesStudyAssistGatewayTest {
    private final ObjectMapper json = new ObjectMapper();
    private final StructuredResponsesClient client = mock(StructuredResponsesClient.class);
    private final StudyAssistGateway gateway = new ResponsesStudyAssistGateway(client);

    @Test void includesEveryParagraphInOrderWhenTheWholeArticleExceedsTheLimit() {
        when(client.inputLimit()).thenReturn(1500);
        List<String> inputs = new ArrayList<>();
        when(client.request(eq("community_summary"), anyString(), anyMap(), anyString())).thenAnswer(call -> {
            String input = call.getArgument(3);
            inputs.add(input);
            assertThat(input.length()).isLessThanOrEqualTo(1500);
            return json.valueToTree(Map.of("readable", true, "summary", "문단 요약 " + inputs.size()));
        });
        String heading = "게시글 제목\n긴 글\n본문\n";
        String body = ("처음에 내린 판단과 실험 조건입니다. ".repeat(60) + "\n")
                + ("💡결과를 비교하고 자료를 모았습니다. ".repeat(80) + "\n마지막 실험에서는 결과가 달라졌습니다.");
        assertThat(gateway.summarizePost("긴 글", body)).isEqualTo("문단 요약 " + inputs.size());
        assertThat(inputs.size()).isGreaterThan(2);
        assertThat(inputs.subList(0, inputs.size()-1).stream().map(input -> input.substring(heading.length()))
                .collect(java.util.stream.Collectors.joining())).isEqualTo(body);
        assertThat(inputs.getLast()).contains("문단 요약 1\n문단 요약 2");
    }

    @Test void semanticRejectionRequiresAnExplicitDecisionAndEmptySummary() {
        when(client.inputLimit()).thenReturn(8000);
        when(client.request(anyString(), anyString(), anyMap(), anyString()))
                .thenReturn(json.readTree("{\"readable\":false,\"summary\":\"\"}"),
                        json.readTree("{\"readable\":false,\"summary\":\"억지로 요약\"}"),
                        json.readTree("{\"summary\":\"\"}"));
        assertThat(gateway.summarizePost("제목", "본문")).isEmpty();
        assertThatThrownBy(() -> gateway.summarizePost("제목", "본문")).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> gateway.summarizePost("제목", "본문")).isInstanceOf(IllegalStateException.class);
    }

    @Test void returnsHintsInOrderAndFitsLongUnicodeDescriptionsAndConstraintsInsideTheBudget() {
        when(client.inputLimit()).thenReturn(240);
        when(client.request(eq("practice_hints"), anyString(), anyMap(), anyString())).thenAnswer(call -> {
            String input = call.getArgument(3);
            assertThat(input).contains("관찰 시작", "설명 끝", "범위 시작", "범위 끝").hasSizeLessThanOrEqualTo(240);
            assertThat(java.nio.charset.StandardCharsets.UTF_8.newEncoder().canEncode(input)).isTrue();
            return json.readTree("{\"check\":\"경계 확인\",\"observation\":\"예제 관찰\",\"approach\":\"전략 탐색\"}");
        });
        assertThat(gateway.generateHints("문제", "관찰 시작" + "💡".repeat(1000) + "설명 끝",
                "범위 시작" + "💡".repeat(500) + "범위 끝")).containsExactly("예제 관찰", "전략 탐색", "경계 확인");
    }

    @Test void rejectsRepeatedHintsAndFencedSolutions() {
        when(client.inputLimit()).thenReturn(8000);
        when(client.request(anyString(), anyString(), anyMap(), anyString())).thenReturn(
                json.valueToTree(Map.of("observation","다시 보기","approach","다시 보기","check","조건 찾기")),
                json.valueToTree(Map.of("observation","예제 관찰","approach","전략 탐색","check","```python")));
        assertThatThrownBy(() -> gateway.generateHints("A","B","C")).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> gateway.generateHints("A","B","C")).isInstanceOf(IllegalStateException.class);
    }
}
