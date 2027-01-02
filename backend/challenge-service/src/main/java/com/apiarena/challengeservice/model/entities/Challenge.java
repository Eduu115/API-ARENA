package com.apiarena.challengeservice.model.entities;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.hibernate.annotations.BatchSize;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.Formula;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.annotations.UpdateTimestamp;
import org.hibernate.type.SqlTypes;

import jakarta.persistence.CascadeType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.OneToMany;
import jakarta.persistence.OrderBy;
import jakarta.persistence.Table;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.NoArgsConstructor;
import lombok.ToString;

@Entity
@Table(name = "challenges")
@Data
@NoArgsConstructor
public class Challenge {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @NotBlank
    @Size(max = 200)
    @Column(nullable = false)
    private String title;

    @NotBlank
    @Size(max = 200)
    @Column(unique = true, nullable = false)
    private String slug;

    @NotBlank
    @Column(columnDefinition = "TEXT", nullable = false)
    private String description;

    @NotNull
    @Enumerated(EnumType.STRING)
    @Column(length = 20, nullable = false)
    private Difficulty difficulty;

    @NotNull
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "category_id", nullable = false)
    private Category category;

    @Min(0)
    @Column(name = "max_score", nullable = false)
    private Integer maxScore = 1000;

    @Min(1)
    @Column(name = "time_limit_minutes", nullable = false)
    private Integer timeLimitMinutes = 60;

    /**
     * Still written on every save (B02 expand step). Read only for a challenge
     * that has no {@link #requiredEndpointRows}.
     */
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "required_endpoints", columnDefinition = "jsonb")
    private Map<String, Object> requiredEndpoints;

    /** Normalized copy of {@link #requiredEndpoints}; see RequiredEndpointRows. */
    @OneToMany(mappedBy = "challenge", cascade = CascadeType.ALL, orphanRemoval = true)
    @OrderBy("position ASC")
    @BatchSize(size = 50)
    @ToString.Exclude
    @EqualsAndHashCode.Exclude
    private List<ChallengeRequiredEndpoint> requiredEndpointRows = new ArrayList<>();

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "required_status_codes", columnDefinition = "jsonb")
    private Map<String, Object> requiredStatusCodes;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "required_headers", columnDefinition = "jsonb")
    private Map<String, Object> requiredHeaders;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "test_suite", columnDefinition = "jsonb")
    private Map<String, Object> testSuite;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "performance_requirements", columnDefinition = "jsonb")
    private Map<String, Object> performanceRequirements;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "design_criteria", columnDefinition = "jsonb")
    private Map<String, Object> designCriteria;

    @NotNull
    @Enumerated(EnumType.STRING)
    @Column(length = 20, nullable = false)
    private Origin origin = Origin.LEGACY;

    @Column(name = "created_by")
    private Long createdBy;

    @CreationTimestamp
    @Column(name = "created_at", updatable = false)
    private LocalDateTime createdAt;

    @UpdateTimestamp
    @Column(name = "updated_at")
    private LocalDateTime updatedAt;

    @Column(name = "is_active", nullable = false)
    private Boolean isActive = true;

    @Column(nullable = false)
    private Boolean featured = false;

    // Counted from the submissions of active accounts. The times_attempted, times_completed and
    // average_score columns only ever held seed numbers: nothing updates them.
    @Formula("(SELECT COUNT(*) FROM submissions s JOIN users u ON u.id = s.user_id AND u.is_active "
            + "WHERE s.challenge_id = id AND s.status <> 'ABANDONED')")
    private Integer timesAttempted = 0;

    @Formula("(SELECT COUNT(*) FROM submissions s JOIN users u ON u.id = s.user_id AND u.is_active "
            + "WHERE s.challenge_id = id AND s.status = 'COMPLETED')")
    private Integer timesCompleted = 0;

    @Formula("(SELECT COALESCE(AVG(s.total_score), 0) FROM submissions s JOIN users u ON u.id = s.user_id "
            + "AND u.is_active WHERE s.challenge_id = id AND s.status = 'COMPLETED')")
    private BigDecimal averageScore = BigDecimal.ZERO;

    @Min(0)
    @Column(name = "xp_reward", nullable = false)
    private Integer xpReward = 200;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(columnDefinition = "jsonb")
    private Map<String, Object> hints;

    @Column(name = "solution_explanation", columnDefinition = "TEXT")
    private String solutionExplanation;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "learning_objectives", columnDefinition = "jsonb")
    private Map<String, Object> learningObjectives;

    public enum Difficulty {
        EASY, MEDIUM, HARD, EXPERT, EXTREME
    }

    public enum Origin {
        LEGACY, COMMUNITY
    }
}