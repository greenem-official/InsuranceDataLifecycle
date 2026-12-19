package org.daylight.insurancecompany.service;

import org.daylight.insurancecompany.config.StorageProperties;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;

class DirectoryImportServiceTest {
    @TempDir
    Path tempDir;

    @Test
    void readsCsvFilesFromImportDirectory() throws Exception {
        StorageProperties props = new StorageProperties();
        props.setDataDir(tempDir.resolve("files").toString());
        props.setBackupDir(tempDir.resolve("backups").toString());
        props.setImportDir(tempDir.resolve("import").toString());
        Files.createDirectories(tempDir.resolve("import"));
        Files.writeString(tempDir.resolve("import").resolve("policies.csv"),
                "id;name\n1;Иванов\n2;Петров\n", StandardCharsets.UTF_8);
        Files.writeString(tempDir.resolve("import").resolve("notes.txt"), "skip", StandardCharsets.UTF_8);

        FileStorageService fileStorageService = new FileStorageService(props);
        CsvInventoryService csvInventoryService = new CsvInventoryService();
        DirectoryImportService service = new DirectoryImportService(
                props, csvInventoryService, fileStorageService);

        var files = service.listCsvFiles();

        assertThat(files).hasSize(1);
        assertThat(files.get(0).name()).isEqualTo("policies");
        assertThat(files.get(0).inventory().getRecordCount()).isEqualTo(2);
        assertThat(files.get(0).createdAt()).isNotNull();
        assertThat(files.get(0).updatedAt()).isNotNull();
        assertThat(fileStorageService.read(files.get(0).storageKey())).isNotNull();
    }
}
