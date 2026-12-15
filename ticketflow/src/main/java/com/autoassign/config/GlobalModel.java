package com.autoassign.config;

import com.autoassign.model.Employee;
import com.autoassign.model.Punch;
import com.autoassign.model.TaskStatus;
import com.autoassign.service.AuthService;
import com.autoassign.service.TaskService;
import jakarta.servlet.http.HttpSession;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.bind.annotation.ModelAttribute;

import java.time.LocalDate;

/** Values available in every Thymeleaf page. */
@ControllerAdvice
public class GlobalModel {

    private final AuthService auth;
    private final TaskService service;

    public GlobalModel(AuthService auth, TaskService service) {
        this.auth = auth;
        this.service = service;
    }

    /** Today's punch of the logged in user, shown in the top bar of every page. */
    @ModelAttribute("punch")
    public Punch punch(HttpSession session) {
        Employee me = auth.current(session);
        return me == null ? null : service.todayPunch(me.getId());
    }

    @ModelAttribute("me")
    public Employee me(HttpSession session) {
        return auth.current(session);
    }

    @ModelAttribute("today")
    public LocalDate today() {
        return LocalDate.now();
    }

    @ModelAttribute("allStatuses")
    public TaskStatus[] statuses() {
        return TaskStatus.values();
    }
}
