package org.daylight.insurancecompany.controller;

import jakarta.transaction.Transactional;
import lombok.RequiredArgsConstructor;
import org.daylight.insurancecompany.config.EcologyProperties;
import org.daylight.insurancecompany.documents.AuditLog;
import org.daylight.insurancecompany.documents.BackupMetadata;
import org.daylight.insurancecompany.dto.*;
import org.daylight.insurancecompany.entity.Dataset;
import org.daylight.insurancecompany.entity.MetricsHistory;
import org.daylight.insurancecompany.entity.RetentionRule;
import org.daylight.insurancecompany.entity.User;
import org.daylight.insurancecompany.repositories.mongodb.AuditLogRepository;
import org.daylight.insurancecompany.repositories.mongodb.BackupMetadataRepository;
import org.daylight.insurancecompany.repositories.postgresql.DatasetRepository;
import org.daylight.insurancecompany.repositories.postgresql.DatasetSpecifications;
import org.daylight.insurancecompany.repositories.postgresql.MetricsHistoryRepository;
import org.daylight.insurancecompany.repositories.postgresql.RetentionRuleRepository;
import org.daylight.insurancecompany.repositories.postgresql.UserRepository;
import org.daylight.insurancecompany.service.ApiSourceService;
import org.daylight.insurancecompany.service.BackupService;
import org.daylight.insurancecompany.service.CsvInventoryService;
import org.daylight.insurancecompany.service.DatabaseSourceService;
import org.daylight.insurancecompany.service.DirectoryImportService;
import org.daylight.insurancecompany.service.EcologyService;
import org.daylight.insurancecompany.service.FileStorageService;
import org.daylight.insurancecompany.service.StorageCostService;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoUnit;
import java.util.*;

@Controller
@RequiredArgsConstructor
public class DashboardController {
    private final UserRepository userRepository;
    private final DatasetRepository datasetRepository;
    private final MetricsHistoryRepository metricsHistoryRepository;
    private final AuditLogRepository auditLogRepository;
    private final BackupMetadataRepository backupMetadataRepository;
    private final EcologyService ecologyService;
    private final EcologyProperties ecologyProperties;
    private final CsvInventoryService csvInventoryService;
    private final RetentionRuleRepository retentionRuleRepository;
    private final BackupService backupService;
    private final StorageCostService storageCostService;
    private final FileStorageService fileStorageService;
    private final DirectoryImportService directoryImportService;
    private final DatabaseSourceService databaseSourceService;
    private final ApiSourceService apiSourceService;

