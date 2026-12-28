import org.flywaydb.core.Flyway;

// Run with the service's own Flyway and JDBC runtime dependencies.
class Migrate {
    public static void main(String[] args) {
        String url = "jdbc:postgresql://127.0.0.1:" + System.getenv("PGPORT") + "/" + args[0];
        Flyway flyway = Flyway.configure()
                .dataSource(url, "postgres", System.getenv("PGPASSWORD"))
                .schemas(args[1])
                .locations("filesystem:" + args[2])
                .failOnMissingLocations(true)
                .validateMigrationNaming(true)
                .validateOnMigrate(true)
                .cleanDisabled(true)
                .load();
        int applied = flyway.migrate().migrationsExecuted;
        flyway.validate();
        System.out.println(args[0] + ": applied=" + applied);
    }
}
