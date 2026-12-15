package com.autoassign.controller;

import com.autoassign.model.Employee;
import com.autoassign.model.Role;
import com.autoassign.model.Task;
import com.autoassign.repository.EmployeeRepository;
import com.autoassign.service.AuthService;
import com.autoassign.service.TaskService;
import jakarta.servlet.http.HttpSession;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.server.ResponseStatusException;

import java.time.LocalDate;
import java.util.List;

/**
 * The employee page: team members + ClickUp style status board + list with quick update.
 * Admin / team lead can open the page of any member with /my?employeeId=ID (admin is read only).
 */
@Controller
public class EmployeeController {

    private final AuthService auth;
    private final TaskService service;
    private final EmployeeRepository employees;

    public EmployeeController(AuthService auth, TaskService service, EmployeeRepository employees) {
        this.auth = auth;
        this.service = service;
        this.employees = employees;
    }

    @GetMapping("/my")
    public String my(@RequestParam(name = "employeeId", required = false) Long employeeId,
                     HttpSession session, Model model) {
        Employee me = auth.current(session);
        Employee target = me;
        boolean manager = AuthService.isManager(me);
        if (manager) {
            if (employeeId == null) return "redirect:/dashboard";
            target = employees.findById(employeeId).orElse(null);
            boolean ok = target != null && target.getRole() == Role.EMPLOYEE
                    && (me.getRole() == Role.ADMIN || me.getId().equals(target.getTeamLeadId()));
            if (!ok) throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Not your team member");
        }
        List<Task> mine = service.myTasks(target);
        model.addAttribute("target", target);
        model.addAttribute("manager", manager);
        model.addAttribute("readOnly", me.getRole() == Role.ADMIN);
        model.addAttribute("tasks", mine);
        model.addAttribute("groups", service.groupByStatus(mine));
        model.addAttribute("teammates", service.teammateViews(target));
        model.addAttribute("rows", service.myRows(target));
        model.addAttribute("targetPunch", service.todayPunch(target.getId()));
        model.addAttribute("away", service.unavailable(LocalDate.now()));
        model.addAttribute("load", service.loads());
        model.addAttribute("names", service.names());
        model.addAttribute("employeeStatuses", TaskService.employeeStatuses());
        return "my";
    }
}