    @GetMapping("/")
    public String dashboard(@AuthenticationPrincipal UserDetails principal,
                            @RequestParam(required = false) String q,
                            @RequestParam(required = false) String category,
                            @RequestParam(required = false) String status,
                            @RequestParam(required = false) BigDecimal minSize,
                            @RequestParam(required = false) BigDecimal maxSize,
                            @RequestParam(required = false) String lastAccessBefore,
                            @RequestParam(defaultValue = "id") String sortBy,
                            @RequestParam(defaultValue = "desc") String dir,
                            Model model) {
        User currentUser = userRepository.findByEmail(principal.getUsername()).orElseThrow();
        Long ownerFilterId = (currentUser.getRole() == Role.OWNER) ? currentUser.getId() : null;

        LifecycleStatus statusFilter = null;
        if (status != null && !status.isBlank()) {
            try {
                statusFilter = LifecycleStatus.valueOf(status.trim());
            } catch (IllegalArgumentException e) {
                throw new IllegalArgumentException("Неизвестный статус: " + status);
            }
        }
        if (minSize != null && minSize.compareTo(BigDecimal.ZERO) < 0) {
            throw new IllegalArgumentException("Минимальный размер не может быть отрицательным");
        }
        if (maxSize != null && maxSize.compareTo(BigDecimal.ZERO) < 0) {
            throw new IllegalArgumentException("Максимальный размер не может быть отрицательным");
        }
        if (minSize != null && maxSize != null && minSize.compareTo(maxSize) > 0) {
            throw new IllegalArgumentException("Минимальный размер больше максимального");
        }
        Instant lastAccessInstant = null;
        if (lastAccessBefore != null && !lastAccessBefore.isBlank()) {
            try {
                LocalDate date = LocalDate.parse(lastAccessBefore.trim());
                lastAccessInstant = date.atTime(LocalTime.MAX).toInstant(ZoneOffset.UTC);
            } catch (DateTimeParseException e) {
                throw new IllegalArgumentException("Некорректная дата обращения: " + lastAccessBefore);
            }
        }

        List<Dataset> datasets = datasetRepository.findAll(DatasetSpecifications.filter(
                ownerFilterId, q, category, statusFilter, minSize, maxSize, lastAccessInstant));
        List<MetricsHistory> history = currentUser.getRole() == Role.OWNER
                ? metricsHistoryRepository.findByDataset_Owner_IdOrderByCalculatedAtAsc(currentUser.getId())
                : metricsHistoryRepository.findAllByOrderByCalculatedAtAsc();

        Map<Long, Float> latestIndexByDataset = new HashMap<>();
        for (MetricsHistory mh : history) {
            if (mh.getDataset() != null && mh.getIntegralIndex() != null) {
                latestIndexByDataset.merge(mh.getDataset().getId(), mh.getIntegralIndex(), (oldV, newV) -> newV);
            }
        }

        Comparator<Dataset> comparator = switch (sortBy) {
            case "name" -> Comparator.comparing(d -> Optional.ofNullable(d.getName()).orElse(""), String.CASE_INSENSITIVE_ORDER);
            case "size" -> Comparator.comparing(d -> Optional.ofNullable(d.getSizeMb()).orElse(BigDecimal.ZERO));
            case "records" -> Comparator.comparing(d -> Optional.ofNullable(d.getRecordCount()).orElse(0L));
            case "lastAccess" -> Comparator.comparing(d -> Optional.ofNullable(d.getLastAccessedAt()).orElse(Instant.EPOCH));
            case "index" -> Comparator.comparing(d -> latestIndexByDataset.getOrDefault(d.getId(), -1f));
            default -> Comparator.comparing(d -> Optional.ofNullable(d.getId()).orElse(0L));
        };

        if ("desc".equalsIgnoreCase(dir)) {
            comparator = comparator.reversed();
        }
        datasets = datasets.stream().sorted(comparator).toList();

        boolean canViewAudit = currentUser.getRole() == Role.AUDITOR || currentUser.getRole() == Role.ADMIN;
        List<AuditLog> logs = canViewAudit
                ? auditLogRepository.findAllByOrderByTimestampDesc()
                : List.of();
        List<BackupMetadata> backups = currentUser.getRole() == Role.ADMIN
                ? backupMetadataRepository.findAllByOrderByCreatedAtDesc()
                : List.of();
        StorageCostReportDto costReport = storageCostService.calculate(datasets);

        List<RetentionRule> retentionRules = retentionRuleRepository.findAll();
        Map<String, Integer> retentionByCategory = new HashMap<>();
        for (RetentionRule r : retentionRules) {
            if (r.getCategory() != null && r.getDaysToKeep() != null) {
                retentionByCategory.put(r.getCategory().trim().toLowerCase(), r.getDaysToKeep());
            }
        }

        Set<Long> expiredDatasetIds = new HashSet<>();
        Instant now = Instant.now();
        for (Dataset ds : datasets) {
            if (ds.getCategory() != null && ds.getLastAccessedAt() != null) {
                Integer limit = retentionByCategory.get(ds.getCategory().trim().toLowerCase());
                if (limit != null && ChronoUnit.DAYS.between(ds.getLastAccessedAt(), now) > limit) {
                    expiredDatasetIds.add(ds.getId());
                }
            }
        }

        Double averageIndex = null;
        if (!datasets.isEmpty()) {
            double sum = 0;
            int counted = 0;
            for (Dataset ds : datasets) {
                Float index = latestIndexByDataset.get(ds.getId());
                if (index != null) {
                    sum += index;
                    counted++;
                }
            }
            if (counted > 0) {
                averageIndex = Math.round(sum / counted * 10000.0) / 10000.0;
            }
        }
        Map<String, BigDecimal> volumeByCategory = new LinkedHashMap<>();
        for (Dataset ds : datasets) {
            String categoryName = ds.getCategory() != null && !ds.getCategory().isBlank()
                    ? ds.getCategory().trim()
                    : "Без категории";
            BigDecimal size = ds.getSizeMb() != null ? ds.getSizeMb() : BigDecimal.ZERO;
            volumeByCategory.merge(categoryName, size, BigDecimal::add);
        }
        List<String> categoryLabels = new ArrayList<>(volumeByCategory.keySet());
        List<Double> categoryValues = volumeByCategory.values().stream()
                .map(v -> Math.round(v.doubleValue() * 100.0) / 100.0)
                .toList();

        BigDecimal totalVolume = BigDecimal.ZERO;
        double staleVolume = 0.0;
        double expiredVolume = 0.0;
        long ageSumTenths = 0;
        long ageCount = 0;
        long maxAgeDays = 0;
        Map<String, BigDecimal> volumeByDepartment = new LinkedHashMap<>();
        Map<String, BigDecimal> volumeBySourceType = new LinkedHashMap<>();
        Map<LocalDate, BigDecimal> addedByDate = new TreeMap<>();
        Map<String, List<Dataset>> byChecksum = new HashMap<>();
        Instant staleCutoff = now.minus(ecologyProperties.getStaleDays(), ChronoUnit.DAYS);
        for (Dataset ds : datasets) {
            BigDecimal size = ds.getSizeMb() != null ? ds.getSizeMb() : BigDecimal.ZERO;
            totalVolume = totalVolume.add(size);
            double staleShareForDataset = ds.getStaleRecordRatio() != null
                    ? Math.max(0.0, Math.min(1.0, ds.getStaleRecordRatio()))
                    : ((ds.getLastAccessedAt() == null || ds.getLastAccessedAt().isBefore(staleCutoff)) ? 1.0 : 0.0);
            staleVolume += size.doubleValue() * staleShareForDataset;
            double expiredShareForDataset = ds.getExpiredRecordRatio() != null
                    ? Math.max(0.0, Math.min(1.0, ds.getExpiredRecordRatio()))
                    : (expiredDatasetIds.contains(ds.getId()) ? 1.0 : 0.0);
            expiredVolume += size.doubleValue() * expiredShareForDataset;
            String department = ds.getDepartment() != null && !ds.getDepartment().isBlank()
                    ? ds.getDepartment().trim() : "Не указано";
            volumeByDepartment.merge(department, size, BigDecimal::add);
            String sourceType = ds.getSourceType() != null && !ds.getSourceType().isBlank()
                    ? ds.getSourceType().trim() : "Не указан";
            volumeBySourceType.merge(sourceType, size, BigDecimal::add);
            Instant createdAt = ds.getCreatedAt() != null ? ds.getCreatedAt() : now;
            LocalDate createdDate = createdAt.atZone(ZoneId.systemDefault()).toLocalDate();
            addedByDate.merge(createdDate, size, BigDecimal::add);
            long datasetAgeDays = ds.getCreatedAt() != null
                    ? Math.max(0, ChronoUnit.DAYS.between(ds.getCreatedAt(), now))
                    : (ds.getLastAccessedAt() != null
                            ? Math.max(0, ChronoUnit.DAYS.between(ds.getLastAccessedAt(), now)) : 0);
            double avgAgeValue = ds.getRecordAgeAvgDays() != null ? ds.getRecordAgeAvgDays() : datasetAgeDays;
            long maxAgeValue = ds.getRecordAgeMaxDays() != null ? ds.getRecordAgeMaxDays() : datasetAgeDays;
            ageSumTenths += Math.round(avgAgeValue * 10.0);
            ageCount++;
            if (maxAgeValue > maxAgeDays) {
                maxAgeDays = maxAgeValue;
            }
            if (ds.getChecksumMd5() != null && !ds.getChecksumMd5().isBlank()) {
                byChecksum.computeIfAbsent(ds.getChecksumMd5(), k -> new ArrayList<>()).add(ds);
            }
        }
        double derivedVolume = 0.0;
        for (List<Dataset> group : byChecksum.values()) {
            if (group.size() > 1) {
                double groupVolume = 0.0;
                for (Dataset ds : group) {
                    groupVolume += ds.getSizeMb() != null ? ds.getSizeMb().doubleValue() : 0.0;
                }
                derivedVolume += groupVolume * (group.size() - 1) / group.size();
            }
        }
        double totalVolumeMb = totalVolume.doubleValue();
        double avgAgeDays = ageCount > 0 ? Math.round((double) ageSumTenths / ageCount) / 10.0 : 0.0;
        double staleSharePercent = totalVolumeMb > 0 ? round2(staleVolume / totalVolumeMb * 100.0) : 0.0;
        double expiredSharePercent = totalVolumeMb > 0 ? round2(expiredVolume / totalVolumeMb * 100.0) : 0.0;
        double derivedSharePercent = totalVolumeMb > 0 ? round2(derivedVolume / totalVolumeMb * 100.0) : 0.0;
        double primaryFilesMb = fileStorageService.getDataDirSizeMb();
        double backupFilesMb = fileStorageService.getBackupDirSizeMb();
        double backupSharePercent = (primaryFilesMb + backupFilesMb) > 0
                ? round2(backupFilesMb / (primaryFilesMb + backupFilesMb) * 100.0) : 0.0;
        List<String> departmentLabels = new ArrayList<>(volumeByDepartment.keySet());
        List<Double> departmentValues = volumeByDepartment.values().stream()
                .map(v -> round2(v.doubleValue()))
                .toList();
        List<String> sourceTypeLabels = new ArrayList<>(volumeBySourceType.keySet());
        List<Double> sourceTypeValues = volumeBySourceType.values().stream()
                .map(v -> round2(v.doubleValue()))
                .toList();
        List<String> volumeDynamicsLabels = new ArrayList<>();
        List<Double> volumeDynamicsValues = new ArrayList<>();
        BigDecimal cumulative = BigDecimal.ZERO;
        DateTimeFormatter volumeDateFormat = DateTimeFormatter.ofPattern("dd.MM.yyyy");
        for (Map.Entry<LocalDate, BigDecimal> entry : addedByDate.entrySet()) {
            cumulative = cumulative.add(entry.getValue());
            volumeDynamicsLabels.add(entry.getKey().format(volumeDateFormat));
            volumeDynamicsValues.add(round2(cumulative.doubleValue()));
        }

        model.addAttribute("avgAgeDays", avgAgeDays);
        model.addAttribute("maxAgeDays", maxAgeDays);
        model.addAttribute("staleSharePercent", staleSharePercent);
        model.addAttribute("expiredSharePercent", expiredSharePercent);
        model.addAttribute("derivedSharePercent", derivedSharePercent);
        model.addAttribute("backupSharePercent", backupSharePercent);
        model.addAttribute("backupFilesMb", round2(backupFilesMb));
        model.addAttribute("primaryFilesMb", round2(primaryFilesMb));
        model.addAttribute("departmentLabels", departmentLabels);
        model.addAttribute("departmentValues", departmentValues);
        model.addAttribute("sourceTypeLabels", sourceTypeLabels);
        model.addAttribute("sourceTypeValues", sourceTypeValues);
        model.addAttribute("volumeDynamicsLabels", volumeDynamicsLabels);
        model.addAttribute("volumeDynamicsValues", volumeDynamicsValues);

        model.addAttribute("userCount", userRepository.count());
        model.addAttribute("averageIndex", averageIndex);
        model.addAttribute("categoryLabels", categoryLabels);
        model.addAttribute("categoryValues", categoryValues);
        model.addAttribute("retentionRules", retentionRules);
        model.addAttribute("expiredDatasetIds", expiredDatasetIds);
        if (currentUser.getRole() == Role.ADMIN) {
            model.addAttribute("allUsers", userRepository.findAll());
        }

        model.addAttribute("user", currentUser);
        model.addAttribute("datasets", datasets);
        model.addAttribute("latestIndexByDataset", latestIndexByDataset);
        model.addAttribute("history", history);
        model.addAttribute("canViewAudit", canViewAudit);
        model.addAttribute("logs", logs.stream().limit(15).toList());
        model.addAttribute("backups", backups.stream().limit(5).toList());
        model.addAttribute("q", q);
        model.addAttribute("category", category);
        model.addAttribute("status", statusFilter != null ? statusFilter.name() : null);
        model.addAttribute("minSize", minSize);
        model.addAttribute("maxSize", maxSize);
        model.addAttribute("lastAccessBefore", lastAccessBefore);
        model.addAttribute("sortBy", sortBy);
        model.addAttribute("dir", dir);
        model.addAttribute("retentionRules", retentionRuleRepository.findAll());
        model.addAttribute("costReport", costReport);
        model.addAttribute("importDir", directoryImportService.getImportDir());
        model.addAttribute("sourceDbUrl", databaseSourceService.getUrl());
        model.addAttribute("sourceDbSchema", databaseSourceService.getSchema());
        model.addAttribute("sourceApiUrl", apiSourceService.getIndexUrl());

        return "dashboard";
    }

