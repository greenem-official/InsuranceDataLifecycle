package org.daylight.insurancecompany.service;

import lombok.RequiredArgsConstructor;
import org.daylight.insurancecompany.config.SourceProperties;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

@Service
@RequiredArgsConstructor
public class DatabaseSourceService {
    private final SourceProperties props;

    public record SourceTable(String name, String category, String tableType, BigDecimal sizeMb,
                              long recordCount, String checksumMd5, Instant createdAt,
                              Instant updatedAt, Instant lastAccessedAt) {
    }

    private record RawTable(String name, String tableType, String category) {
    }

    public String getUrl() {
        return props.getDb().getUrl();
    }

    public String getSchema() {
        return props.getDb().getSchema();
    }

    public List<SourceTable> listTables() {
        String schema = props.getDb().getSchema();
        if (schema == null || schema.isBlank()) {
            throw new IllegalStateException("В настройках не указана схема базы данных источника");
        }
        String sql = """
                SELECT t.table_name, t.table_type, COALESCE(obj_description(c.oid, 'pg_class'), '')
                FROM information_schema.tables t
                JOIN pg_namespace n ON n.nspname = t.table_schema
                JOIN pg_class c ON c.relname = t.table_name AND c.relnamespace = n.oid
                WHERE t.table_schema = ? AND t.table_type IN ('BASE TABLE', 'VIEW')
                ORDER BY t.table_name
                """;
        try (Connection connection = connect()) {
            List<RawTable> raw = new ArrayList<>();
            try (PreparedStatement statement = connection.prepareStatement(sql)) {
                statement.setString(1, schema);
                try (ResultSet rs = statement.executeQuery()) {
                    while (rs.next()) {
                        raw.add(new RawTable(rs.getString(1), rs.getString(2), rs.getString(3)));
                    }
                }
            }
            List<SourceTable> tables = new ArrayList<>();
            for (RawTable table : raw) {
                tables.add(readTable(connection, schema, table));
            }
            return tables;
        } catch (SQLException e) {
            throw new IllegalStateException("Не удалось прочитать метаданные из базы данных источника: " + e.getMessage(), e);
        }
    }

    private Connection connect() {
        try {
            return DriverManager.getConnection(
                    props.getDb().getUrl(), props.getDb().getUsername(), props.getDb().getPassword());
        } catch (SQLException e) {
            throw new IllegalStateException("Не удалось подключиться к базе данных источника: " + e.getMessage(), e);
        }
    }

    private SourceTable readTable(Connection connection, String schema, RawTable table) throws SQLException {
        String qualified = quote(schema) + "." + quote(table.name());
        boolean baseTable = "BASE TABLE".equalsIgnoreCase(table.tableType());

        long sizeBytes = 0L;
        if (baseTable) {
            String sizeSql = "SELECT pg_total_relation_size('" + qualified.replace("'", "''") + "')";
            try (Statement statement = connection.createStatement();
                 ResultSet rs = statement.executeQuery(sizeSql)) {
                if (rs.next()) {
                    sizeBytes = rs.getLong(1);
                }
            }
        }

        long recordCount = 0L;
        String checksum = null;
        String rowsSql = "SELECT COUNT(*), COALESCE(md5(string_agg(r, E'\\n' ORDER BY r)), md5('')) "
                + "FROM (SELECT row_to_json(t)::text AS r FROM " + qualified + " t) s";
        try (Statement statement = connection.createStatement();
             ResultSet rs = statement.executeQuery(rowsSql)) {
            if (rs.next()) {
                recordCount = rs.getLong(1);
                checksum = rs.getString(2);
            }
        }

        Instant now = Instant.now();
        Instant createdAt = now;
        if (hasColumn(connection, schema, table.name(), "created_at")) {
            Instant min = queryInstant(connection, "SELECT MIN(created_at) FROM " + qualified);
            if (min != null) {
                createdAt = min;
            }
        }

        Instant updatedAt = null;
        if (hasColumn(connection, schema, table.name(), "updated_at")) {
            updatedAt = queryInstant(connection, "SELECT MAX(updated_at) FROM " + qualified);
        }
        if (updatedAt == null && hasColumn(connection, schema, table.name(), "created_at")) {
            updatedAt = queryInstant(connection, "SELECT MAX(created_at) FROM " + qualified);
        }
        if (updatedAt == null) {
            updatedAt = createdAt;
        }

        Instant lastAccessedAt = null;
        for (String accessColumn : List.of("last_accessed_at", "accessed_at", "last_access_at")) {
            if (hasColumn(connection, schema, table.name(), accessColumn)) {
                lastAccessedAt = queryInstant(connection, "SELECT MAX(" + accessColumn + ") FROM " + qualified);
                if (lastAccessedAt != null) {
                    break;
                }
            }
        }
        if (lastAccessedAt == null) {
            lastAccessedAt = updatedAt;
        }

        BigDecimal sizeMb = BigDecimal.valueOf(sizeBytes / (1024.0 * 1024.0))
                .setScale(4, RoundingMode.HALF_UP);
        if (sizeMb.compareTo(BigDecimal.ZERO) <= 0 && recordCount > 0) {
            sizeMb = BigDecimal.valueOf(0.01);
        }

        String category = table.category() == null ? "" : table.category().trim();
        if (category.isEmpty()) {
            category = "База данных";
        }
        if (category.length() > 100) {
            category = category.substring(0, 100);
        }

        return new SourceTable(table.name(), category, table.tableType(), sizeMb, recordCount,
                checksum, createdAt, updatedAt, lastAccessedAt);
    }

    private boolean hasColumn(Connection connection, String schema, String table, String column) throws SQLException {
        String sql = "SELECT 1 FROM information_schema.columns "
                + "WHERE table_schema = ? AND table_name = ? AND column_name = ? LIMIT 1";
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setString(1, schema);
            statement.setString(2, table);
            statement.setString(3, column);
            try (ResultSet rs = statement.executeQuery()) {
                return rs.next();
            }
        }
    }

    private Instant queryInstant(Connection connection, String sql) throws SQLException {
        try (Statement statement = connection.createStatement();
             ResultSet rs = statement.executeQuery(sql)) {
            if (rs.next()) {
                Timestamp timestamp = rs.getTimestamp(1);
                if (timestamp != null) {
                    return timestamp.toInstant();
                }
            }
        }
        return null;
    }

    private String quote(String identifier) {
        return "\"" + identifier.replace("\"", "\"\"") + "\"";
    }
}
