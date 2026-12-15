package com.autoassign.service;

import com.autoassign.model.Employee;
import com.autoassign.model.Role;
import com.autoassign.repository.EmployeeRepository;
import jakarta.servlet.http.HttpSession;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;

@Service
public class AuthService {

    public static final String SESSION_KEY = "uid";

    private final EmployeeRepository employees;

    public AuthService(EmployeeRepository employees) {
        this.employees = employees;
    }

    public static String hash(String raw) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] d = md.digest(("autoassign::" + raw).getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder();
            for (byte b : d) sb.append(String.format("%02x", b));
            return sb.toString();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    public Employee login(String email, String password) {
        if (email == null || password == null) return null;
        Employee e = employees.findByEmail(email.trim().toLowerCase()).orElse(null);
        if (e == null || !e.getPasswordHash().equals(hash(password))) return null;
        return e;
    }

    public Employee current(HttpSession session) {
        Object id = session.getAttribute(SESSION_KEY);
        if (id == null) return null;
        return employees.findById((Long) id).orElse(null);
    }

    public static boolean isManager(Employee e) {
        return e != null && (e.getRole() == Role.ADMIN || e.getRole() == Role.TEAM_LEAD);
    }
}
