package com.autoassign.repository;

import com.autoassign.model.IntakeRecord;
import org.springframework.data.jpa.repository.JpaRepository;

public interface IntakeRecordRepository extends JpaRepository<IntakeRecord, Long> {
}
