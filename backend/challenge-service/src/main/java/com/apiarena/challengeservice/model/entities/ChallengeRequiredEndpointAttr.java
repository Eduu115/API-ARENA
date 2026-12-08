package com.apiarena.challengeservice.model.entities;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/**
 * A key of a required-endpoint item that has no typed column (or whose value
 * does not fit it). {@code attrValue} is the JSON text of a scalar value, so
 * "204" (a string) and 204 (a number) come back as they were sent.
 */
@Entity
@Table(name = "challenge_required_endpoint_attrs")
@Getter
@Setter
@NoArgsConstructor
public class ChallengeRequiredEndpointAttr {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "endpoint_id", nullable = false)
    private ChallengeRequiredEndpoint endpoint;

    @Column(name = "attr_key", length = 100, nullable = false)
    private String attrKey;

    @Column(name = "attr_value", columnDefinition = "TEXT", nullable = false)
    private String attrValue;
}
