package org.daylight.insurancecompany.entity;

import jakarta.persistence.*;
import lombok.*;
import org.daylight.insurancecompany.dto.LifecycleStatus;

import java.math.BigDecimal;
import java.time.Instant;

@Entity
@Table(name = "datasets")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class Dataset {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "owner_id", nullable = false)
    private User owner;

    @Column(nullable = false, length = 255)
    private String name;

    @Column(length = 100)
    private String category;

    @Column(name = "size_mb", precision = 12, scale = 2)
    private BigDecimal sizeMb;

    @Column(name = "record_count")
    private Long recordCount;

    @Column(name = "checksum_md5", length = 32)
    private String checksumMd5;

    @Column(name = "last_accessed_at")
    private Instant lastAccessedAt;

    @Column(name = "retention_days")
    private Integer retentionDays;

    @Column(name = "storage_key", length = 100)
    private String storageKey;

    @Column(name = "duplicate_row_ratio")
    private Double duplicateRowRatio;

    @Column(name = "missing_field_ratio")
    private Double missingFieldRatio;

    @Column(name = "compressibility_ratio")
    private Double compressibilityRatio;

    @Column(name = "domain_violation_ratio")
    private Double domainViolationRatio;

    @Column(name = "anomaly_ratio")
    private Double anomalyRatio;

    @Column(name = "version_row_ratio")
    private Double versionRowRatio;

    @Column(name = "record_age_avg_days")
    private Double recordAgeAvgDays;

    @Column(name = "record_age_max_days")
    private Long recordAgeMaxDays;

    @Column(name = "stale_record_ratio")
    private Double staleRecordRatio;

    @Column(name = "expired_record_ratio")
    private Double expiredRecordRatio;

    @Column(name = "department", length = 100)
    private String department;

    @Column(name = "source_type", length = 32)
    private String sourceType;

    @Column(name = "source_location", length = 255)
    private String sourceLocation;

    @Enumerated(EnumType.STRING)
    @Builder.Default
    @Column(nullable = false)
    private LifecycleStatus status = LifecycleStatus.ACTIVE;

    @Column(name = "created_at")
    private Instant createdAt;

    @Column(name = "updated_at")
    private Instant updatedAt;

    @PrePersist
    void onCreate() {
        Instant now = Instant.now();
        if (createdAt == null) {
            createdAt = now;
        }
        if (updatedAt == null) {
            updatedAt = now;
        }
    }

    @PreUpdate
    void onUpdate() {
        updatedAt = Instant.now();
    }
}
