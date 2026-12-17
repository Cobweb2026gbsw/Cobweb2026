package com.drewdrew0414.global.openai;

import java.util.List;

/** 공개 게시글과 연습 문제 원문만 받습니다. 모델 지시문은 서버가 결정합니다. */
public interface StudyAssistGateway {
    boolean isAvailable();
    String summarizePost(String title, String body);
    List<String> generateHints(String title, String description, String constraints);
}
