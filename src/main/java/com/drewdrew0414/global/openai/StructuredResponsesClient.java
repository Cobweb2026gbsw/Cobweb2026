package com.drewdrew0414.global.openai;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Flow;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** 고정된 작업별 스키마로만 호출하는 서버 내부 Responses API 클라이언트입니다. */
final class StructuredResponsesClient implements AutoCloseable {
    private static final URI ENDPOINT = URI.create("https://api.openai.com/v1/responses");
    private static final int MAX_RESPONSE_BYTES = 64 * 1024;
    private final OpenAiProperties properties;
    private final ObjectMapper json;
    private final HttpClient client;

    StructuredResponsesClient(OpenAiProperties properties, ObjectMapper json, HttpClient client) {
        this.properties = properties;
        this.json = json;
        this.client = client;
    }

    boolean isAvailable() {
        return properties.isEnabled() && properties.hasValidFutureConfiguration()
                && properties.getMaxOutputTokens() >= 64;
    }

    int inputLimit() {
        return properties.getMaxInputCharacters();
    }

    JsonNode request(String name, String instructions, Map<String, Object> schema, String input) {
        if (!isAvailable() || input.length() > inputLimit()) throw unavailable();
        try {
            var response = send(buildRequest(name, instructions, schema, input));
            if (response.statusCode() != 200 || response.body().length > MAX_RESPONSE_BYTES) throw unavailable();
            return parseResponse(StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(response.body())).toString());
        } catch (InterruptedException error) {
            Thread.currentThread().interrupt();
            throw unavailable();
        } catch (Exception error) {
            // 원문, 비밀 헤더와 공급자의 응답은 사용자나 로그에 전달하지 않습니다.
            throw unavailable();
        }
    }

    private HttpRequest buildRequest(String name, String instructions, Map<String, Object> schema, String input) {
        String body = json.writeValueAsString(Map.of(
                "model", properties.getModel(),
                "instructions", instructions,
                "input", input,
                "store", false,
                "service_tier", "default",
                "max_output_tokens", properties.getMaxOutputTokens(),
                "reasoning", Map.of("effort", "none"),
                "text", Map.of("format", Map.of(
                        "type", "json_schema", "name", name, "strict", true, "schema", schema))));
        return HttpRequest.newBuilder(ENDPOINT)
                .timeout(Duration.ofMillis(properties.getTimeoutMs()))
                .header("Authorization", "Bearer " + properties.getApiKey())
                .header("Content-Type", "application/json")
                .header("Accept", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8))
                .build();
    }

    private HttpResponse<byte[]> send(HttpRequest request)
            throws InterruptedException, ExecutionException, TimeoutException {
        CompletableFuture<HttpResponse<byte[]>> exchange = client.sendAsync(request, info -> new LimitedBody());
        try {
            // 헤더와 본문 읽기를 모두 한 번의 시간 한도로 제한합니다.
            return exchange.get(request.timeout().orElseThrow().toMillis(), TimeUnit.MILLISECONDS);
        } finally {
            if (!exchange.isDone()) {
                exchange.cancel(true);
            }
        }
    }

    private JsonNode parseResponse(String body) {
        JsonNode response = readObject(body);
        if (!"completed".equals(response.path("status").asString()) || !response.path("output").isArray()
                || response.hasNonNull("error") || response.hasNonNull("incomplete_details")) {
            throw unavailable();
        }

        JsonNode text = null;
        for (JsonNode item : response.path("output")) {
            if ("reasoning".equals(item.path("type").asString())) {
                continue;
            }
            if (text != null || !"message".equals(item.path("type").asString())
                    || !"assistant".equals(item.path("role").asString())
                    || !"completed".equals(item.path("status").asString())
                    || !item.path("content").isArray() || item.path("content").size() != 1) {
                throw unavailable();
            }
            JsonNode part = item.path("content").get(0);
            if (!"output_text".equals(part.path("type").asString()) || !part.path("text").isString()) {
                throw unavailable();
            }
            text = part.path("text");
        }
        if (text == null) {
            throw unavailable();
        }

        return readObject(text.stringValue());
    }

    JsonNode readObject(String input) {
        try (var parser = json.reader().with(StreamReadFeature.STRICT_DUPLICATE_DETECTION).createParser(input)) {
            JsonNode result = json.readTree(parser);
            if (result == null || !result.isObject() || parser.nextToken() != null) {
                throw unavailable();
            }
            return result;
        }
    }

    static String validatedText(String value, int maxCharacters) {
        String text = value.strip();
        if (text.isBlank() || text.codePointCount(0, text.length()) > maxCharacters
                || !StandardCharsets.UTF_8.newEncoder().canEncode(text)
                || text.codePoints().anyMatch(character -> Character.isISOControl(character)
                        || Character.getType(character) == Character.FORMAT)) {
            throw unavailable();
        }
        return text;
    }

    private static IllegalStateException unavailable() {
        return new IllegalStateException("AI 응답을 처리할 수 없습니다.");
    }

    @Override
    public void close() {
        client.close();
    }

    private static final class LimitedBody implements HttpResponse.BodySubscriber<byte[]> {
        private final HttpResponse.BodySubscriber<byte[]> delegate = HttpResponse.BodySubscribers.ofByteArray();
        private Flow.Subscription subscription;
        private long received;

        @Override
        public CompletionStage<byte[]> getBody() {
            return delegate.getBody();
        }

        @Override
        public void onSubscribe(Flow.Subscription subscription) {
            this.subscription = subscription;
            delegate.onSubscribe(subscription);
        }

        @Override
        public void onNext(List<ByteBuffer> chunks) {
            for (ByteBuffer chunk : chunks) {
                received += chunk.remaining();
                if (received > MAX_RESPONSE_BYTES) {
                    subscription.cancel();
                    delegate.onError(new IOException("응답 크기 한도를 초과했습니다."));
                    return;
                }
            }
            delegate.onNext(chunks);
        }

        @Override
        public void onError(Throwable error) {
            delegate.onError(error);
        }

        @Override
        public void onComplete() {
            delegate.onComplete();
        }
    }
}
