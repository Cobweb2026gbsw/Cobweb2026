package com.drewdrew0414.domain.community;

import com.drewdrew0414.domain.problem.ProblemService;
import com.drewdrew0414.global.common.ApiResponse;
import com.drewdrew0414.global.openai.StudyAssistCache;
import com.drewdrew0414.global.openai.StudyAssistGateway;
import com.drewdrew0414.global.security.CustomUserDetails;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
@RequestMapping("/api/community/posts")
@RequiredArgsConstructor
public class PostSummaryController {
    private final CommunityService posts;
    private final StudyAssistCache cache;
    private final StudyAssistGateway gateway;

    public record Request(@NotNull @Positive Long version) {}
    public record Summary(long version, String summary, boolean eligible) {}

    @PostMapping("/{id}/summary")
    public ApiResponse<Summary> summarize(@PathVariable long id, @Valid @RequestBody Request request,
                                          @AuthenticationPrincipal CustomUserDetails user) {
        long userId = ProblemService.requireUser(user);
        long version = request.version();
        var source = posts.summarySource(id, version);
        List<String> result = cache.getOrGenerate(StudyAssistCache.Kind.POST_SUMMARY, id, source.fingerprint(), userId, () -> {
            var current = posts.summarySource(id, version);
            return List.of(gateway.summarizePost(current.title(), current.body()));
        });
        // 캐시 적중·외부 호출 중 수정, 삭제 또는 연결된 문제의 비공개 전환을 모두 다시 확인합니다.
        posts.summarySource(id, version);
        String summary = result.getFirst();
        return ApiResponse.success(new Summary(version, summary, !summary.isEmpty()));
    }
}
