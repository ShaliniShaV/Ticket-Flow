package com.autoassign.controller;

import com.autoassign.model.*;
import com.autoassign.repository.EmployeeRepository;
import com.autoassign.service.AuthService;
import com.autoassign.service.TaskService;
import jakarta.servlet.http.HttpSession;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

@Controller
public class TaskController {

    private final AuthService auth;
    private final TaskService service;
    private final EmployeeRepository employees;

    public TaskController(AuthService auth, TaskService service, EmployeeRepository employees) {
        this.auth = auth;
        this.service = service;
        this.employees = employees;
    }

    private Employee manager(HttpSession session) {
        Employee me = auth.current(session);
        if (!AuthService.isManager(me)) throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Managers only");
        return me;
    }

    private static LocalDate parseDate(String s) {
        return (s == null || s.trim().isEmpty()) ? null : LocalDate.parse(s);
    }

    // ---------------------------------------------------------------- create (manual)

    @GetMapping("/tasks/new")
    public String newForm(HttpSession session, Model model) {
        Employee me = manager(session);
        model.addAttribute("members", service.members(me));
        model.addAttribute("teamLeads", service.teamLeads(me));
        model.addAttribute("away", service.unavailable(LocalDate.now()));
        model.addAttribute("priorities", Priority.values());
        return "task-new";
    }

    @PostMapping("/tasks")
    public String create(@RequestParam("title") String title, @RequestParam(name = "description", required = false) String description,
                         @RequestParam("priority") Priority priority, @RequestParam(name = "skill", required = false) String skill,
                         @RequestParam(name = "teamLeadId", required = false) Long teamLeadId,
                         @RequestParam(name = "assigneeId", required = false) Long assigneeId,
                         @RequestParam(name = "dueDate", required = false) String dueDate,
                         @RequestParam(name = "autoAssign", defaultValue = "false") boolean autoAssign,
                         @RequestParam(name = "files", required = false) List<MultipartFile> files,
                         HttpSession session, RedirectAttributes ra) {
        Employee me = manager(session);
        Task t = new Task();
        t.setTitle(title.trim());
        t.setDescription(description);
        t.setPriority(priority);
        t.setSkill(skill == null || skill.trim().isEmpty() ? "GENERAL" : skill.trim().toUpperCase());
        t.setDueDate(parseDate(dueDate));
        t.setTeamLeadId(teamLeadId);

        // work out the team: from the chosen employee, or from the form (admin) or the team lead himself
        if (assigneeId != null) {
            Employee chosen = employees.findById(assigneeId).orElse(null);
            if (chosen != null) t.setTeamLeadId(chosen.getTeamLeadId());
        }
        if (me.getRole() == Role.TEAM_LEAD) t.setTeamLeadId(me.getId());
        if (t.getTeamLeadId() == null) {
            ra.addFlashAttribute("msg", "Please choose a team (or an employee) for the ticket");
            return "redirect:/tasks/new";
        }

        // a team lead's new ticket is always auto assigned to a present member of his team (unless he picked a member)
        boolean autoNow = autoAssign || me.getRole() == Role.TEAM_LEAD;
        Task saved = service.create(t, me, assigneeId, autoNow, files);
        String note = "Ticket " + saved.getTicketNo() + " created";
        if (assigneeId != null && !assigneeId.equals(saved.getAssigneeId())) {
            note += ". Chosen employee was absent/unavailable, so it was given to another member";
        }
        ra.addFlashAttribute("msg", note);
        return "redirect:/tasks/" + saved.getId();
    }

    // ---------------------------------------------------------------- details

