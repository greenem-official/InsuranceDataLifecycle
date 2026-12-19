package org.daylight.insurancecompany.service;

import org.daylight.insurancecompany.config.StorageProperties;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.mock.web.MockMultipartFile;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class FileStorageServiceTest {
    @TempDir
    Path tempDir;

    @Test
    void storesBacksUpAndRestoresFile() throws Exception {
        StorageProperties props = new StorageProperties();
        props.setDataDir(tempDir.resolve("files").toString());
        props.setBackupDir(tempDir.resolve("backups").toString());
        FileStorageService service = new FileStorageService(props);
        byte[] csv = "id;name\n1;Иванов\n".getBytes(StandardCharsets.UTF_8);
        MockMultipartFile file = new MockMultipartFile("file", "clients.csv", "text/csv", csv);

        String key = service.store(file);

        assertThat(key).endsWith(".csv");
        Path stored = tempDir.resolve("files").resolve(key);
        assertThat(Files.exists(stored)).isTrue();
        assertThat(Files.readAllBytes(stored)).isNotEqualTo(csv);
        assertThat(service.read(key)).isEqualTo(csv);

        service.backup(key, "backup-1");
        service.delete(key);
        assertThat(Files.exists(stored)).isFalse();

        boolean restored = service.restore(key, List.of("missing", "backup-1"));

        assertThat(restored).isTrue();
        assertThat(service.read(key)).isEqualTo(csv);
    }
}
