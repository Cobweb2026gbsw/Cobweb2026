package com.drewdrew0414.domain.recommendation;

import com.drewdrew0414.global.common.ApiResponse;
import com.drewdrew0414.global.security.CustomUserDetails;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
public class RecommendationController {
    private final RecommendationService service;

    public RecommendationController(RecommendationService service) {
        this.service = service;
    }

    /**
     * 내 풀이 기록으로 예측한 첫 제출 정답 확률이 목표(약 65%)에 가까운 미해결 공개 문제를 추천합니다.
     * 사용자는 모델 입력을 전달할 수 없고, 서버가 DB 기록만으로 계산합니다.
     */
    @GetMapping("/api/recommendations/problems")
    public ApiResponse<RecommendationService.Recommendations> problems(
            @RequestParam(defaultValue = "" + RecommendationService.DEFAULT_LIMIT) int limit,
            @AuthenticationPrincipal CustomUserDetails user) {
        return ApiResponse.success(service.recommend(limit, user));
    }
}
