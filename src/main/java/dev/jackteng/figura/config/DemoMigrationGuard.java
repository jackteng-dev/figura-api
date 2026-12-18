package dev.jackteng.figura.config;

import org.springframework.boot.autoconfigure.flyway.FlywayMigrationStrategy;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;

@Configuration
@Profile("demo")
public class DemoMigrationGuard {
    /** Isolated demo database (the pre-rename name elpsy_shop_demo was removed from the server on 2026-11-19). */
    public static final java.util.Set<String> DEMO_DATABASES = java.util.Set.of("figura_shop_demo");

    @Bean FlywayMigrationStrategy guardedDemoMigration(MaintenanceMode maintenance) {
        return flyway -> {
            try (var connection = flyway.getConfiguration().getDataSource().getConnection()) {
                if (!DEMO_DATABASES.contains(connection.getCatalog()))
                    throw new IllegalStateException("demo migration 僅允許隔離 figura_shop_demo");
            } catch (java.sql.SQLException e) { throw new IllegalStateException("無法核對 demo DB", e); }
            // Item B: a container started read-only must not write. Schema changes are pre-applied by the server
            // (figura-schema-premigrate); if any migration is still pending, refuse to start instead of migrating.
            if (maintenance.startedReadOnly()) {
                int pending = flyway.info().pending().length;
                if (pending > 0) throw new IllegalStateException("維護唯讀模式啟動，但有 " + pending + " 個待套用 migration；拒絕在唯讀模式下寫入 schema");
                // Same checks migrate() would run (checksums, failed or missing migrations), without writing.
                var result = flyway.validateWithResult();
                if (!result.validationSuccessful) throw new IllegalStateException("維護唯讀模式啟動，但 migration 驗證失敗：" + result.getAllErrorMessages());
                return;
            }
            flyway.migrate();
        };
    }
}
