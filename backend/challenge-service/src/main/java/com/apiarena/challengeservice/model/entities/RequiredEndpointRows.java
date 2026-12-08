package com.apiarena.challengeservice.model.entities;

import java.math.BigInteger;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * Maps {@code challenges.required_endpoints} ({"items":[{method, path, ...}]})
 * to {@link ChallengeRequiredEndpoint} rows and back (B02 expand step).
 *
 * <p>The rule matches docker/postgres/alter-challenge-required-endpoints-backfill.sql:
 * an item is stored when it is an object with a known method, a string path of at
 * most 500 chars, and only scalar values. A value the shape cannot hold exactly
 * (extra top-level keys, lowercase method, nested body, ...) gets no rows at all,
 * and reads fall back to the JSON column, which is still written. Nothing is lost
 * and the API keeps returning what the teacher saved.
 */
public final class RequiredEndpointRows {

    private static final Logger log = LoggerFactory.getLogger(RequiredEndpointRows.class);
    private static final ObjectMapper JSON = new ObjectMapper();

    static final Set<String> METHODS =
            Set.of("GET", "POST", "PUT", "PATCH", "DELETE", "HEAD", "OPTIONS", "WS", "WEBSOCKET");
    private static final String ITEMS = "items";
    private static final String METHOD = "method";
    private static final String PATH = "path";
    private static final String EXPECT_STATUS = "expectStatus";
    private static final String DESCRIPTION = "description";
    private static final String BODY = "body";
    private static final String JSON_BODY = "jsonBody";

    private RequiredEndpointRows() {
    }

    /** What a row holds, before it is attached to an entity. */
    record Item(String method, String path, Integer expectStatus, String description,
                String requestBody, String requestBodyKey, Map<String, String> attrs) {
    }

    /**
     * Makes the challenge's rows match {@code json}. Rows are matched by position and
     * updated in place, so the (challenge_id, position) and (endpoint_id, attr_key)
     * unique keys never collide inside one flush.
     */
    public static void sync(Challenge challenge, Map<String, Object> json) {
        List<Item> items = toItems(json);
        if (items == null) {
            log.warn("Challenge {}: requiredEndpoints does not fit challenge_required_endpoints; "
                    + "keeping it in the JSON column only", challenge.getId());
            items = List.of();
        }

        List<ChallengeRequiredEndpoint> rows = challenge.getRequiredEndpointRows();
        int size = items.size();
        rows.removeIf(row -> row.getPosition() >= size);

        Map<Integer, ChallengeRequiredEndpoint> byPosition = new HashMap<>();
        for (ChallengeRequiredEndpoint row : rows) {
            byPosition.put(row.getPosition(), row);
        }
        for (int i = 0; i < size; i++) {
            ChallengeRequiredEndpoint row = byPosition.get(i);
            if (row == null) {
                row = new ChallengeRequiredEndpoint();
                row.setChallenge(challenge);
                row.setPosition(i);
                rows.add(row);
            }
            apply(row, items.get(i));
        }
        rows.sort((a, b) -> Integer.compare(a.getPosition(), b.getPosition()));
    }

    /** Rebuilds {"items":[...]} from the rows, in position order. */
    public static Map<String, Object> toJson(List<ChallengeRequiredEndpoint> rows) {
        List<Map<String, Object>> items = new ArrayList<>();
        rows.stream()
                .sorted((a, b) -> Integer.compare(a.getPosition(), b.getPosition()))
                .forEach(row -> items.add(toJsonItem(row)));
        Map<String, Object> out = new LinkedHashMap<>();
        out.put(ITEMS, items);
        return out;
    }

    /**
     * Rows for {@code json}: empty for null or an empty list, {@code null} when the
     * value cannot be stored exactly (the caller keeps it in JSON only).
     */
    static List<Item> toItems(Map<String, Object> json) {
        if (json == null || json.isEmpty()) {
            return List.of();
        }
        if (json.size() != 1 || !(json.get(ITEMS) instanceof List<?> list)) {
            return null;
        }
        List<Item> out = new ArrayList<>(list.size());
        for (Object element : list) {
            Item item = element instanceof Map<?, ?> map ? toItem(map) : null;
            if (item == null) {
                return null;
            }
            out.add(item);
        }
        return out;
    }

