package dev.jackteng.figura.config;

import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.configuration.Configuration;
import org.junit.jupiter.api.Test;
import javax.sql.DataSource;
import java.sql.Connection;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class DemoMigrationGuardTest {
    private static MaintenanceMode normal() { return new MaintenanceMode(java.time.Clock.systemUTC(), false, false, 45, 240); }
    private static MaintenanceMode readOnlyStart() { return new MaintenanceMode(java.time.Clock.systemUTC(), false, true, 45, 240); }
    private static Flyway demo(int pending) throws Exception {
        var flyway=mock(Flyway.class);var config=mock(Configuration.class);var source=mock(DataSource.class);var connection=mock(Connection.class);
        when(flyway.getConfiguration()).thenReturn(config);when(config.getDataSource()).thenReturn(source);when(source.getConnection()).thenReturn(connection);when(connection.getCatalog()).thenReturn("figura_shop_demo");
        var info=mock(org.flywaydb.core.api.MigrationInfoService.class);when(flyway.info()).thenReturn(info);
        when(info.pending()).thenReturn(new org.flywaydb.core.api.MigrationInfo[pending]);
        var ok=new org.flywaydb.core.api.output.ValidateResult("t","db",null,true,0,java.util.List.of(),java.util.List.of());
        when(flyway.validateWithResult()).thenReturn(ok);
        return flyway;
    }
    /** Item B: a container started read-only never migrates; pending migrations make it refuse to start. */
    @Test void readOnlyStartWithCurrentSchemaSkipsMigrate() throws Exception {
        var flyway=demo(0);new DemoMigrationGuard().guardedDemoMigration(readOnlyStart()).migrate(flyway);verify(flyway,never()).migrate();
    }
    @Test void readOnlyStartWithInvalidSchemaRefuses() throws Exception {
        var flyway=demo(0);
        var bad=new org.flywaydb.core.api.output.ValidateResult("t","db",new org.flywaydb.core.api.ErrorDetails(org.flywaydb.core.api.ErrorCode.VALIDATE_ERROR,"checksum mismatch"),false,0,java.util.List.of(),java.util.List.of());
        when(flyway.validateWithResult()).thenReturn(bad);
        assertThrows(IllegalStateException.class,()->new DemoMigrationGuard().guardedDemoMigration(readOnlyStart()).migrate(flyway));verify(flyway,never()).migrate();
    }
    @Test void readOnlyStartWithPendingMigrationRefuses() throws Exception {
        var flyway=demo(2);
        var e=assertThrows(IllegalStateException.class,()->new DemoMigrationGuard().guardedDemoMigration(readOnlyStart()).migrate(flyway));
        assertTrue(e.getMessage().contains("2"));verify(flyway,never()).migrate();
    }
    @Test void wrongDatabaseRefusesBeforeMigration() throws Exception { check("original_shop", false); }
    @Test void exactDemoDatabaseAllowsMigration() throws Exception { check("figura_shop_demo", true); }
    @Test void preRenameDatabaseNameRefused() throws Exception { check("elpsy_shop_demo", false); }
    @Test void metadataFailureDoesNotMigrate() throws Exception {
        var flyway=mock(Flyway.class);var config=mock(Configuration.class);var source=mock(DataSource.class);
        when(flyway.getConfiguration()).thenReturn(config);when(config.getDataSource()).thenReturn(source);when(source.getConnection()).thenThrow(new java.sql.SQLException());
        assertThrows(IllegalStateException.class,()->new DemoMigrationGuard().guardedDemoMigration(normal()).migrate(flyway));verify(flyway,never()).migrate();
    }
    private void check(String catalog, boolean allowed) throws Exception {
        var flyway=mock(Flyway.class);var config=mock(Configuration.class);var source=mock(DataSource.class);var connection=mock(Connection.class);
        when(flyway.getConfiguration()).thenReturn(config);when(config.getDataSource()).thenReturn(source);when(source.getConnection()).thenReturn(connection);when(connection.getCatalog()).thenReturn(catalog);
        if(allowed){new DemoMigrationGuard().guardedDemoMigration(normal()).migrate(flyway);verify(flyway).migrate();}
        else {assertThrows(IllegalStateException.class,()->new DemoMigrationGuard().guardedDemoMigration(normal()).migrate(flyway));verify(flyway,never()).migrate();}
        verify(connection).close();
    }
}
