package com.autoassign.config;

import com.autoassign.model.Employee;
import com.autoassign.model.Role;
import com.autoassign.model.RoutingRule;
import com.autoassign.repository.EmployeeRepository;
import com.autoassign.repository.RoutingRuleRepository;
import com.autoassign.service.AuthService;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.CommandLineRunner;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * Start-up setup. No user names, e-mails, passwords or demo tickets are written in the code.
 * Employees live only in the database table "employee" (see sql/add-employee.sql).
 * The very first admin (only when the employee table is empty) is read from the environment variables
 * APP_ADMIN_EMAIL and APP_ADMIN_PASSWORD, so no password is ever stored in the source or in GitHub.
 */
@Component
public class DataSeeder implements CommandLineRunner {

    private final EmployeeRepository employees;
    private final RoutingRuleRepository rules;
    private final JdbcTemplate jdbc;
    private final String adminEmail;
    private final String adminPassword;

    public DataSeeder(EmployeeRepository employees, RoutingRuleRepository rules, JdbcTemplate jdbc,
                      @Value("${app.admin.email:}") String adminEmail,
                      @Value("${app.admin.password:}") String adminPassword) {
        this.employees = employees;
        this.rules = rules;
        this.jdbc = jdbc;
        this.adminEmail = adminEmail;
        this.adminPassword = adminPassword;
    }

    private void rule(String department, String... keywords) {
        for (String k : keywords) {
            RoutingRule r = new RoutingRule();
            r.setDepartment(department);
            r.setKeyword(k);
            rules.save(r);
        }
    }

    /** Default routing keywords, only when the table is empty. Change them later on the Tickets > Keywords tab. */
    private void seedKeywords() {
        if (rules.count() == 0) {
            rule("Development", "api", "bug", "error", "exception", "login", "deploy", "release", "database",
                    "query", "report", "frontend", "backend", "code", "feature", "regression", "500");
            rule("Support", "vpn", "wifi", "network", "printer", "password", "reset", "access",
                    "laptop", "install", "customer", "internet", "router");
        }
    }

    /** "Absent" was removed (Present and Leave only). Old rows become Leave. */
    private void migrateAbsent() {
        try {
            jdbc.update("update attendance set status = 'LEAVE' where status = 'ABSENT'");
        } catch (Exception ex) {
            // table does not exist yet (first run): nothing to migrate
        }
    }

    /** First admin from the environment, only when nobody exists yet. */
    private void firstAdmin() {
        if (employees.count() > 0) return;
        if (adminEmail.trim().isEmpty() || adminPassword.isEmpty()) {
            System.out.println("[TicketFlow] No employees yet. Set APP_ADMIN_EMAIL and APP_ADMIN_PASSWORD and restart "
                    + "to create the first admin, or insert one with sql/add-employee.sql.");
            return;
        }
        Employee e = new Employee();
        e.setName("Admin");
        e.setEmail(adminEmail.trim().toLowerCase());
        e.setPasswordHash(AuthService.hash(adminPassword));
        e.setRole(Role.ADMIN);
        e.setDepartment("Management");
        e.setDesignation("Admin");
        e.setSkill("GENERAL");
        e.setMaxCapacity(5);
        employees.save(e);
        System.out.println("[TicketFlow] First admin created: " + e.getEmail());
    }

    @Override
    public void run(String... args) {
        migrateAbsent();
        firstAdmin();
        seedKeywords();
    }
}