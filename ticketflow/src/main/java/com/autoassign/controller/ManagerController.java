package com.autoassign.controller;

import com.autoassign.model.*;
import com.autoassign.service.AuthService;
import com.autoassign.service.TaskService;
import jakarta.servlet.http.HttpSession;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;
import org.springframework.web.server.ResponseStatusException;

import java.time.LocalDate;
import java.util.*;

/** Pages for ADMIN and TEAM_LEAD: dashboard, board, auto assign, attendance, employee list (read only, no adding). */
@Controller
public class ManagerController {

    private final AuthService auth;
    private final TaskService service;

    public ManagerController(AuthService auth, TaskService service) {
        this.auth = auth;
        this.service = service;
    }

    private Employee manager(HttpSession session) {
        Employee me = auth.current(session);
        if (!AuthService.isManager(me)) throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Managers only");
        return me;
    }

    /** Every waiting ticket of the team goes to a present member automatically, however many there are. */
    private void autoGiveWaiting(Employee me, Long team) {
        service.retryWaiting(me.getRole() == Role.TEAM_LEAD ? me.getId() : team);
    }

    // ---------------------------------------------------------------- board

    @GetMapping("/dashboard")
    public String dashboard(@RequestParam(name = "team", required = false) Long team, HttpSession session, Model model) {
        Employee me = manager(session);
        autoGiveWaiting(me, team);
        model.addAttribute("members", service.teamView(me, team));
        model.addAttribute("unassigned", service.unassignedRows(me, team));
        model.addAttribute("names", service.names());
        model.addAttribute("counts", service.statusCounts(me, team));
        model.addAttribute("teamLeads", service.teamLeads(me));
        model.addAttribute("team", team);
        return "dashboard";
    }

    @GetMapping("/board")
    public String board(@RequestParam(name = "team", required = false) Long team, HttpSession session, Model model) {
        Employee me = manager(session);
        autoGiveWaiting(me, team);
        model.addAttribute("columns", service.board(me, team));
        model.addAttribute("teamLeads", service.teamLeads(me));
        model.addAttribute("team", team);
        model.addAttribute("names", service.names());
        return "board";
    }

    @GetMapping("/status-board")
    public String statusBoard(@RequestParam(name = "team", required = false) Long team, HttpSession session, Model model) {
        Employee me = manager(session);
        model.addAttribute("groups", service.groupByStatus(service.scopeTasks(me, team)));
        model.addAttribute("teamLeads", service.teamLeads(me));
        model.addAttribute("team", team);
        model.addAttribute("names", service.names());
        return "status-board";
    }

    @PostMapping("/assign/auto")
    public String autoAssign(@RequestParam(name = "team", required = false) Long team, HttpSession session, RedirectAttributes ra) {
        Employee me = manager(session);
        Long scope = me.getRole() == Role.TEAM_LEAD ? me.getId() : team;
        int n = service.autoAssign(scope);
        ra.addFlashAttribute("msg", n + " ticket(s) auto-assigned");
        return "redirect:/board" + (team == null ? "" : "?team=" + team);
    }

    @PostMapping("/assign/undo")
    public String undo(@RequestParam(name = "team", required = false) Long team, HttpSession session, RedirectAttributes ra) {
        Employee me = manager(session);
        ra.addFlashAttribute("msg", service.undoLast(me));
        return "redirect:/board" + (team == null ? "" : "?team=" + team);
    }

    // ---------------------------------------------------------------- attendance

    @GetMapping("/attendance")
    public String attendance(@RequestParam(name = "date", required = false) String date, HttpSession session, Model model) {
        Employee me = manager(session);
        LocalDate d = (date == null || date.isEmpty()) ? LocalDate.now() : LocalDate.parse(date);
        model.addAttribute("date", d);
        model.addAttribute("members", service.attendanceView(me, d));
        return "attendance";
    }

    @PostMapping("/attendance")
    public String markAttendance(@RequestParam("employeeId") Long employeeId, @RequestParam("date") String date,
                                 @RequestParam("status") AttendanceStatus status, @RequestParam(name = "note", required = false) String note,
                                 HttpSession session, RedirectAttributes ra) {
        Employee me = manager(session);
        ra.addFlashAttribute("msg", service.markAttendance(me, employeeId, LocalDate.parse(date), status, note));
        return "redirect:/attendance?date=" + date;
    }

    // ---------------------------------------------------------------- employees

    @GetMapping("/employees")
    public String employeePage(HttpSession session, Model model) {
        Employee me = manager(session);
        model.addAttribute("members", service.teamView(me, null));
        model.addAttribute("leads", service.teamLeads(me));
        model.addAttribute("names", service.names());
        return "employees";
    }
}