    @GetMapping("/login")
    public String loginPage() {
        return "login";
    }

    @GetMapping("/datasets/{id}/edit")
    public String editDatasetPage(@PathVariable Long id,
                                  @AuthenticationPrincipal UserDetails principal,
                                  Model model) {
        User currentUser = userRepository.findByEmail(principal.getUsername()).orElseThrow();
        Dataset dataset = datasetRepository.findById(id).orElseThrow();
        if (!canEditDataset(currentUser, dataset)) {
            throw new AccessDeniedException("Недостаточно прав для редактирования набора данных");
        }
        long days = dataset.getLastAccessedAt() == null
                ? 0
                : Math.max(0, ChronoUnit.DAYS.between(dataset.getLastAccessedAt(), Instant.now()));
        model.addAttribute("user", currentUser);
        model.addAttribute("dataset", dataset);
        model.addAttribute("daysSinceLastAccess", days);
        return "edit";
    }

    @PostMapping("/datasets/{id}/edit")
    public String updateDataset(@PathVariable Long id,
                                @AuthenticationPrincipal UserDetails principal,
                                @RequestParam String name,
                                @RequestParam(required = false) String category,
                                @RequestParam(required = false) String department,
                                @RequestParam(required = false) BigDecimal sizeMb,
                                @RequestParam(required = false) Long recordCount,
                                @RequestParam(required = false) String checksumMd5,
                                @RequestParam(required = false) Integer retentionDays,
                                @RequestParam(defaultValue = "0") int daysSinceLastAccess,
                                RedirectAttributes redirectAttributes) {
        User currentUser = userRepository.findByEmail(principal.getUsername()).orElseThrow();
        Dataset dataset = datasetRepository.findById(id).orElseThrow();
        if (!canEditDataset(currentUser, dataset)) {
            throw new AccessDeniedException("Недостаточно прав для редактирования набора данных");
        }
        if (name.isBlank()) {
            throw new IllegalArgumentException("Наименование набора не может быть пустым");
        }
        if (sizeMb != null && sizeMb.compareTo(BigDecimal.ZERO) < 0) {
            throw new IllegalArgumentException("Размер набора не может быть отрицательным");
        }
        if (recordCount != null && recordCount < 0) {
            throw new IllegalArgumentException("Число записей не может быть отрицательным");
        }
        if (retentionDays != null && retentionDays <= 0) {
            throw new IllegalArgumentException("Срок хранения должен быть положительным");
        }
        if (daysSinceLastAccess < 0) {
            throw new IllegalArgumentException("Число дней без доступа не может быть отрицательным");
        }

        dataset.setName(name.trim());
        dataset.setCategory(category == null || category.isBlank() ? null : category.trim());
        if (department != null) {
            dataset.setDepartment(normalizeText(department, 100));
        }
        dataset.setSizeMb(sizeMb);
        dataset.setRecordCount(recordCount);
        dataset.setChecksumMd5(checksumMd5 == null || checksumMd5.isBlank() ? null : checksumMd5.trim());
        if (retentionDays != null) {
            dataset.setRetentionDays(retentionDays);
        }
        dataset.setLastAccessedAt(Instant.now().minus(daysSinceLastAccess, ChronoUnit.DAYS));
        datasetRepository.save(dataset);

        auditLogRepository.save(AuditLog.builder()
                .timestamp(Instant.now())
                .userId(currentUser.getId())
                .action(AuditAction.EDIT)
                .details(Map.of(
                        "event", "DATASET_UPDATED",
                        "datasetId", dataset.getId(),
                        "name", dataset.getName()
                ))
                .build());

        redirectAttributes.addFlashAttribute("statusMessage", "Карточка набора обновлена");
        return "redirect:/";
    }

