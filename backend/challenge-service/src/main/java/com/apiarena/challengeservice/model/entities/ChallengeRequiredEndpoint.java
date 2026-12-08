package com.apiarena.challengeservice.model.entities;

import java.util.ArrayList;
import java.util.List;

import org.hibernate.annotations.BatchSize;

import jakarta.persistence.CascadeType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.OneToMany;
import jakarta.persistence.OrderBy;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/**
 * One item of {@code challenges.required_endpoints.items}, at its list position.
 * Keys without a column live in {@link ChallengeRequiredEndpointAttr}.
 */
@Entity
@Table(name = "challenge_required_endpoints")
@Getter
@Setter
@NoArgsConstructor
public class ChallengeRequiredEndpoint {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "challenge_id", nullable = false)
    private Challenge challenge;

    /** 0-based index in the JSON items list. Never changes once the row exists. */
    @Column(nullable = false)
    private Integer position;

    @Column(name = "http_method", length = 16, nullable = false)
    private String httpMethod;

    @Column(length = 500, nullable = false)
    private String path;

    @Column(name = "expect_status")
    private Integer expectStatus;

    @Column(columnDefinition = "TEXT")
    private String description;

    @Column(name = "request_body", columnDefinition = "TEXT")
    private String requestBody;

    /** "body" or "jsonBody": the key the request body was sent under. */
    @Column(name = "request_body_key", length = 8)
    private String requestBodyKey;

    @OneToMany(mappedBy = "endpoint", cascade = CascadeType.ALL, orphanRemoval = true)
    @OrderBy("attrKey ASC")
    @BatchSize(size = 100)
    private List<ChallengeRequiredEndpointAttr> attrs = new ArrayList<>();
}
