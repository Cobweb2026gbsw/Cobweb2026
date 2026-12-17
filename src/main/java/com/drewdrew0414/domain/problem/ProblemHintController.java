package com.drewdrew0414.domain.problem;

import com.drewdrew0414.global.common.ApiResponse;
import com.drewdrew0414.global.security.CustomUserDetails;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
public class ProblemHintController {
    private final ProblemHintService service;

    public ProblemHintController(ProblemHintService service) {
        this.service = service;
    }

    /** 문제 번호로 서버가 자료를 선택합니다. 사용자가 임의의 모델 입력을 전달할 수 없습니다. */
    @PostMapping("/api/problems/{number}/hints")
    public ApiResponse<ProblemHintService.Hints> hints(@PathVariable int number,
            @AuthenticationPrincipal CustomUserDetails user) {
        return ApiResponse.success(service.hints(number, user));
    }
}