    private boolean canEditDataset(User user, Dataset dataset) {
        if (user.getRole() == Role.STEWARD) {
            return true;
        }
        return user.getRole() == Role.OWNER
                && dataset.getOwner() != null
                && dataset.getOwner().getId().equals(user.getId());
    }

    @PostMapping("/datasets/create")
    public String createDataset(@AuthenticationPrincipal UserDetails principal,
                                @RequestParam String name,
                                @RequestParam(required = false) String category,
                                @RequestParam(required = false) String department,
                                @RequestParam(required = false) BigDecimal sizeMb,
                                @RequestParam(required = false) Long recordCount,
                                @RequestParam(required = false) String checksumMd5,
                                @RequestParam(defaultValue = "0") int daysSinceLastAccess,
                                @RequestParam(defaultValue = "1825") Integer retentionDays,
                                @RequestParam(value = "file", required = false) MultipartFile file,
                                RedirectAttributes redirectAttributes) {
        User currentUser = userRepository.findByEmail(principal.getUsername()).orElseThrow();
        if (currentUser.getRole() != Role.OWNER && currentUser.getRole() != Role.STEWARD) {
            throw new AccessDeniedException("Недостаточно прав для создания набора данных");
        }

        BigDecimal finalSizeMb = sizeMb;
        Long finalRecordCount = recordCount;
        String finalMd5 = checksumMd5;
        String storageKey = null;
        Double csvDupRatio = null;
        Double csvMissRatio = null;
        Double csvCompressibility = null;
        Double csvDomainViolation = null;
        Double csvAnomaly = null;
        Double csvVersion = null;
        Double csvRecordAgeAvg = null;
        Long csvRecordAgeMax = null;
        Double csvStaleRecordRatio = null;
        Double csvExpiredRecordRatio = null;

        if (file != null && !file.isEmpty()) {
            int effectiveRetention = retentionDays != null && retentionDays > 0 ? retentionDays : 1825;
            CsvInventoryResult inv = csvInventoryService.analyze(
                    file, ecologyProperties.getStaleDays(), effectiveRetention);
            finalSizeMb = inv.getSizeMb();
            finalRecordCount = inv.getRecordCount();
            if (finalMd5 == null || finalMd5.isBlank()) {
                finalMd5 = inv.getChecksumMd5();
            }
            csvDupRatio = inv.getDuplicateRowRatio();
            csvMissRatio = inv.getMissingFieldRatio();
            csvCompressibility = inv.getCompressibilityRatio();
            csvDomainViolation = inv.getDomainViolationRatio();
            csvAnomaly = inv.getAnomalyRatio();
            csvVersion = inv.getVersionRowRatio();
            csvRecordAgeAvg = inv.getRecordAgeAvgDays();
            csvRecordAgeMax = inv.getRecordAgeMaxDays();
            csvStaleRecordRatio = inv.getStaleRecordRatio();
            csvExpiredRecordRatio = inv.getExpiredRecordRatio();
            storageKey = fileStorageService.store(file);
        }

        Dataset saved = datasetRepository.save(Dataset.builder()
                .owner(currentUser)
                .name(name)
                .category(category)
                .department(normalizeText(department, 100))
                .sizeMb(finalSizeMb)
                .recordCount(finalRecordCount)
                .checksumMd5(finalMd5)
                .lastAccessedAt(Instant.now().minus(daysSinceLastAccess, ChronoUnit.DAYS))
                .retentionDays(retentionDays)
                .storageKey(storageKey)
                .duplicateRowRatio(csvDupRatio)
                .missingFieldRatio(csvMissRatio)
                .compressibilityRatio(csvCompressibility)
                .domainViolationRatio(csvDomainViolation)
                .anomalyRatio(csvAnomaly)
                .versionRowRatio(csvVersion)
                .recordAgeAvgDays(csvRecordAgeAvg)
                .recordAgeMaxDays(csvRecordAgeMax)
                .staleRecordRatio(csvStaleRecordRatio)
                .expiredRecordRatio(csvExpiredRecordRatio)
                .sourceType(file != null && !file.isEmpty() ? "UPLOAD" : "MANUAL")
                .sourceLocation(storageKey)
                .build());

        auditLogRepository.save(AuditLog.builder()
                .timestamp(Instant.now())
                .userId(currentUser.getId())
                .action(AuditAction.CREATE)
                .details(Map.of(
                        "datasetId", saved.getId(),
                        "name", saved.getName(),
                        "fromCsv", file != null && !file.isEmpty()
                ))
                .build());

        EcologyReportDto report = ecologyService.evaluateAndSave(
                saved.getId(), currentUser.getId(), csvDupRatio, csvMissRatio);
        redirectAttributes.addFlashAttribute("lastReport", report);
        return "redirect:/";
    }

