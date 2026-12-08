package com.apiarena.challengeservice.model.entities;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.apiarena.challengeservice.model.dto.ChallengeDTO;
import com.fasterxml.jackson.databind.ObjectMapper;

class RequiredEndpointRowsTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    @SuppressWarnings("unchecked")
    private static Map<String, Object> json(String text) throws Exception {
        return JSON.readValue(text, Map.class);
    }

    private static Challenge challenge() {
        Challenge c = new Challenge();
        c.setDifficulty(Challenge.Difficulty.EASY);
        return c;
    }

    private static Challenge synced(Map<String, Object> value) {
        Challenge c = challenge();
        c.setRequiredEndpoints(value);
        RequiredEndpointRows.sync(c, value);
        return c;
    }

    @Test
    void seedShapeRoundTripsThroughRows() throws Exception {
        Map<String, Object> value = json("""
                {"items":[{"method":"GET","path":"/api/books","expectStatus":200},
                          {"method":"POST","path":"/api/books","description":"","expectStatus":201},
                          {"method":"WS","path":"/ws"}]}""");
        Challenge c = synced(value);

        assertThat(c.getRequiredEndpointRows()).hasSize(3);
        ChallengeRequiredEndpoint first = c.getRequiredEndpointRows().get(0);
        assertThat(first.getPosition()).isZero();
        assertThat(first.getHttpMethod()).isEqualTo("GET");
        assertThat(first.getExpectStatus()).isEqualTo(200);
        assertThat(first.getAttrs()).isEmpty();
        assertThat(c.getRequiredEndpointRows().get(1).getDescription()).isEmpty();
        assertThat(RequiredEndpointRows.toJson(c.getRequiredEndpointRows())).isEqualTo(value);
    }

    @Test
    void oddValuesGoToAttrsAndComeBackWithTheirType() throws Exception {
        Map<String, Object> value = json("""
                {"items":[{"method":"POST","path":"/a","body":"{\\"a\\":1}"},
                          {"method":"PUT","path":"/b","jsonBody":"{}","expectStatus":"204",
                           "note":"keep me","weight":2.5,"flag":true,"description":null},
                          {"method":"GET","path":"/c","body":"x","jsonBody":"y"},
                          {"method":"DELETE","path":"/d","expectStatus":700}]}""");
        Challenge c = synced(value);

        ChallengeRequiredEndpoint second = c.getRequiredEndpointRows().get(1);
        assertThat(second.getRequestBodyKey()).isEqualTo("jsonBody");
        assertThat(second.getExpectStatus()).isNull();
        assertThat(second.getAttrs()).extracting(ChallengeRequiredEndpointAttr::getAttrKey)
                .containsExactlyInAnyOrder("expectStatus", "note", "weight", "flag", "description");
        assertThat(c.getRequiredEndpointRows().get(2).getRequestBodyKey()).isEqualTo("body");

        assertThat(RequiredEndpointRows.toJson(c.getRequiredEndpointRows())).isEqualTo(value);
    }

    @Test
    void shapesTheTableCannotHoldStayInJsonOnly() throws Exception {
        for (String text : List.of(
                "{\"items\":[{\"method\":\"get\",\"path\":\"/x\"}]}",
                "{\"items\":[{\"method\":\"POST\",\"path\":\"/x\",\"body\":{\"a\":1}}]}",
                "{\"items\":[],\"note\":1}",
                "{\"items\":[\"GET /x\"]}",
                "{\"items\":[{\"path\":\"/x\"}]}",
                "{\"endpoints\":[{\"method\":\"GET\",\"path\":\"/x\"}]}",
                "{}")) {
            Map<String, Object> value = json(text);
            Challenge c = synced(value);
            assertThat(c.getRequiredEndpointRows()).as(text).isEmpty();
            assertThat(ChallengeDTO.fromEntity(c).getRequiredEndpoints()).as(text).isEqualTo(value);
        }
    }

    @Test
    void updateKeepsRowsByPositionAndDropsTheTail() throws Exception {
        Challenge c = synced(json("""
                {"items":[{"method":"GET","path":"/a","note":"x"},
                          {"method":"GET","path":"/b"},
                          {"method":"GET","path":"/c"}]}"""));
        ChallengeRequiredEndpoint first = c.getRequiredEndpointRows().get(0);
        ChallengeRequiredEndpointAttr note = first.getAttrs().get(0);

        Map<String, Object> next = json("""
                {"items":[{"method":"POST","path":"/a2","note":"y"},
                          {"method":"GET","path":"/b","description":"d"}]}""");
        c.setRequiredEndpoints(next);
        RequiredEndpointRows.sync(c, next);

        assertThat(c.getRequiredEndpointRows()).hasSize(2);
        assertThat(c.getRequiredEndpointRows().get(0)).isSameAs(first);
        assertThat(first.getAttrs()).containsExactly(note);
        assertThat(note.getAttrValue()).isEqualTo("\"y\"");
        assertThat(RequiredEndpointRows.toJson(c.getRequiredEndpointRows())).isEqualTo(next);

        RequiredEndpointRows.sync(c, null);
        assertThat(c.getRequiredEndpointRows()).isEmpty();
    }

    @Test
    void positionsAreReusedEvenWhenRowsArriveOutOfOrder() throws Exception {
        Challenge c = synced(json("{\"items\":[{\"method\":\"GET\",\"path\":\"/a\"},{\"method\":\"GET\",\"path\":\"/b\"}]}"));
        List<ChallengeRequiredEndpoint> loaded = new ArrayList<>(c.getRequiredEndpointRows());
        Collections.reverse(loaded);
        c.setRequiredEndpointRows(loaded);

        RequiredEndpointRows.sync(c, json("{\"items\":[{\"method\":\"GET\",\"path\":\"/a\"},{\"method\":\"PUT\",\"path\":\"/b\"},{\"method\":\"GET\",\"path\":\"/c\"}]}"));

        assertThat(c.getRequiredEndpointRows()).extracting(ChallengeRequiredEndpoint::getPosition)
                .containsExactly(0, 1, 2);
        assertThat(c.getRequiredEndpointRows()).extracting(ChallengeRequiredEndpoint::getHttpMethod)
                .containsExactly("GET", "PUT", "GET");
    }

    @Test
    void dtoPrefersRowsAndFallsBackToJson() throws Exception {
        Challenge legacy = challenge();
        Map<String, Object> stored = json("{\"items\":[{\"method\":\"GET\",\"path\":\"/legacy\"}]}");
        legacy.setRequiredEndpoints(stored);
        assertThat(ChallengeDTO.fromEntity(legacy).getRequiredEndpoints()).isEqualTo(stored);

        Challenge migrated = synced(json("{\"items\":[{\"method\":\"GET\",\"path\":\"/rows\"}]}"));
        migrated.setRequiredEndpoints(stored);
        Map<String, Object> out = ChallengeDTO.fromEntity(migrated).getRequiredEndpoints();
        assertThat(out).isEqualTo(Map.of("items", List.of(Map.of("method", "GET", "path", "/rows"))));

        Challenge empty = synced(json("{\"items\":[]}"));
        assertThat(ChallengeDTO.fromEntity(empty).getRequiredEndpoints()).isEqualTo(Map.of("items", List.of()));

        Challenge none = synced(null);
        assertThat(ChallengeDTO.fromEntity(none).getRequiredEndpoints()).isNull();
    }

    @Test
    void allowedMethodsMatchTheSqlCheck() {
        assertThat(RequiredEndpointRows.METHODS).containsExactlyInAnyOrderElementsOf(Arrays.asList(
                "GET", "POST", "PUT", "PATCH", "DELETE", "HEAD", "OPTIONS", "WS", "WEBSOCKET"));
    }
}
