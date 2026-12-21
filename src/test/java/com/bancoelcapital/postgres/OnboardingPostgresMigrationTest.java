package com.bancoelcapital.postgres;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.UUID;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/**
 * V15 onboarding schema on real PostgreSQL: partial unique index allows exactly one non-rejected
 * application per external identity, rejected history can be re-submitted, and state checks hold.
 */
class OnboardingPostgresMigrationTest extends AbstractPostgresTest {

  private final Set<String> createdSchemas = new LinkedHashSet<>();

  @AfterEach
  void dropCreatedSchemas() throws Exception {
    try (Connection connection = connect(null)) {
      for (String schema : createdSchemas) {
        try (var statement = connection.createStatement()) {
          statement.executeUpdate("drop schema if exists \"" + schema + "\" cascade");
        }
      }
    } finally {
      createdSchemas.clear();
    }
  }

  private String jdbcUrl() {
    return isExternalPostgresConfigured()
        ? System.getenv("BANCO_PG_JDBC_URL")
        : POSTGRES.getJdbcUrl();
  }

  private String username() {
    return isExternalPostgresConfigured() ? System.getenv("BANCO_PG_USER") : POSTGRES.getUsername();
  }

  private String password() {
    return isExternalPostgresConfigured()
        ? System.getenv("BANCO_PG_PASSWORD")
        : POSTGRES.getPassword();
  }

  private Connection connect(String schema) throws Exception {
    String url = jdbcUrl();
    if (schema != null) {
      url = url + (url.contains("?") ? "&" : "?") + "currentSchema=" + schema;
    }
    return DriverManager.getConnection(url, username(), password());
  }

  private String schemaName(String tag) {
    String schema = "onboard_" + tag + "_" + UUID.randomUUID().toString().replace("-", "");
    schema = schema.substring(0, Math.min(schema.length(), 48));
    createdSchemas.add(schema);
    return schema;
  }

  private void migrate(String schema) throws Exception {
    try (Connection connection = connect(null);
        var statement = connection.createStatement()) {
      statement.executeUpdate("create schema \"" + schema + "\"");
    }
    Flyway.configure()
        .dataSource(jdbcUrl(), username(), password())
        .schemas(schema)
        .defaultSchema(schema)
        .locations("classpath:db/migration")
        .load()
        .migrate();
  }

  private UUID insertApplication(Connection connection, String issuer, String subject, String state)
      throws Exception {
    UUID id = UUID.randomUUID();
    try (var statement =
        connection.prepareStatement(
            "insert into customer_applications (id, issuer, subject, display_name, state) values (?,?,?,?,?)")) {
      statement.setObject(1, id);
      statement.setString(2, issuer);
      statement.setString(3, subject);
      statement.setString(4, "Person");
      statement.setString(5, state);
      statement.executeUpdate();
    }
    return id;
  }

  @Test
  void partialUniquenessAllowsResubmissionAfterRejectionOnly() throws Exception {
    String schema = schemaName("partial");
    migrate(schema);
    try (Connection connection = connect(schema)) {
      UUID first = insertApplication(connection, "https://issuer.invalid", "sub-1", "SUBMITTED");
      assertThatThrownBy(
              () -> insertApplication(connection, "https://issuer.invalid", "sub-1", "SUBMITTED"))
          .isInstanceOf(SQLException.class)
          .satisfies(
              error ->
                  org.assertj.core.api.Assertions.assertThat(((SQLException) error).getSQLState())
                      .isEqualTo("23505"));

      try (var statement =
          connection.prepareStatement(
              "update customer_applications set state = 'REJECTED' where id = ?")) {
        statement.setObject(1, first);
        statement.executeUpdate();
      }
      // Resubmission after rejection succeeds; rejected history is preserved.
      insertApplication(connection, "https://issuer.invalid", "sub-1", "SUBMITTED");

      // State check rejects unknown states.
      assertThatThrownBy(
              () -> insertApplication(connection, "https://issuer.invalid", "sub-2", "BOGUS"))
          .isInstanceOf(SQLException.class)
          .satisfies(
              error ->
                  org.assertj.core.api.Assertions.assertThat(((SQLException) error).getSQLState())
                      .isEqualTo("23514"));
    }
  }
}
