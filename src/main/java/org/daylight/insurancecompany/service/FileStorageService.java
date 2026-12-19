package org.daylight.insurancecompany.service;

import lombok.RequiredArgsConstructor;
import org.daylight.insurancecompany.config.StorageProperties;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import java.util.stream.Stream;

@Service
@RequiredArgsConstructor
public class FileStorageService {
    private static final byte[] MAGIC = "ENC1".getBytes(StandardCharsets.US_ASCII);
    private static final int IV_LENGTH = 12;
    private static final int TAG_BITS = 128;

    private final StorageProperties props;

    public String store(MultipartFile file) {
        if (file == null || file.isEmpty()) {
            return null;
        }
        try {
            return store(file.getBytes());
        } catch (IOException e) {
            throw new IllegalStateException("Не удалось прочитать CSV-файл: " + e.getMessage(), e);
        }
    }

    public String store(byte[] content) {
        if (content == null || content.length == 0) {
            return null;
        }
        String key = UUID.randomUUID() + ".csv";
        Path target = resolveIn(props.getDataDir(), key);
        try {
            Files.createDirectories(target.getParent());
            Files.write(target, encrypt(content));
        } catch (IOException e) {
            throw new IllegalStateException("Не удалось сохранить CSV-файл: " + e.getMessage(), e);
        }
        return key;
    }

    public byte[] read(String storageKey) {
        if (storageKey == null || storageKey.isBlank()) {
            return null;
        }
        Path source = resolveIn(props.getDataDir(), storageKey);
        try {
            return decrypt(Files.readAllBytes(source));
        } catch (IOException e) {
            throw new IllegalStateException("Не удалось прочитать файл: " + e.getMessage(), e);
        }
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

    public double getBackupShare() {
        double data = getDataDirSizeMb();
        double backup = getBackupDirSizeMb();
        double total = data + backup;
        return total > 0 ? Math.round(backup / total * 10000.0) / 10000.0 : 0.0;
    }

    public double getDataDirSizeMb() {
        return directorySizeMb(props.getDataDir());
    }

    public double getBackupDirSizeMb() {
        return directorySizeMb(props.getBackupDir());
    }

    private double directorySizeMb(String dir) {
        Path base = Paths.get(dir).toAbsolutePath().normalize();
        if (!Files.isDirectory(base)) {
            return 0.0;
        }
        try (Stream<Path> stream = Files.walk(base)) {
            long bytes = stream
                    .filter(Files::isRegularFile)
                    .mapToLong(path -> {
                        try {
                            return Files.size(path);
                        } catch (IOException e) {
                            return 0L;
                        }
                    })
                    .sum();
            return Math.round(bytes / (1024.0 * 1024.0) * 10000.0) / 10000.0;
        } catch (IOException e) {
            return 0.0;
        }
    }

    private byte[] encrypt(byte[] content) {
        try {
            byte[] iv = new byte[IV_LENGTH];
            new SecureRandom().nextBytes(iv);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, secretKey(), new GCMParameterSpec(TAG_BITS, iv));
            byte[] encrypted = cipher.doFinal(content);
            return ByteBuffer.allocate(MAGIC.length + IV_LENGTH + encrypted.length)
                    .put(MAGIC)
                    .put(iv)
                    .put(encrypted)
                    .array();
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("Не удалось зашифровать файл", e);
        }
    }

    private byte[] decrypt(byte[] content) {
        if (content == null || content.length < MAGIC.length + IV_LENGTH
                || !Arrays.equals(Arrays.copyOf(content, MAGIC.length), MAGIC)) {
            return content;
        }
        try {
            byte[] iv = Arrays.copyOfRange(content, MAGIC.length, MAGIC.length + IV_LENGTH);
            byte[] encrypted = Arrays.copyOfRange(content, MAGIC.length + IV_LENGTH, content.length);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, secretKey(), new GCMParameterSpec(TAG_BITS, iv));
            return cipher.doFinal(encrypted);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("Не удалось расшифровать файл", e);
        }
    }

    private SecretKeySpec secretKey() throws GeneralSecurityException {
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        byte[] key = digest.digest(props.getEncryptionKey().getBytes(StandardCharsets.UTF_8));
        return new SecretKeySpec(key, "AES");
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
