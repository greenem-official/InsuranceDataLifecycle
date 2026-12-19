package org.daylight.insurancecompany.service;

import lombok.RequiredArgsConstructor;
import org.daylight.insurancecompany.config.SourceProperties;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;

@Service
@RequiredArgsConstructor
public class ApiSourceService {
    private final SourceProperties props;
    private final ObjectMapper objectMapper;

    public record ApiDataset(String name, String category, String type, String owner, BigDecimal sizeMb,
                             long recordCount, String checksumMd5, Instant createdAt, Instant updatedAt,
                             Instant lastAccessedAt, String contentUrl) {
    }

    public String getIndexUrl() {
        String base = props.getApi().getBaseUrl() == null ? "" : props.getApi().getBaseUrl();
        String path = props.getApi().getDatasetsPath() == null ? "" : props.getApi().getDatasetsPath();
        return base.replaceAll("/+$", "") + "/" + path.replaceAll("^/+", "");
    }

    public List<ApiDataset> listDatasets() {
        HttpClient client = HttpClient.newBuilder()
                .connectTimeout(Duration.ofMillis(Math.max(100, props.getApi().getConnectTimeoutMs())))
                .build();
        String indexUrl = getIndexUrl();
        byte[] indexBytes = fetch(client, indexUrl);
        JsonNode root;
        try {
            root = objectMapper.readTree(indexBytes);
        } catch (RuntimeException e) {
            throw new IllegalStateException("Внешний API источника вернул некорректный JSON: " + e.getMessage(), e);
        }
        if (root == null || !root.isArray()) {
            throw new IllegalStateException("Внешний API источника должен вернуть массив описаний наборов");
        }
        List<ApiDataset> datasets = new ArrayList<>();
        for (JsonNode node : root) {
            datasets.add(readDataset(client, indexUrl, node));
        }
        return datasets;
    }

    private ApiDataset readDataset(HttpClient client, String indexUrl, JsonNode node) {
        String name = text(node, "name");
        if (name.isBlank()) {
            throw new IllegalStateException("В описании набора из API не указано имя");
        }
        String category = text(node, "category");
        if (category.isBlank()) {
            category = "Внешний API";
        }
        if (category.length() > 100) {
            category = category.substring(0, 100);
        }
        String type = text(node, "type");
        String owner = text(node, "owner");
        String contentUrl = text(node, "contentUrl");
        if (contentUrl.isBlank()) {
            throw new IllegalStateException("Для набора " + name + " не указан адрес содержимого");
        }
        String absoluteUrl = URI.create(indexUrl).resolve(contentUrl).toString();
        byte[] content = fetch(client, absoluteUrl);
        BigDecimal sizeMb = BigDecimal.valueOf(content.length / (1024.0 * 1024.0))
                .setScale(4, RoundingMode.HALF_UP);
        if (sizeMb.compareTo(BigDecimal.ZERO) <= 0 && content.length > 0) {
            sizeMb = BigDecimal.valueOf(0.0001);
        }
        long recordCount = countRecords(content, name);
        Instant now = Instant.now();
        Instant createdAt = parseInstant(text(node, "createdAt"), now);
        Instant updatedAt = parseInstant(text(node, "updatedAt"), createdAt);
        Instant lastAccessedAt = parseInstant(text(node, "lastAccessedAt"), updatedAt);
        return new ApiDataset(name, category, type, owner, sizeMb, recordCount, md5(content),
                createdAt, updatedAt, lastAccessedAt, absoluteUrl);
    }

    private long countRecords(byte[] content, String name) {
        try {
            JsonNode root = objectMapper.readTree(content);
            if (root == null) {
                return 0L;
            }
            if (root.isArray()) {
                return root.size();
            }
            JsonNode records = root.get("records");
            if (records != null && records.isArray()) {
                return records.size();
            }
            return 0L;
        } catch (RuntimeException e) {
            throw new IllegalStateException("Не удалось разобрать содержимое набора " + name + ": " + e.getMessage(), e);
        }
    }

    private byte[] fetch(HttpClient client, String url) {
        try {
            HttpRequest request = HttpRequest.newBuilder(URI.create(url))
                    .timeout(Duration.ofMillis(Math.max(100, props.getApi().getReadTimeoutMs())))
                    .GET()
                    .build();
            HttpResponse<byte[]> response = client.send(request, HttpResponse.BodyHandlers.ofByteArray());
            if (response.statusCode() < 200 || response.statusCode() >= 300) {
                throw new IllegalStateException("Внешний API источника вернул код "
                        + response.statusCode() + " для " + url);
            }
            return response.body() != null ? response.body() : new byte[0];
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Запрос к внешнему API источника прерван: " + url, e);
        } catch (IOException | IllegalArgumentException e) {
            String reason = e.getMessage() != null && !e.getMessage().isBlank()
                    ? e.getMessage() : e.getClass().getSimpleName();
            throw new IllegalStateException("Не удалось получить данные из внешнего API ("
                    + url + "): " + reason, e);
        }
    }

    private String text(JsonNode node, String field) {
        JsonNode value = node.get(field);
        if (value == null || value.isNull()) {
            return "";
        }
        return value.asString("").trim();
    }

    private Instant parseInstant(String value, Instant fallback) {
        if (value == null || value.isBlank()) {
            return fallback;
        }
        try {
            return Instant.parse(value.trim());
        } catch (RuntimeException e) {
            return fallback;
        }
    }

    private String md5(byte[] content) {
        try {
            MessageDigest digest = MessageDigest.getInstance("MD5");
            return HexFormat.of().formatHex(digest.digest(content));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("Алгоритм MD5 недоступен", e);
        }
    }
}
