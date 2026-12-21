package com.bancoelcapital.postgres;

import static org.assertj.core.api.Assertions.assertThat;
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

/** V14 identity link/role schema on real PostgreSQL: clean migrate and uniqueness enforcement. */
class IdentityLinkPostgresMigrationTest extends AbstractPostgresTest {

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
    String schema = "idlink_" + tag + "_" + UUID.randomUUID().toString().replace("-", "");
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

  private void insertLink(Connection connection, String issuer, String subject, String customerId)
      throws Exception {
    try (var statement =
        connection.prepareStatement(
            "insert into identity_links (id, issuer, subject, customer_id) values (?,?,?,?)")) {
      statement.setObject(1, UUID.randomUUID());
      statement.setString(2, issuer);
      statement.setString(3, subject);
      statement.setString(4, customerId);
      statement.executeUpdate();
    }
  }

  private void insertRole(Connection connection, String issuer, String subject, String role)
      throws Exception {
    try (var statement =
        connection.prepareStatement(
            "insert into identity_roles (id, issuer, subject, role) values (?,?,?,?)")) {
      statement.setObject(1, UUID.randomUUID());
      statement.setString(2, issuer);
      statement.setString(3, subject);
      statement.setString(4, role);
      statement.executeUpdate();
    }
  }

  @Test
  void cleanSchemaMigratesAndEnforcesLinkUniqueness() throws Exception {
    String schema = schemaName("clean");
    migrate(schema);
    try (Connection connection = connect(schema)) {
      insertLink(connection, "https://issuer.invalid", "sub-1", "customer-001");
      assertThatThrownBy(
              () -> insertLink(connection, "https://issuer.invalid", "sub-1", "customer-002"))
          .isInstanceOf(SQLException.class)
          .satisfies(error -> assertThat(((SQLException) error).getSQLState()).isEqualTo("23505"));
      assertThatThrownBy(
              () -> insertLink(connection, "https://issuer.invalid", "sub-2", "customer-001"))
          .isInstanceOf(SQLException.class)
          .satisfies(error -> assertThat(((SQLException) error).getSQLState()).isEqualTo("23505"));
      insertRole(connection, "https://issuer.invalid", "emp-1", "BANK_EMPLOYEE");
      assertThatThrownBy(
              () -> insertRole(connection, "https://issuer.invalid", "emp-1", "BANK_EMPLOYEE"))
          .isInstanceOf(SQLException.class)
          .satisfies(error -> assertThat(((SQLException) error).getSQLState()).isEqualTo("23505"));
    }
  }
}
