package dev.freehand.provider;

import com.fasterxml.jackson.databind.JsonNode;
import dev.freehand.core.Json;
import dev.freehand.core.ModelException;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Map;

/** Thin JSON transport over java.net.http. No SDK: the request body stays inspectable and easy to compare with upstream. */
public final class Http {
    public static final HttpClient CLIENT = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(30))
            .followRedirects(HttpClient.Redirect.NORMAL)
            .build();

    private Http() {
    }

    public static HttpRequest.Builder builder(String base, String path, String apiKey, Map<String, String> headers) {
        HttpRequest.Builder b = HttpRequest.newBuilder(URI.create(join(base, path)))
                .timeout(Duration.ofMinutes(30))
                .header("content-type", "application/json")
                .header("accept", "application/json");
        if (apiKey != null && !apiKey.isBlank()) {
            b.header("authorization", "Bearer " + apiKey);
        }
        if (headers != null) {
            headers.forEach(b::header);
        }
        return b;
    }

    public static String join(String base, String path) {
        String b = base == null || base.isBlank() ? "" : base;
        return b.endsWith("/") ? b + path : b + "/" + path;
    }

    /** A complete (non-streaming) JSON request/response. */
    public static JsonNode json(HttpRequest request) throws IOException, InterruptedException, ModelException {
        HttpResponse<String> response = CLIENT.send(request, HttpResponse.BodyHandlers.ofString());
        if (response.statusCode() >= 400) {
            throw error(response.statusCode(), response.body());
        }
        return Json.parse(response.body());
    }

    public static InputStream stream(HttpRequest request) throws IOException, InterruptedException, ModelException {
        HttpResponse<InputStream> response = CLIENT.send(request, HttpResponse.BodyHandlers.ofInputStream());
        if (response.statusCode() >= 400) {
            String body;
            try (InputStream in = response.body()) {
                body = new String(in.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
            }
            throw error(response.statusCode(), body);
        }
        return response.body();
    }

    public static ModelException error(int status, String body) {
        String code = "";
        try {
            JsonNode node = Json.parse(body == null ? "{}" : body);
            JsonNode err = node.has("error") ? node.get("error") : node;
            code = err.path("code").asText(err.path("type").asText(""));
        } catch (RuntimeException ignored) {
            // A non-JSON error page is still a useful error.
        }
        return new ModelException(status, body, code);
    }

    public static boolean retryable(ModelException e) {
        return e.status() == 408 || e.status() == 409 || e.status() == 429 || e.status() >= 500;
    }
}