    @GetMapping("/tasks/{id}")
    public String detail(@PathVariable("id") Long id, HttpSession session, Model model) {
        Employee me = auth.current(session);
        Task t = service.get(id);
        if (!service.canUpdate(me, t)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "This ticket is not yours");
        }
        model.addAttribute("task", t);
        model.addAttribute("files", service.attachmentsOf(id));
        model.addAttribute("activity", service.activityOf(id));
        model.addAttribute("names", service.names());
        model.addAttribute("canManage", service.canManage(me, t));
        model.addAttribute("locked", !service.canEdit(me, t));
        model.addAttribute("canUpload", service.canManage(me, t) || service.canEdit(me, t));
        model.addAttribute("statusOptions", service.canManage(me, t)
                ? java.util.Arrays.asList(TaskStatus.values()) : TaskService.employeeStatuses());
        Set<Long> away = service.unavailable(LocalDate.now());
        List<Employee> candidates = new ArrayList<>();
        if (t.getTeamLeadId() != null) {
            for (Employee e : employees.findByTeamLeadId(t.getTeamLeadId())) {
                if (e.getRole() == Role.EMPLOYEE) candidates.add(e);
            }
        }
        model.addAttribute("candidates", candidates);
        model.addAttribute("teamLeads", service.teamLeads(me));
        model.addAttribute("away", away);
        return "task-detail";
    }

    @PostMapping("/tasks/{id}/update")
    public String update(@PathVariable("id") Long id, @RequestParam(name = "status", required = false) TaskStatus status,
                         @RequestParam(name = "dueDate", required = false) String dueDate, @RequestParam(name = "note", required = false) String note,
                         @RequestParam(name = "back", defaultValue = "detail") String back,
                         HttpSession session, RedirectAttributes ra) {
        Employee me = auth.current(session);
        service.update(me, id, status, parseDate(dueDate), note);
        ra.addFlashAttribute("msg", "Updated");
        return (back.startsWith("/my") || back.startsWith("/dashboard")) ? "redirect:" + back : "redirect:/tasks/" + id;
    }

    /** Called by drag & drop on the status board. */
    @PostMapping("/tasks/{id}/status")
    @ResponseBody
    public ResponseEntity<String> dragStatus(@PathVariable("id") Long id, @RequestParam("status") TaskStatus status, HttpSession session) {
        Employee me = auth.current(session);
        service.update(me, id, status, null, null);
        return ResponseEntity.ok("ok");
    }

    @PostMapping("/tasks/{id}/assign")
    public String assign(@PathVariable("id") Long id, @RequestParam(name = "assigneeId", required = false) Long assigneeId,
                         HttpSession session, RedirectAttributes ra) {
        Employee me = manager(session);
        ra.addFlashAttribute("msg", service.reassign(me, id, assigneeId));
        return "redirect:/tasks/" + id;
    }

    /** Admin sends a ticket that no keyword could route to a team. */
    @PostMapping("/tasks/{id}/route")
    public String route(@PathVariable("id") Long id, @RequestParam(name = "teamLeadId", required = false) Long teamLeadId,
                        HttpSession session, RedirectAttributes ra) {
        Employee me = manager(session);
        ra.addFlashAttribute("msg", service.route(me, id, teamLeadId));
        return "redirect:/tasks/" + id;
    }

    @PostMapping("/tasks/{id}/files")
    public String upload(@PathVariable("id") Long id, @RequestParam("files") List<MultipartFile> files,
                         HttpSession session, RedirectAttributes ra) {
        Employee me = auth.current(session);
        service.addFiles(me, id, files);
        ra.addFlashAttribute("msg", "File(s) uploaded");
        return "redirect:/tasks/" + id;
    }

    @GetMapping("/files/{id}")
    public ResponseEntity<Resource> download(@PathVariable("id") Long id, HttpSession session) {
        Employee me = auth.current(session);
        Attachment a = service.attachment(id);
        Task t = service.get(a.getTaskId());
        if (!service.canUpdate(me, t)) throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Not allowed");
        Resource r = new FileSystemResource(service.filePath(a));
        if (!r.exists()) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "File missing on disk");
        return ResponseEntity.ok()
                .contentType(MediaType.APPLICATION_OCTET_STREAM)
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"" + a.getFileName().replace("\"", "") + "\"")
                .body(r);
    }
}