    private static Item toItem(Map<?, ?> map) {
        for (Map.Entry<?, ?> e : map.entrySet()) {
            if (!(e.getKey() instanceof String key) || key.length() > 100 || !isScalar(e.getValue())) {
                return null;
            }
        }
        if (!(map.get(METHOD) instanceof String method) || !METHODS.contains(method)) {
            return null;
        }
        if (!(map.get(PATH) instanceof String path) || path.length() > 500) {
            return null;
        }

        Integer expectStatus = asStatus(map.get(EXPECT_STATUS));
        String description = map.get(DESCRIPTION) instanceof String d ? d : null;
        String bodyKey = map.get(BODY) instanceof String ? BODY
                : map.get(JSON_BODY) instanceof String ? JSON_BODY
                : null;
        String body = bodyKey != null ? (String) map.get(bodyKey) : null;

        Map<String, String> attrs = new LinkedHashMap<>();
        for (Map.Entry<?, ?> e : map.entrySet()) {
            String key = (String) e.getKey();
            boolean inColumn = key.equals(METHOD) || key.equals(PATH)
                    || (key.equals(EXPECT_STATUS) && expectStatus != null)
                    || (key.equals(DESCRIPTION) && description != null)
                    || key.equals(bodyKey);
            if (!inColumn) {
                attrs.put(key, writeJson(e.getValue()));
            }
        }
        return new Item(method, path, expectStatus, description, body, bodyKey, attrs);
    }

    private static Integer asStatus(Object value) {
        long status;
        if (value instanceof Integer || value instanceof Long || value instanceof Short) {
            status = ((Number) value).longValue();
        } else if (value instanceof BigInteger big && big.bitLength() < 32) {
            status = big.longValue();
        } else {
            return null;
        }
        return status >= 100 && status <= 599 ? (int) status : null;
    }

    private static boolean isScalar(Object value) {
        return value == null || value instanceof String || value instanceof Number || value instanceof Boolean;
    }

    private static void apply(ChallengeRequiredEndpoint row, Item item) {
        row.setHttpMethod(item.method());
        row.setPath(item.path());
        row.setExpectStatus(item.expectStatus());
        row.setDescription(item.description());
        row.setRequestBody(item.requestBody());
        row.setRequestBodyKey(item.requestBodyKey());

        List<ChallengeRequiredEndpointAttr> attrs = row.getAttrs();
        attrs.removeIf(a -> !item.attrs().containsKey(a.getAttrKey()));
        Map<String, ChallengeRequiredEndpointAttr> byKey = new HashMap<>();
        for (ChallengeRequiredEndpointAttr a : attrs) {
            byKey.put(a.getAttrKey(), a);
        }
        item.attrs().forEach((key, value) -> {
            ChallengeRequiredEndpointAttr attr = byKey.get(key);
            if (attr == null) {
                attr = new ChallengeRequiredEndpointAttr();
                attr.setEndpoint(row);
                attr.setAttrKey(key);
                attrs.add(attr);
            }
            attr.setAttrValue(value);
        });
    }

    private static Map<String, Object> toJsonItem(ChallengeRequiredEndpoint row) {
        Map<String, Object> item = new LinkedHashMap<>();
        item.put(METHOD, row.getHttpMethod());
        item.put(PATH, row.getPath());
        if (row.getDescription() != null) {
            item.put(DESCRIPTION, row.getDescription());
        }
        if (row.getExpectStatus() != null) {
            item.put(EXPECT_STATUS, row.getExpectStatus());
        }
        if (row.getRequestBodyKey() != null) {
            item.put(row.getRequestBodyKey(), row.getRequestBody());
        }
        row.getAttrs().stream()
                .sorted((a, b) -> a.getAttrKey().compareTo(b.getAttrKey()))
                .forEach(a -> item.put(a.getAttrKey(), readJson(a.getAttrValue())));
        return item;
    }

    private static String writeJson(Object value) {
        try {
            return JSON.writeValueAsString(value);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Cannot encode required endpoint attribute", e);
        }
    }

    private static Object readJson(String text) {
        try {
            return JSON.readValue(text, Object.class);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Corrupt challenge_required_endpoint_attrs value", e);
        }
    }
}