    @PostMapping("/datasets/import")
    public String importFromDirectory(@AuthenticationPrincipal UserDetails principal,
                                      @RequestParam(required = false) String category,
                                      @RequestParam(defaultValue = "1825") Integer retentionDays,
                                      RedirectAttributes redirectAttributes) {
        User currentUser = userRepository.findByEmail(principal.getUsername()).orElseThrow();
        if (currentUser.getRole() != Role.OWNER && currentUser.getRole() != Role.STEWARD) {
            throw new AccessDeniedException("Недостаточно прав для импорта наборов данных");
        }
        if (retentionDays == null || retentionDays <= 0) {
            throw new IllegalArgumentException("Срок хранения должен быть положительным");
        }
        List<DirectoryImportService.ImportedFile> files =
                directoryImportService.listCsvFiles(ecologyProperties.getStaleDays(), retentionDays);
        if (files.isEmpty()) {
            redirectAttributes.addFlashAttribute("errorMessage",
                    "В каталоге импорта " + directoryImportService.getImportDir() + " нет CSV-файлов");
            return "redirect:/";
        }
        int imported = 0;
        for (DirectoryImportService.ImportedFile file : files) {
            CsvInventoryResult inventory = file.inventory();
            Dataset saved = datasetRepository.save(Dataset.builder()
                    .owner(currentUser)
                    .name(file.name())
                    .category(category == null || category.isBlank() ? null : category.trim())
                    .sizeMb(inventory.getSizeMb())
                    .recordCount(inventory.getRecordCount())
                    .checksumMd5(inventory.getChecksumMd5())
                    .lastAccessedAt(Instant.now())
                    .retentionDays(retentionDays)
                    .storageKey(file.storageKey())
                    .duplicateRowRatio(inventory.getDuplicateRowRatio())
                    .missingFieldRatio(inventory.getMissingFieldRatio())
                    .compressibilityRatio(inventory.getCompressibilityRatio())
                    .domainViolationRatio(inventory.getDomainViolationRatio())
                    .anomalyRatio(inventory.getAnomalyRatio())
                    .versionRowRatio(inventory.getVersionRowRatio())
                    .recordAgeAvgDays(inventory.getRecordAgeAvgDays())
                    .recordAgeMaxDays(inventory.getRecordAgeMaxDays())
                    .staleRecordRatio(inventory.getStaleRecordRatio())
                    .expiredRecordRatio(inventory.getExpiredRecordRatio())
                    .createdAt(file.createdAt())
                    .updatedAt(file.updatedAt())
                    .sourceType("DIRECTORY")
                    .sourceLocation(file.name() + ".csv")
                    .build());
            auditLogRepository.save(AuditLog.builder()
                    .timestamp(Instant.now())
                    .userId(currentUser.getId())
                    .action(AuditAction.CREATE)
                    .details(Map.of(
                            "datasetId", saved.getId(),
                            "name", saved.getName(),
                            "fromDirectory", true
                    ))
                    .build());
            ecologyService.evaluateAndSave(saved.getId(), currentUser.getId(),
                    inventory.getDuplicateRowRatio(), inventory.getMissingFieldRatio());
            imported++;
        }
        redirectAttributes.addFlashAttribute("statusMessage", "Импортировано наборов из каталога: " + imported);
        return "redirect:/";
    }

