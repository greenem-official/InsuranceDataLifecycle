package org.daylight.insurancecompany.service;

import lombok.RequiredArgsConstructor;
import org.daylight.insurancecompany.config.StorageProperties;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.util.List;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class FileStorageService {
    private final StorageProperties props;

    public String store(MultipartFile file) {
        if (file == null || file.isEmpty()) {
            return null;
        }
        String key = UUID.randomUUID() + ".csv";
        Path target = resolveIn(props.getDataDir(), key);
        try {
            Files.createDirectories(target.getParent());
            try (InputStream input = file.getInputStream()) {
                Files.copy(input, target, StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (IOException e) {
            throw new IllegalStateException("Не удалось сохранить CSV-файл: " + e.getMessage(), e);
        }
        return key;
    }

    public void delete(String storageKey) {
        if (storageKey == null || storageKey.isBlank()) {
            return;
        }
        try {
            Files.deleteIfExists(resolveIn(props.getDataDir(), storageKey));
        } catch (IOException | IllegalArgumentException ignored) {
        }
    }

    public void backup(String storageKey, String backupId) {
        if (storageKey == null || storageKey.isBlank() || backupId == null || backupId.isBlank()) {
            return;
        }
        Path source = resolveIn(props.getDataDir(), storageKey);
        if (!Files.exists(source)) {
            return;
        }
        Path target = resolveIn(props.getBackupDir(), backupId + "/" + storageKey);
        try {
            Files.createDirectories(target.getParent());
            Files.copy(source, target, StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException e) {
            throw new IllegalStateException("Не удалось скопировать файл в резервную копию: " + e.getMessage(), e);
        }
    }

    public boolean restore(String storageKey, List<String> backupIds) {
        if (storageKey == null || storageKey.isBlank()) {
            return false;
        }
        for (String backupId : backupIds) {
            Path source = resolveIn(props.getBackupDir(), backupId + "/" + storageKey);
            if (!Files.exists(source)) {
                continue;
            }
            Path target = resolveIn(props.getDataDir(), storageKey);
            try {
                Files.createDirectories(target.getParent());
                Files.copy(source, target, StandardCopyOption.REPLACE_EXISTING);
                return true;
            } catch (IOException e) {
                throw new IllegalStateException("Не удалось восстановить файл из копии: " + e.getMessage(), e);
            }
        }
        return false;
    }

    private Path resolveIn(String dir, String relative) {
        Path base = Paths.get(dir).toAbsolutePath().normalize();
        Path file = base.resolve(relative).normalize();
        if (!file.startsWith(base)) {
            throw new IllegalArgumentException("Некорректный путь файла");
        }
        return file;
    }
}
