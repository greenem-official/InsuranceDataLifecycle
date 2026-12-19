package org.daylight.insurancecompany.service;

import lombok.RequiredArgsConstructor;
import org.daylight.insurancecompany.config.StorageProperties;
import org.daylight.insurancecompany.dto.CsvInventoryResult;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.attribute.BasicFileAttributes;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.stream.Stream;

@Service
@RequiredArgsConstructor
public class DirectoryImportService {
    private final StorageProperties props;
    private final CsvInventoryService csvInventoryService;
    private final FileStorageService fileStorageService;

    public record ImportedFile(String name, CsvInventoryResult inventory, String storageKey,
                               Instant createdAt, Instant updatedAt) {
    }

    public String getImportDir() {
        return props.getImportDir();
    }

    public List<ImportedFile> listCsvFiles() {
        return listCsvFiles(365, 1825);
    }

    public List<ImportedFile> listCsvFiles(int staleDays, int retentionDays) {
        Path dir = Paths.get(props.getImportDir());
        if (!Files.isDirectory(dir)) {
            return List.of();
        }
        try (Stream<Path> stream = Files.list(dir)) {
            return stream
                    .filter(Files::isRegularFile)
                    .filter(path -> path.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".csv"))
                    .sorted()
                    .map(path -> readFile(path, staleDays, retentionDays))
                    .toList();
        } catch (IOException e) {
            throw new IllegalStateException("Не удалось прочитать каталог импорта: " + e.getMessage(), e);
        }
    }

    private ImportedFile readFile(Path file, int staleDays, int retentionDays) {
        try {
            byte[] content = Files.readAllBytes(file);
            BasicFileAttributes attributes = Files.readAttributes(file, BasicFileAttributes.class);
            Instant createdAt = attributes.creationTime().toInstant();
            Instant updatedAt = attributes.lastModifiedTime().toInstant();
            CsvInventoryResult inventory = csvInventoryService.analyze(content, staleDays, retentionDays);
            String storageKey = fileStorageService.store(content);
            String fileName = file.getFileName().toString();
            String name = fileName.substring(0, fileName.length() - 4);
            return new ImportedFile(name, inventory, storageKey, createdAt, updatedAt);
        } catch (IOException e) {
            throw new IllegalStateException("Не удалось прочитать файл " + file.getFileName() + ": " + e.getMessage(), e);
        }
    }
}
