package com.autoassign.repository;

import com.autoassign.model.Employee;
import com.autoassign.model.Role;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface EmployeeRepository extends JpaRepository<Employee, Long> {
    Optional<Employee> findByEmail(String email);
    List<Employee> findByRole(Role role);
    List<Employee> findByTeamLeadId(Long teamLeadId);
}