    @PostMapping("/datasets/import-db")
    public String importFromDatabase(@AuthenticationPrincipal UserDetails principal,
                                     @RequestParam(defaultValue = "1825") Integer retentionDays,
                                     RedirectAttributes redirectAttributes) {
        User currentUser = userRepository.findByEmail(principal.getUsername()).orElseThrow();
        if (currentUser.getRole() != Role.OWNER && currentUser.getRole() != Role.STEWARD) {
            throw new AccessDeniedException("Недостаточно прав для импорта наборов данных");
        }
        if (retentionDays == null || retentionDays <= 0) {
            throw new IllegalArgumentException("Срок хранения должен быть положительным");
        }
        List<DatabaseSourceService.SourceTable> tables = databaseSourceService.listTables();
        if (tables.isEmpty()) {
            redirectAttributes.addFlashAttribute("errorMessage",
                    "В схеме " + databaseSourceService.getSchema() + " базы данных источника нет таблиц");
            return "redirect:/";
        }
        int imported = 0;
        int skipped = 0;
        for (DatabaseSourceService.SourceTable table : tables) {
            if (datasetRepository.existsByName(table.name())) {
                skipped++;
                continue;
            }
            Dataset saved = datasetRepository.save(Dataset.builder()
                    .owner(currentUser)
                    .name(table.name())
                    .category(table.category())
                    .sizeMb(table.sizeMb())
                    .recordCount(table.recordCount())
                    .checksumMd5(table.checksumMd5())
                    .lastAccessedAt(table.lastAccessedAt())
                    .retentionDays(retentionDays)
                    .createdAt(table.createdAt())
                    .updatedAt(table.updatedAt())
                    .sourceType("DATABASE")
                    .sourceLocation(databaseSourceService.getSchema() + "." + table.name())
                    .build());
            auditLogRepository.save(AuditLog.builder()
                    .timestamp(Instant.now())
                    .userId(currentUser.getId())
                    .action(AuditAction.CREATE)
                    .details(Map.of(
                            "datasetId", saved.getId(),
                            "name", saved.getName(),
                            "fromDatabase", true,
                            "sourceTable", table.name(),
                            "tableType", table.tableType()
                    ))
                    .build());
            ecologyService.evaluateAndSave(saved.getId(), currentUser.getId());
            imported++;
        }
        redirectAttributes.addFlashAttribute("statusMessage",
                "Импортировано таблиц из базы данных: " + imported + ", пропущено уже существующих: " + skipped);
        return "redirect:/";
    }

    @PostMapping("/datasets/import-api")
    public String importFromApi(@AuthenticationPrincipal UserDetails principal,
                                @RequestParam(defaultValue = "1825") Integer retentionDays,
                                RedirectAttributes redirectAttributes) {
        User currentUser = userRepository.findByEmail(principal.getUsername()).orElseThrow();
        if (currentUser.getRole() != Role.OWNER && currentUser.getRole() != Role.STEWARD) {
            throw new AccessDeniedException("Недостаточно прав для импорта наборов данных");
        }
        if (retentionDays == null || retentionDays <= 0) {
            throw new IllegalArgumentException("Срок хранения должен быть положительным");
        }
        List<ApiSourceService.ApiDataset> apiDatasets = apiSourceService.listDatasets();
        if (apiDatasets.isEmpty()) {
            redirectAttributes.addFlashAttribute("errorMessage",
                    "Внешний API источника не вернул наборов данных");
            return "redirect:/";
        }
        int imported = 0;
        int skipped = 0;
        for (ApiSourceService.ApiDataset item : apiDatasets) {
            if (datasetRepository.existsByName(item.name())) {
                skipped++;
                continue;
            }
            Dataset saved = datasetRepository.save(Dataset.builder()
                    .owner(currentUser)
                    .name(item.name())
                    .category(item.category())
                    .sizeMb(item.sizeMb())
                    .recordCount(item.recordCount())
                    .checksumMd5(item.checksumMd5())
                    .lastAccessedAt(item.lastAccessedAt())
                    .retentionDays(retentionDays)
                    .createdAt(item.createdAt())
                    .updatedAt(item.updatedAt())
                    .sourceType("API")
                    .sourceLocation(item.contentUrl().length() > 255
                            ? item.contentUrl().substring(0, 255) : item.contentUrl())
                    .build());
            auditLogRepository.save(AuditLog.builder()
                    .timestamp(Instant.now())
                    .userId(currentUser.getId())
                    .action(AuditAction.CREATE)
                    .details(Map.of(
                            "datasetId", saved.getId(),
                            "name", saved.getName(),
                            "fromApi", true,
                            "apiType", item.type() == null ? "" : item.type(),
                            "apiOwner", item.owner() == null ? "" : item.owner()
                    ))
                    .build());
            ecologyService.evaluateAndSave(saved.getId(), currentUser.getId());
            imported++;
        }
        redirectAttributes.addFlashAttribute("statusMessage",
                "Импортировано наборов из API: " + imported + ", пропущено уже существующих: " + skipped);
        return "redirect:/";
    }

    @PostMapping("/datasets/{id}/evaluate")
    public String evaluateDataset(@PathVariable Long id,
                                  @AuthenticationPrincipal UserDetails principal,
                                  RedirectAttributes redirectAttributes) {
        User currentUser = userRepository.findByEmail(principal.getUsername()).orElseThrow();
        Dataset dataset = datasetRepository.findById(id).orElseThrow();
        boolean ownDataset = dataset.getOwner() != null
                && dataset.getOwner().getId().equals(currentUser.getId());
        if (currentUser.getRole() == Role.OWNER && !ownDataset) {
            throw new AccessDeniedException("Можно оценивать только свои наборы данных");
        }
        if (currentUser.getRole() != Role.OWNER && currentUser.getRole() != Role.STEWARD) {
            throw new AccessDeniedException("Недостаточно прав для оценки набора данных");
        }
        EcologyReportDto report = ecologyService.evaluateAndSave(id, currentUser.getId());
        redirectAttributes.addFlashAttribute("lastReport", report);
        return "redirect:/";
    }

