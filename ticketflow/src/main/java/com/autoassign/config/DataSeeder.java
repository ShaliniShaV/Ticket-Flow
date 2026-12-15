package com.autoassign.config;

import com.autoassign.model.*;
import com.autoassign.repository.AttendanceRepository;
import com.autoassign.repository.EmployeeRepository;
import com.autoassign.repository.PunchRepository;
import com.autoassign.repository.RoutingRuleRepository;
import com.autoassign.service.AuthService;
import com.autoassign.service.TaskService;
import org.springframework.boot.CommandLineRunner;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

/** Demo data on first run (only when the employee table is empty). */
@Component
public class DataSeeder implements CommandLineRunner {

    private final EmployeeRepository employees;
    private final AttendanceRepository attendance;
    private final TaskService service;
    private final PunchRepository punches;
    private final RoutingRuleRepository rules;
    private final JdbcTemplate jdbc;

    public DataSeeder(EmployeeRepository employees, AttendanceRepository attendance, TaskService service,
                      PunchRepository punches, RoutingRuleRepository rules, JdbcTemplate jdbc) {
        this.employees = employees;
        this.attendance = attendance;
        this.service = service;
        this.punches = punches;
        this.rules = rules;
        this.jdbc = jdbc;
    }

    private void rule(String department, String... keywords) {
        for (String k : keywords) {
            RoutingRule r = new RoutingRule();
            r.setDepartment(department);
            r.setKeyword(k);
            rules.save(r);
        }
    }

    /** Demo only, once: default routing keywords per department, and today's punch in for the demo people. */
    private void seedExtras() {
        if (rules.count() == 0) {
            rule("Development", "api", "bug", "error", "exception", "login", "deploy", "release", "database",
                    "query", "report", "frontend", "backend", "code", "feature", "regression", "500");
            rule("Support", "vpn", "wifi", "network", "printer", "password", "reset", "access",
                    "laptop", "install", "customer", "internet", "router");
        }
        if (punches.count() == 0) {
            // "present" now means punched in. Everybody is punched in for the demo except Ravi (absent today).
            List<Employee> all = employees.findAll();
            for (Employee e : all) {
                if ("ravi@demo.com".equals(e.getEmail())) continue;
                Punch p = new Punch();
                p.setEmployeeId(e.getId());
                p.setDate(LocalDate.now());
                LocalDateTime nine = LocalDate.now().atTime(9, 0);
                p.setPunchIn(nine.isAfter(LocalDateTime.now()) ? LocalDateTime.now() : nine);
                punches.save(p);
            }
        }
    }

    private Employee emp(String name, String email, String pass, Role role, String dept, String desig,
                         String skill, Long lead) {
        Employee e = new Employee();
        e.setName(name);
        e.setEmail(email);
        e.setPasswordHash(AuthService.hash(pass));
        e.setRole(role);
        e.setDepartment(dept);
        e.setDesignation(desig);
        e.setSkill(skill);
        e.setTeamLeadId(lead);
        e.setMaxCapacity(5);
        return employees.save(e);
    }

    private Task task(String title, String desc, Priority p, String skill, Long lead, int dueInDays) {
        Task t = new Task();
        t.setTitle(title);
        t.setDescription(desc);
        t.setPriority(p);
        t.setSkill(skill);
        t.setTeamLeadId(lead);
        t.setDueDate(LocalDate.now().plusDays(dueInDays));
        return t;
    }

    /** "Absent" was removed (Present and Leave only). Old rows become Leave. */
    private void migrateAbsent() {
        try {
            jdbc.update("update attendance set status = 'LEAVE' where status = 'ABSENT'");
        } catch (Exception ex) {
            // table does not exist yet (first run): nothing to migrate
        }
    }

    @Override
    public void run(String... args) {
        migrateAbsent();
        if (employees.count() > 0) {
            seedExtras();
            return;
        }

        Employee admin = emp("Admin", "admin@demo.com", "admin123", Role.ADMIN, "Management", "Manager", "GENERAL", null);
        Employee hedy = emp("Hedy", "hedy@demo.com", "pass123", Role.TEAM_LEAD, "Development", "Team Lead", "BACKEND", null);
        Employee ben = emp("Benjamin", "benjamin@demo.com", "pass123", Role.TEAM_LEAD, "Support", "Team Lead", "SUPPORT", null);

        Employee priya = emp("Priya", "priya@demo.com", "pass123", Role.EMPLOYEE, "Development", "Senior Developer", "BACKEND", hedy.getId());
        Employee ravi = emp("Ravi", "ravi@demo.com", "pass123", Role.EMPLOYEE, "Development", "Developer", "FRONTEND", hedy.getId());
        emp("Angela", "angela@demo.com", "pass123", Role.EMPLOYEE, "Development", "Developer", "DATABASE", hedy.getId());
        emp("Karthik", "karthik@demo.com", "pass123", Role.EMPLOYEE, "Development", "Tester", "QA", hedy.getId());
        emp("Herman", "herman@demo.com", "pass123", Role.EMPLOYEE, "Support", "Support Engineer", "NETWORK", ben.getId());
        emp("Meena", "meena@demo.com", "pass123", Role.EMPLOYEE, "Support", "Support Engineer", "SUPPORT", ben.getId());
        emp("Arun", "arun@demo.com", "pass123", Role.EMPLOYEE, "Support", "Support Engineer", "NETWORK", ben.getId());

        // Ravi is absent today -> demo of "absent people never get tickets"
        Attendance a = new Attendance();
        a.setEmployeeId(ravi.getId());
        a.setDate(LocalDate.now());
        a.setStatus(AttendanceStatus.LEAVE);
        a.setNote("Sick leave");
        attendance.save(a);

        Long dev = hedy.getId();
        Long sup = ben.getId();
        service.create(task("Login API returns 500", "Intermittent 500 on /api/login after deploy.", Priority.CRITICAL, "BACKEND", dev, 0), admin, null, false, null);
        service.create(task("Dashboard chart not loading", "Chart blank on Safari.", Priority.HIGH, "FRONTEND", dev, 2), admin, null, false, null);
        service.create(task("Slow report query", "Monthly report takes 40s.", Priority.HIGH, "DATABASE", dev, 3), admin, null, false, null);
        service.create(task("Regression test for release 4.2", "Run full regression.", Priority.MEDIUM, "QA", dev, 5), admin, null, false, null);
        service.create(task("Add export to Excel", "Export button on the invoice list.", Priority.LOW, "BACKEND", dev, 10), admin, null, false, null);
        service.create(task("Office WiFi dropping", "3rd floor access point.", Priority.HIGH, "NETWORK", sup, 1), admin, null, false, null);
        service.create(task("VPN not connecting", "Customer cannot connect from home.", Priority.CRITICAL, "NETWORK", sup, 0), admin, null, false, null);
        service.create(task("Customer cannot reset password", "Mail not received.", Priority.MEDIUM, "SUPPORT", sup, 2), admin, null, false, null);
        service.create(task("Printer setup for new joiner", "Install drivers.", Priority.LOW, "SUPPORT", sup, 7), admin, null, false, null);
        service.create(task("Overdue sample: old invoice bug", "Past due, will be escalated.", Priority.MEDIUM, "BACKEND", dev, -2), admin, null, false, null);

        seedExtras(); // punch in + routing keywords, before auto assign so it sees who is present
        service.autoAssign(null);
    }
}
