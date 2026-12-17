-- 같은 게시글 버전·문제 내용을 읽는 여러 계정이 하나의 생성 결과를 공유합니다.
CREATE TABLE study_assist_cache (
    kind VARCHAR(16) NOT NULL CHECK (kind IN ('POST_SUMMARY', 'PROBLEM_HINTS')),
    resource_id BIGINT NOT NULL,
    content_hash VARCHAR(64) NOT NULL,
    result JSONB,
    claim_token UUID,
    retry_after TIMESTAMPTZ,
    PRIMARY KEY (kind, resource_id),
    CHECK (result IS NULL OR jsonb_typeof(result) = 'array'),
    CHECK (result IS NULL OR (claim_token IS NULL AND retry_after IS NULL))
);

-- 날짜는 한국시간 기준입니다. 0은 서버 전체 한도, 양수는 해당 계정의 한도입니다.
CREATE TABLE study_assist_daily_budget (
    usage_date DATE NOT NULL,
    account_id BIGINT NOT NULL CHECK (account_id >= 0),
    attempts INTEGER NOT NULL CHECK (attempts > 0),
    PRIMARY KEY (usage_date, account_id)
);

-- 공백·유니코드 표기만 바꿔 재게시한 글을 같은 작성자의 최근 글에서 찾습니다.
CREATE INDEX idx_community_post_summary_duplicate
    ON community_posts (author_id, md5(regexp_replace(normalize(body, NFKC), '[[:space:]]+', '', 'g')), created_at)
    WHERE NOT is_deleted;