    @PostMapping("/retention-rules")
    public String createRetentionRule(@AuthenticationPrincipal UserDetails principal,
                                      @RequestParam String category,
                                      @RequestParam Integer daysToKeep,
                                      @RequestParam RetentionAction action) {
        User currentUser = userRepository.findByEmail(principal.getUsername()).orElseThrow();
        if (currentUser.getRole() != Role.STEWARD && currentUser.getRole() != Role.ADMIN) {
            return "redirect:/";
        }

        RetentionRule rule = retentionRuleRepository.findFirstByCategoryIgnoreCase(category.trim())
                .orElseGet(RetentionRule::new);
        rule.setCategory(category.trim());
        rule.setDaysToKeep(daysToKeep);
        rule.setAction(action);
        retentionRuleRepository.save(rule);

        auditLogRepository.save(AuditLog.builder()
                .timestamp(Instant.now())
                .userId(currentUser.getId())
                .action(AuditAction.EDIT)
                .details(Map.of(
                        "event", "RETENTION_RULE_SAVED",
                        "category", rule.getCategory(),
                        "daysToKeep", rule.getDaysToKeep(),
                        "action", rule.getAction().name()
                ))
                .build());

        return "redirect:/";
    }

    @PostMapping("/datasets/{id}/request-removal")
    public String requestRemoval(@PathVariable Long id,
                                 @RequestParam(defaultValue = "DELETE") RetentionAction action,
                                 @AuthenticationPrincipal UserDetails principal) {
        User currentUser = userRepository.findByEmail(principal.getUsername()).orElseThrow();
        Dataset ds = datasetRepository.findById(id).orElseThrow();

        boolean isOwner = ds.getOwner() != null && ds.getOwner().getId().equals(currentUser.getId());
        if (currentUser.getRole() == Role.OWNER && isOwner) {
            ds.setStatus(action == RetentionAction.ARCHIVE
                    ? LifecycleStatus.ARCHIVE_REQUESTED
                    : LifecycleStatus.DELETE_REQUESTED);
            datasetRepository.save(ds);

            auditLogRepository.save(AuditLog.builder()
                    .timestamp(Instant.now())
                    .userId(currentUser.getId())
                    .action(AuditAction.EDIT)
                    .details(Map.of(
                            "event", "REMOVAL_REQUESTED",
                            "datasetId", ds.getId(),
                            "requestedAction", action.name()
                    ))
                    .build());
        }
        return "redirect:/";
    }

    @PostMapping("/datasets/{id}/approve-removal")
    public String approveRemoval(@PathVariable Long id,
                                 @AuthenticationPrincipal UserDetails principal) {
        User currentUser = userRepository.findByEmail(principal.getUsername()).orElseThrow();
        if (currentUser.getRole() != Role.STEWARD && currentUser.getRole() != Role.ADMIN) {
            return "redirect:/";
        }

        Dataset ds = datasetRepository.findById(id).orElseThrow();
        if (ds.getStatus() == LifecycleStatus.ARCHIVE_REQUESTED) {
            ds.setStatus(LifecycleStatus.ARCHIVED);
        } else if (ds.getStatus() == LifecycleStatus.DELETE_REQUESTED) {
            ds.setStatus(LifecycleStatus.APPROVED_FOR_DELETE);
        }
        datasetRepository.save(ds);

        auditLogRepository.save(AuditLog.builder()
                .timestamp(Instant.now())
                .userId(currentUser.getId())
                .action(AuditAction.EDIT)
                .details(Map.of(
                        "event", "REMOVAL_APPROVED_BY_STEWARD",
                        "datasetId", ds.getId(),
                        "newStatus", ds.getStatus().name()
                ))
                .build());

        return "redirect:/";
    }

    @PostMapping("/datasets/{id}/execute-delete")
    @Transactional
    public String executeDelete(@PathVariable Long id,
                                @AuthenticationPrincipal UserDetails principal) {
        User currentUser = userRepository.findByEmail(principal.getUsername()).orElseThrow();
        if (currentUser.getRole() != Role.ADMIN) {
            return "redirect:/";
        }

        Dataset ds = datasetRepository.findById(id).orElseThrow();
        if (ds.getStatus() == LifecycleStatus.APPROVED_FOR_DELETE) {
            String datasetName = ds.getName();
            String storageKey = ds.getStorageKey();
            metricsHistoryRepository.deleteAllByDatasetId(id);
            datasetRepository.delete(ds);
            fileStorageService.delete(storageKey);
            auditLogRepository.save(AuditLog.builder()
                    .timestamp(Instant.now())
                    .userId(currentUser.getId())
                    .action(AuditAction.DELETE)
                    .details(Map.of(
                            "event", "PHYSICAL_DELETE_EXECUTED",
                            "deletedDatasetId", id,
                            "name", datasetName
                    ))
                    .build());
        }
        return "redirect:/";
    }

    @PostMapping("/admin/backup")
    public String createBackup(@AuthenticationPrincipal UserDetails principal,
                               @RequestParam(defaultValue = "FULL") BackupType type,
                               RedirectAttributes redirectAttributes) {
        User currentUser = userRepository.findByEmail(principal.getUsername()).orElseThrow();
        if (currentUser.getRole() != Role.ADMIN) {
            return "redirect:/";
        }

        BackupMetadata backup = backupService.createBackup(type, currentUser.getId());
        redirectAttributes.addFlashAttribute("statusMessage",
                "Создана резервная копия (" + backup.getType() + "), объектов: "
                        + backup.getItemCount() + ", SHA-256: " + backup.getChecksum().substring(0, 12) + "...");
        return "redirect:/";
    }

