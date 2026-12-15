package com.autoassign.controller;

import com.autoassign.model.*;
import com.autoassign.service.AuthService;
import com.autoassign.service.TaskService;
import com.autoassign.service.TicketIntakeService;
import com.autoassign.service.TicketIntakeService.Outcome;
import com.autoassign.service.TicketIntakeService.TicketFile;
import jakarta.servlet.http.HttpSession;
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

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/** Admin only: the Tickets page. Create a ticket, upload an Excel sheet of tickets, manage the routing keywords. */
@Controller
public class TicketIntakeController {

    private final AuthService auth;
    private final TaskService service;
    private final TicketIntakeService intake;

    public TicketIntakeController(AuthService auth, TaskService service, TicketIntakeService intake) {
        this.auth = auth;
        this.service = service;
        this.intake = intake;
    }

    private Employee admin(HttpSession session) {
        Employee me = auth.current(session);
        if (me == null || me.getRole() != Role.ADMIN) throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Admin only");
        return me;
    }

    private static String back(String tab) {
        return "redirect:/tickets" + (tab == null || tab.isEmpty() ? "" : "?tab=" + URLEncoder.encode(tab, StandardCharsets.UTF_8));
    }

    @GetMapping("/tickets")
    public String page(@RequestParam(name = "tab", defaultValue = "CREATE") String tab, HttpSession session, Model model) {
        admin(session);
        model.addAttribute("tab", tab);
        List<TicketIntakeService.TrackerRow> tracker = "TRACKER".equals(tab) ? intake.tracker() : new ArrayList<TicketIntakeService.TrackerRow>();
        int needMove = 0;
        for (TicketIntakeService.TrackerRow r : "TRACKER".equals(tab) ? tracker : intake.tracker()) if (r.isNeedsMove()) needMove++;
        model.addAttribute("tracker", tracker);
        model.addAttribute("needMove", needMove);
        model.addAttribute("leads", service.teamLeads(auth.current(session)));
        model.addAttribute("departments", intake.departments());
        model.addAttribute("priorities", Priority.values());
        model.addAttribute("rules", intake.allRules());
        return "tickets";
    }

    @PostMapping("/tickets/create")
    public String create(@RequestParam("title") String title,
                         @RequestParam(name = "description", required = false) String description,
                         @RequestParam(name = "priority", required = false) String priority,
                         @RequestParam(name = "department", required = false) String department,
                         @RequestParam(name = "files", required = false) List<MultipartFile> files,
                         HttpSession session, RedirectAttributes ra) {
        Employee me = admin(session);
        List<Outcome> res = new ArrayList<Outcome>();
        Outcome o = intake.createTicket(me, 0, title, description, TicketIntakeService.parsePriority(priority), department, null, false,
                TicketIntakeService.readFiles(files), "the Tickets page");
        if (o.isNeedTeam()) { // nothing created: keep what was typed and ask for the team
            ra.addFlashAttribute("needTeam", true);
            ra.addFlashAttribute("formTitle", title);
            ra.addFlashAttribute("formDescription", description);
            ra.addFlashAttribute("formPriority", priority);
            ra.addFlashAttribute("msg", "No keyword matched this ticket. Choose the team below (Developer / Support ...) and press Create ticket again. Re-pick the file if you had one.");
            return back("CREATE");
        }
        res.add(o);
        intake.saveRecords("Create ticket", res); // history: see the Ticket tracker tab
        ra.addFlashAttribute("msg", o.isOk() ? "Ticket created: " + o.getMessage() : o.getMessage());
        return back("CREATE");
    }

    @PostMapping("/tickets/upload")
    public String upload(@RequestParam("excel") MultipartFile excel,
                         @RequestParam(name = "files", required = false) List<MultipartFile> files,
                         @RequestParam(name = "fallbackDepartment", required = false) String fallbackDepartment,
                         HttpSession session, RedirectAttributes ra) {
        Employee me = admin(session);
        if (excel == null || excel.isEmpty()) {
            ra.addFlashAttribute("msg", "Choose an Excel (.xlsx) file first");
            return back("UPLOAD");
        }
        String name = excel.getOriginalFilename() == null ? "" : excel.getOriginalFilename().toLowerCase();
        if (!name.endsWith(".xlsx")) {
            ra.addFlashAttribute("msg", "Only .xlsx files are supported. In Excel: File > Save As > Excel Workbook (.xlsx)");
            return back("UPLOAD");
        }
        byte[] data;
        try {
            data = excel.getBytes();
        } catch (java.io.IOException ex) {
            ra.addFlashAttribute("msg", "The Excel file could not be read");
            return back("UPLOAD");
        }
        List<TicketFile> attachments = TicketIntakeService.readFiles(files);
        List<Outcome> res = intake.importExcel(me, data, attachments, fallbackDepartment);
        int made = 0;
        for (Outcome o : res) if (o.isOk()) made++;
        intake.saveRecords("Excel: " + excel.getOriginalFilename(), res); // history
        ra.addFlashAttribute("msg", made + " ticket(s) created from the Excel file" + (made < res.size() ? ", " + (res.size() - made) + " row(s) skipped or had a problem" : "")
                + ". Details are in the Ticket tracker.");
        return back("TRACKER");
    }

    /** Move to: a ticket without a team (no keyword matched) goes to the chosen team lead and a present member takes it. */
    @PostMapping("/tickets/move")
    public String move(@RequestParam("taskId") Long taskId, @RequestParam(name = "teamLeadId", required = false) Long teamLeadId,
                       HttpSession session, RedirectAttributes ra) {
        Employee me = admin(session);
        ra.addFlashAttribute("msg", teamLeadId == null ? "Choose a team first" : intake.move(me, taskId, teamLeadId));
        return back("TRACKER");
    }

    @GetMapping("/tickets/template")
    public ResponseEntity<byte[]> template(HttpSession session) {
        admin(session);
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"))
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"tickets-template.xlsx\"")
                .body(intake.template());
    }

    // ---------------------------------------------------------------- keywords

    @PostMapping("/tickets/rules")
    public String addRules(@RequestParam("department") String department, @RequestParam("keywords") String keywords,
                           HttpSession session, RedirectAttributes ra) {
        admin(session);
        ra.addFlashAttribute("msg", intake.addRules(department, keywords) + " keyword(s) added to " + department.trim());
        return back("KEYWORDS");
    }

    @PostMapping("/tickets/rules/{id}/delete")
    public String deleteRule(@PathVariable("id") Long id, HttpSession session, RedirectAttributes ra) {
        admin(session);
        intake.deleteRule(id);
        ra.addFlashAttribute("msg", "Keyword removed");
        return back("KEYWORDS");
    }
}
