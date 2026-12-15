package com.autoassign.config;

import com.autoassign.service.TaskService;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
public class OverdueScheduler {

    private final TaskService service;

    public OverdueScheduler(TaskService service) {
        this.service = service;
    }

    /** Every minute: raise priority of overdue tickets, take tickets back from absent people, retry waiting tickets. */
    @Scheduled(fixedDelay = 60000, initialDelay = 30000)
    public void run() {
        service.escalateOverdue();
        service.syncAbsence();
    }
}
