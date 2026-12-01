package com.rafaga.backend.integration.billing;

import static org.assertj.core.api.Assertions.assertThat;

import com.rafaga.backend.BackendApplication;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.Statement;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.modulith.core.ApplicationModules;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * Task 9.4: Verifies that V26__create_billing_module.sql runs cleanly in a completely
 * isolated PostgreSQL database without a {@code tenants} table (real microservice
 * extraction proof) and validates Spring Modulith boundaries for billing & payments.
 */
@Testcontainers
class BillingMicroserviceIsolationTest {

    @Container
    final PostgreSQLContainer isolatedBillingDb = new PostgreSQLContainer("postgres:16-alpine")
            .waitingFor(Wait.forListeningPort());

    @Test
    void v26MigrationRunsInIsolatedDatabaseWithoutTenantsTable() throws Exception {
        String v26Sql = new ClassPathResource("db/migration/V26__create_billing_module.sql")
                .getContentAsString(StandardCharsets.UTF_8);

        try (Connection conn = DriverManager.getConnection(
                isolatedBillingDb.getJdbcUrl(),
                isolatedBillingDb.getUsername(),
                isolatedBillingDb.getPassword());
             Statement stmt = conn.createStatement()) {
            stmt.execute(v26Sql);

            // Confirm no tenants table exists in this isolated DB
            try (ResultSet rs = stmt.executeQuery("SELECT to_regclass('public.tenants')")) {
                rs.next();
                assertThat(rs.getString(1)).isNull();
            }

            // Confirm billing_settings singleton seeded with defaults
            try (ResultSet rs = stmt.executeQuery(
                    "SELECT default_payment_provider, default_dev_first_percent, default_dev_second_percent "
                            + "FROM billing_settings WHERE id = 1")) {
                assertThat(rs.next()).isTrue();
                assertThat(rs.getString(1)).isEqualTo("WOMPI");
                assertThat(rs.getInt(2)).isEqualTo(25);
                assertThat(rs.getInt(3)).isEqualTo(75);
            }

            // Confirm we can insert a billing_profile without any tenants table (zero external FKs)
            stmt.execute("""
                    INSERT INTO billing_profiles (
                        id, tenant_id, tenant_name_snapshot, plan_id_snapshot, billing_email,
                        development_total_cop, development_first_cop, development_second_cop,
                        monthly_amount_cop, subscription_status, created_by, updated_by
                    ) VALUES (
                        gen_random_uuid(), 'standalone-tenant', 'Standalone Shop', 'starter', 'pagos@shop.co',
                        499000, 124750, 374250, 119900, 'INACTIVE', 'admin@rafaga.app', 'admin@rafaga.app'
                    )
                    """);
            try (ResultSet rs = stmt.executeQuery("SELECT COUNT(*) FROM billing_profiles")) {
                rs.next();
                assertThat(rs.getInt(1)).isEqualTo(1);
            }
        }
    }

    @Test
    void billingAndPaymentsModulesHaveCleanModulithBoundaries() {
        ApplicationModules modules = ApplicationModules.of(BackendApplication.class);
        assertThat(modules.getModuleByName("billing")).isPresent();
        assertThat(modules.getModuleByName("payments")).isPresent();
        modules.getModuleByName("billing").orElseThrow().verifyDependencies(modules);
        modules.getModuleByName("payments").orElseThrow().verifyDependencies(modules);
    }
}
