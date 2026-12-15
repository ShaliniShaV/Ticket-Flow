package com.autoassign.repository;

import com.autoassign.model.Punch;
import org.springframework.data.jpa.repository.JpaRepository;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

public interface PunchRepository extends JpaRepository<Punch, Long> {
    List<Punch> findByDate(LocalDate date);
    Optional<Punch> findByEmployeeIdAndDate(Long employeeId, LocalDate date);
}
