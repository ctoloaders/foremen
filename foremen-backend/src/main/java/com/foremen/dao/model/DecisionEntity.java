package com.foremen.dao.model;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;

import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/**
 * FOR-05-04c (Requirements 24.2, 24.3, 24.8, 24.14, 25.1, 25.3; design G2) — a question the Google Drive
 * import cannot answer from the workbook. Maps {@code gdrive_import_decisions} (changeset {@code 422}).
 * Generic over {@link #decisionCode} ({@code ESTIMATE_TOTAL}, {@code FLOOR_AREA}); at most one
 * {@link DecisionStatus#PENDING} row per job and code (partial unique index).
 *
 * <p>A technical table with its own {@code created_at}, so it does not extend {@link BaseEntity}; no ABAC
 * resource (the decision endpoint is guarded by {@code PROJECTS}).
 */
@Entity
@Table(name = "gdrive_import_decisions")
@Getter
@Setter
@NoArgsConstructor
public class DecisionEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "job_id", nullable = false)
    private Long jobId;

    /** The section that raised the decision ({@code ESTIMATE} or {@code ROOMS}). */
    @Column(name = "section_code", nullable = false, length = 40)
    private String sectionCode;

    @Column(name = "decision_code", nullable = false, length = 60)
    private String decisionCode;

    /** Unit of the candidate values: {@code MONEY} or {@code AREA}. */
    @Column(name = "unit", nullable = false, length = 10)
    private String unit;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 20)
    private DecisionStatus status = DecisionStatus.PENDING;

    /** Candidates: codes, value, source sheet and row, label parameters. */
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "candidates", nullable = false, columnDefinition = "jsonb")
    private List<Map<String, Object>> candidates;

    /** Category differences and validator figures shown with the decision. */
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "details", columnDefinition = "jsonb")
    private Map<String, Object> details;

    @Column(name = "recommended_code", nullable = false, length = 60)
    private String recommendedCode;

    @Column(name = "chosen_code", length = 60)
    private String chosenCode;

    /** Money (two decimals used) or area in m². */
    @Column(name = "chosen_value", precision = 19, scale = 4)
    private BigDecimal chosenValue;

    @Column(name = "resolved_by_id")
    private Long resolvedById;

    /** {@code USER} or {@code AUTO} (design A26). */
    @Column(name = "resolution_method", length = 10)
    private String resolutionMethod;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "resolved_at")
    private Instant resolvedAt;

    @PrePersist
    void onCreate() {
        if (createdAt == null) {
            createdAt = Instant.now();
        }
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (o == null || getClass() != o.getClass()) {
            return false;
        }
        return id != null && id.equals(((DecisionEntity) o).id);
    }

    @Override
    public int hashCode() {
        return getClass().hashCode();
    }
}
