package org.daylight.insurancecompany.service;

import org.daylight.insurancecompany.dto.CsvInventoryResult;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.zip.GZIPOutputStream;

@Service
public class CsvInventoryService {
    private static final Pattern EMAIL = Pattern.compile("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$");
    private static final Pattern PHONE = Pattern.compile("^\\+?\\d{10,15}$");
    private static final int DEFAULT_STALE_DAYS = 365;
    private static final int DEFAULT_RETENTION_DAYS = 1825;

    public CsvInventoryResult analyze(MultipartFile file) {
        return analyze(file, DEFAULT_STALE_DAYS, DEFAULT_RETENTION_DAYS);
    }

    public CsvInventoryResult analyze(MultipartFile file, int staleDays, int retentionDays) {
        try {
            return analyze(file.getBytes(), staleDays, retentionDays);
        } catch (IOException e) {
            throw new IllegalArgumentException("Не удалось прочитать CSV-файл: " + e.getMessage(), e);
        }
    }

    public CsvInventoryResult analyze(byte[] bytes) {
        return analyze(bytes, DEFAULT_STALE_DAYS, DEFAULT_RETENTION_DAYS);
    }

    public CsvInventoryResult analyze(byte[] bytes, int staleDays, int retentionDays) {
        String md5 = calculateMd5(bytes);

        double mb = bytes.length / (1024.0 * 1024.0);
        BigDecimal sizeMb = BigDecimal.valueOf(mb).setScale(4, RoundingMode.HALF_UP);
        if (sizeMb.compareTo(BigDecimal.ZERO) <= 0 && bytes.length > 0) {
            sizeMb = BigDecimal.valueOf(0.01);
        }

        long totalDataRows = 0;
        long duplicateRows = 0;
        long rowsWithMissingFields = 0;
        long domainViolations = 0;
        long anomalies = 0;
        long versionRows = 0;
        long recordAgeSum = 0;
        long recordAgeMax = 0;
        long agedRecords = 0;
        long staleRecords = 0;
        long expiredRecords = 0;

        Set<String> seenRows = new HashSet<>();
        Map<String, String> firstRowByKey = new HashMap<>();
        List<String> headers = new ArrayList<>();
        LocalDate today = LocalDate.now(ZoneOffset.UTC);

        try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(new ByteArrayInputStream(bytes), StandardCharsets.UTF_8))) {
            String line;
            boolean isFirstLine = true;

            while ((line = reader.readLine()) != null) {
                if (isFirstLine) {
                    isFirstLine = false;
                    headers = parseHeader(line);
                    continue;
                }
                if (line.isBlank()) {
                    continue;
                }

                totalDataRows++;
                String trimmedLine = line.trim();
                boolean duplicate = !seenRows.add(trimmedLine);
                if (duplicate) {
                    duplicateRows++;
                }

                String[] cells = line.split("[,;]", -1);
                boolean hasEmpty = false;
                for (String cell : cells) {
                    if (cell == null || cell.trim().isEmpty()) {
                        hasEmpty = true;
                        break;
                    }
                }
                if (hasEmpty) {
                    rowsWithMissingFields++;
                }

                if (!headers.isEmpty()) {
                    RowCheck check = checkRow(headers, cells);
                    if (check.domainViolation()) {
                        domainViolations++;
                    }
                    if (check.anomaly()) {
                        anomalies++;
                    }
                    if (!duplicate) {
                        String key = extractKey(headers, cells);
                        if (key != null) {
                            String firstLine = firstRowByKey.putIfAbsent(key, trimmedLine);
                            if (firstLine != null && !firstLine.equals(trimmedLine)) {
                                versionRows++;
                            }
                        }
                    }
                    LocalDate recordDate = primaryRecordDate(headers, cells);
                    if (recordDate != null) {
                        long age = Math.max(0, ChronoUnit.DAYS.between(recordDate, today));
                        recordAgeSum += age;
                        if (age > recordAgeMax) {
                            recordAgeMax = age;
                        }
                        agedRecords++;
                        if (age > staleDays) {
                            staleRecords++;
                        }
                        if (age > retentionDays) {
                            expiredRecords++;
                        }
                    }
                }
            }
        } catch (IOException e) {
            throw new IllegalArgumentException("Не удалось прочитать CSV-файл: " + e.getMessage(), e);
        }

        return CsvInventoryResult.builder()
                .sizeMb(sizeMb)
                .recordCount(totalDataRows)
                .checksumMd5(md5)
                .duplicateRowRatio(ratio(duplicateRows, totalDataRows))
                .missingFieldRatio(ratio(rowsWithMissingFields, totalDataRows))
                .compressibilityRatio(compressibility(bytes))
                .domainViolationRatio(ratio(domainViolations, totalDataRows))
                .anomalyRatio(ratio(anomalies, totalDataRows))
                .versionRowRatio(ratio(versionRows, totalDataRows))
                .recordAgeAvgDays(agedRecords > 0 ? round1((double) recordAgeSum / agedRecords) : null)
                .recordAgeMaxDays(agedRecords > 0 ? recordAgeMax : null)
                .staleRecordRatio(agedRecords > 0 ? ratio(staleRecords, agedRecords) : 0.0)
                .expiredRecordRatio(agedRecords > 0 ? ratio(expiredRecords, agedRecords) : 0.0)
                .build();
    }

    private List<String> parseHeader(String line) {
        List<String> headers = new ArrayList<>();
        for (String cell : line.split("[,;]", -1)) {
            headers.add(cell.trim().toLowerCase(Locale.ROOT));
        }
        return headers;
    }

    private LocalDate primaryRecordDate(List<String> headers, String[] cells) {
        for (int i = 0; i < headers.size(); i++) {
            String header = headers.get(i);
            if (isDateColumn(header) && !header.contains("birth") && !header.contains("end")) {
                if (i < cells.length && cells[i] != null && !cells[i].trim().isEmpty()) {
                    try {
                        return LocalDate.parse(cells[i].trim());
                    } catch (DateTimeParseException e) {
                        return null;
                    }
                }
            }
        }
        return null;
    }

    private RowCheck checkRow(List<String> headers, String[] cells) {
        boolean violation = false;
        boolean anomaly = false;
        Map<String, LocalDate> dates = new HashMap<>();

        for (int i = 0; i < headers.size(); i++) {
            String header = headers.get(i);
            String value = i < cells.length && cells[i] != null ? cells[i].trim() : "";
            if (value.isEmpty()) {
                continue;
            }
            if (isNumericColumn(header)) {
                try {
                    BigDecimal number = new BigDecimal(value);
                    if (number.compareTo(BigDecimal.ZERO) < 0) {
                        anomaly = true;
                    }
                    if ("car_year".equals(header)
                            && (number.compareTo(BigDecimal.valueOf(1900)) < 0
                            || number.compareTo(BigDecimal.valueOf(2100)) > 0)) {
                        anomaly = true;
                    }
                } catch (NumberFormatException e) {
                    violation = true;
                }
            }
            if (isDateColumn(header)) {
                try {
                    dates.put(header, LocalDate.parse(value));
                } catch (DateTimeParseException e) {
                    violation = true;
                }
            }
            if (isEmailColumn(header) && !EMAIL.matcher(value).matches()) {
                violation = true;
            }
            if (isPhoneColumn(header) && !PHONE.matcher(value).matches()) {
                violation = true;
            }
        }

        LocalDate start = dates.get("start_date");
        LocalDate end = dates.get("end_date");
        if (start != null && end != null && end.isBefore(start)) {
            anomaly = true;
        }
        LocalDate incident = dates.get("incident_date");
        LocalDate report = dates.get("report_date");
        if (incident != null && report != null && report.isBefore(incident)) {
            anomaly = true;
        }
        LocalDate birth = dates.get("birth_date");
        LocalDate today = LocalDate.now(ZoneOffset.UTC);
        if (birth != null && (birth.isAfter(today) || birth.isBefore(today.minusYears(120)))) {
            anomaly = true;
        }
        return new RowCheck(violation, anomaly);
    }

    private String extractKey(List<String> headers, String[] cells) {
        for (int i = 0; i < headers.size(); i++) {
            String header = headers.get(i);
            if (header.equals("id") || header.endsWith("_id") || header.endsWith("_number")
                    || header.endsWith("_key") || header.endsWith("_code")) {
                String value = i < cells.length && cells[i] != null ? cells[i].trim() : "";
                return value.isEmpty() ? null : value;
            }
        }
        if (cells.length > 0 && cells[0] != null && !cells[0].trim().isEmpty()) {
            return cells[0].trim();
        }
        return null;
    }

    private boolean isNumericColumn(String header) {
        return header.contains("amount") || header.contains("sum") || header.contains("premium")
                || header.contains("payout") || header.contains("price") || header.contains("year")
                || header.contains("count") || header.contains("limit") || header.contains("balance");
    }

    private boolean isDateColumn(String header) {
        return header.endsWith("_date") || header.endsWith("_at") || header.equals("date");
    }

    private boolean isEmailColumn(String header) {
        return header.contains("email") || header.contains("mail");
    }

    private boolean isPhoneColumn(String header) {
        return header.contains("phone");
    }

    private double ratio(long part, long total) {
        return total > 0 ? round4((double) part / total) : 0.0;
    }

    private double compressibility(byte[] bytes) {
        if (bytes == null || bytes.length == 0) {
            return 0.0;
        }
        try (ByteArrayOutputStream output = new ByteArrayOutputStream();
             GZIPOutputStream gzip = new GZIPOutputStream(output)) {
            gzip.write(bytes);
            gzip.finish();
            double ratio = 1.0 - (double) output.size() / bytes.length;
            return round4(Math.max(0.0, Math.min(1.0, ratio)));
        } catch (IOException e) {
            throw new IllegalStateException("Не удалось оценить сжимаемость файла", e);
        }
    }

    private String calculateMd5(byte[] bytes) {
        try {
            MessageDigest md = MessageDigest.getInstance("MD5");
            byte[] digest = md.digest(bytes);
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("Алгоритм MD5 недоступен", e);
        }
    }

    private double round1(double value) {
        return Math.round(value * 10.0) / 10.0;
    }

    private double round4(double value) {
        return Math.round(value * 10000.0) / 10000.0;
    }

    private record RowCheck(boolean domainViolation, boolean anomaly) {
    }
}