    @PostMapping("/admin/backup/{id}/verify")
    public String verifyBackup(@PathVariable String id,
                               @AuthenticationPrincipal UserDetails principal,
                               RedirectAttributes redirectAttributes) {
        User currentUser = userRepository.findByEmail(principal.getUsername()).orElseThrow();
        if (currentUser.getRole() != Role.ADMIN) {
            return "redirect:/";
        }

        boolean valid = backupService.verifyIntegrity(id);
        redirectAttributes.addFlashAttribute("statusMessage",
                valid ? "Проверка целостности пройдена: контрольная сумма SHA-256 совпадает."
                        : "Внимание: контрольная сумма копии не совпадает!");
        return "redirect:/";
    }

    @PostMapping("/admin/backup/{id}/restore")
    public String restoreBackup(@PathVariable String id,
                                @AuthenticationPrincipal UserDetails principal,
                                RedirectAttributes redirectAttributes) {
        User currentUser = userRepository.findByEmail(principal.getUsername()).orElseThrow();
        if (currentUser.getRole() != Role.ADMIN) {
            return "redirect:/";
        }

        try {
            int restored = backupService.restoreFromBackup(id, currentUser.getId());
            redirectAttributes.addFlashAttribute("statusMessage",
                    "Восстановление выполнено успешно. Восстановлено наборов данных: " + restored);
        } catch (Exception e) {
            redirectAttributes.addFlashAttribute("errorMessage", e.getMessage());
        }
        return "redirect:/";
    }

    @PostMapping("/admin/users/{id}/role")
    public String updateUserRole(@PathVariable Long id,
                                 @RequestParam Role role,
                                 @AuthenticationPrincipal UserDetails principal,
                                 RedirectAttributes redirectAttributes) {
        User currentUser = userRepository.findByEmail(principal.getUsername()).orElseThrow();
        if (currentUser.getRole() != Role.ADMIN) {
            return "redirect:/";
        }

        User targetUser = userRepository.findById(id).orElseThrow();
        Role oldRole = targetUser.getRole();
        targetUser.setRole(role);
        userRepository.save(targetUser);

        auditLogRepository.save(AuditLog.builder()
                .timestamp(Instant.now())
                .userId(currentUser.getId())
                .action(AuditAction.EDIT)
                .details(Map.of(
                        "event", "USER_ROLE_CHANGED",
                        "targetUserEmail", targetUser.getEmail(),
                        "oldRole", oldRole.name(),
                        "newRole", role.name()
                ))
                .build());

        redirectAttributes.addFlashAttribute("statusMessage",
                "Роль пользователя " + targetUser.getFullName() + " изменена на " + role.name());
        return "redirect:/";
    }

    @GetMapping(value = "/reports/ecology.csv", produces = "text/csv; charset=UTF-8")
    @ResponseBody
    public org.springframework.http.ResponseEntity<byte[]> exportEcologyReport(
            @AuthenticationPrincipal UserDetails principal) {
        User currentUser = userRepository.findByEmail(principal.getUsername()).orElseThrow();
        if (currentUser.getRole() != Role.AUDITOR && currentUser.getRole() != Role.ADMIN) {
            throw new AccessDeniedException("Экспорт отчёта доступен только аудитору и администратору");
        }

        List<Dataset> datasets = datasetRepository.findAll();
        List<MetricsHistory> history = metricsHistoryRepository.findAllByOrderByCalculatedAtAsc();

        Map<Long, MetricsHistory> latestMetrics = new HashMap<>();
        for (MetricsHistory mh : history) {
            if (mh.getDataset() != null) {
                MetricsHistory prev = latestMetrics.get(mh.getDataset().getId());
                if (prev == null || (mh.getCalculatedAt() != null && prev.getCalculatedAt() != null
                        && mh.getCalculatedAt().isAfter(prev.getCalculatedAt()))) {
                    latestMetrics.put(mh.getDataset().getId(), mh);
                }
            }
        }

        StringBuilder csv = new StringBuilder();
        csv.append('\uFEFF');
        csv.append("ID;Название;Категория;Размер_МБ;Записей;MD5;Статус;Владелец;Индекс_I;Дата_расчёта\n");

        for (Dataset ds : datasets) {
            MetricsHistory mh = latestMetrics.get(ds.getId());
            csv.append(ds.getId()).append(';')
                    .append(escapeCsv(ds.getName())).append(';')
                    .append(escapeCsv(ds.getCategory())).append(';')
                    .append(ds.getSizeMb() != null ? ds.getSizeMb().toPlainString() : "0").append(';')
                    .append(ds.getRecordCount() != null ? ds.getRecordCount() : 0).append(';')
                    .append(escapeCsv(ds.getChecksumMd5())).append(';')
                    .append(ds.getStatus() != null ? ds.getStatus().name() : "ACTIVE").append(';')
                    .append(ds.getOwner() != null ? escapeCsv(ds.getOwner().getFullName()) : "").append(';')
                    .append(mh != null && mh.getIntegralIndex() != null ? mh.getIntegralIndex() : "").append(';')
                    .append(mh != null && mh.getCalculatedAt() != null ? mh.getCalculatedAt().toString() : "").append('\n');
        }

        auditLogRepository.save(AuditLog.builder()
                .timestamp(Instant.now())
                .userId(currentUser.getId())
                .action(AuditAction.VIEW)
                .details(Map.of("event", "ECOLOGY_CSV_REPORT_EXPORTED", "rows", datasets.size()))
                .build());

        byte[] bytes = csv.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8);
        return org.springframework.http.ResponseEntity.ok()
                .header(org.springframework.http.HttpHeaders.CONTENT_DISPOSITION,
                        "attachment; filename=\"insurance_ecology_report.csv\"")
                .body(bytes);
    }

    private String normalizeText(String value, int maxLength) {
        if (value == null || value.isBlank()) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.length() > maxLength ? trimmed.substring(0, maxLength) : trimmed;
    }

    private double round2(double value) {
        return Math.round(value * 100.0) / 100.0;
    }

    private String escapeCsv(String val) {
        if (val == null) return "";
        return "\"" + val.replace("\"", "\"\"") + "\"";
    }
}
