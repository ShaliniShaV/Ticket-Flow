package com.autoassign.service;

import com.autoassign.algorithm.KeywordRouter;
import com.autoassign.model.*;
import com.autoassign.repository.EmployeeRepository;
import com.autoassign.repository.IntakeRecordRepository;
import com.autoassign.repository.RoutingRuleRepository;
import com.autoassign.util.XlsxIO;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.time.LocalDate;
import java.util.*;

/**
 * Tickets page (admin): create one ticket, or upload an Excel sheet with many tickets (Title, Description, Priority, File).
 * The keywords (routing rules) pick the department from the title + description, and the ticket goes straight to that
 * department's team lead and is auto assigned to a present member of that team at once (Developer / Support ...).
 * No keyword matched = the admin must choose the team (form) or a fallback team (Excel), otherwise the ticket is not created.
 */
@Service
public class TicketIntakeService {

    public static final int MAX_ROWS = 1000;
    public static final String[] HEADER = {"Title", "Description", "Priority", "File"};

    /** One created ticket (or one failed row) for the result list. */
    public static class Outcome {
        private final int row;          // Excel row number, 0 for the single form
        private final String title;
        private final Task task;        // null when nothing was created
        private final String message;
        private final boolean ok;
        private final boolean needTeam; // no keyword matched: the admin must choose a team

        public Outcome(int row, String title, Task task, String message, boolean ok) {
            this(row, title, task, message, ok, false);
        }

        public Outcome(int row, String title, Task task, String message, boolean ok, boolean needTeam) {
            this.row = row;
            this.title = title;
            this.task = task;
            this.message = message;
            this.ok = ok;
            this.needTeam = needTeam;
        }

        public boolean isNeedTeam() { return needTeam; }

        public int getRow() { return row; }
        public String getTitle() { return title; }
        public Task getTask() { return task; }
        public String getMessage() { return message; }
        public boolean isOk() { return ok; }
    }

    private final RoutingRuleRepository rules;
    private final EmployeeRepository employees;
    private final TaskService service;
    private final IntakeRecordRepository records;

    public TicketIntakeService(RoutingRuleRepository rules, EmployeeRepository employees, TaskService service,
                               IntakeRecordRepository records) {
        this.rules = rules;
        this.employees = employees;
        this.service = service;
        this.records = records;
    }

    // ------------------------------------------------------------------ teams / keywords

    private Employee leadOfDepartment(String department) {
        if (department == null) return null;
        for (Employee tl : employees.findByRole(Role.TEAM_LEAD)) {
            if (tl.getDepartment() != null && tl.getDepartment().equalsIgnoreCase(department)) return tl;
        }
        return null;
    }

    private KeywordRouter router() {
        KeywordRouter router = new KeywordRouter();
        for (RoutingRule r : rules.findAll()) router.add(r.getDepartment(), r.getKeyword());
        return router;
    }

    /** Department names that really exist (one per team lead). */
    public List<String> departments() {
        List<String> out = new ArrayList<String>();
        for (Employee tl : employees.findByRole(Role.TEAM_LEAD)) {
            String d = tl.getDepartment();
            if (d == null || d.trim().isEmpty()) continue;
            boolean have = false;
            for (String x : out) if (x.equalsIgnoreCase(d)) have = true;
            if (!have) out.add(d);
        }
        Collections.sort(out, String.CASE_INSENSITIVE_ORDER);
        return out;
    }

    // ------------------------------------------------------------------ create one ticket

    /** "high", "HIGH", "Critical" ... -> Priority. null when empty or not understood. */
    public static Priority parsePriority(String text) {
        if (text == null) return null;
        String t = text.trim().toUpperCase();
        if (t.isEmpty()) return null;
        if (t.equals("MED") || t.equals("NORMAL")) return Priority.MEDIUM;
        try {
            return Priority.valueOf(t);
        } catch (IllegalArgumentException ex) {
            return null;
        }
    }

    /**
     * Creates the ticket: department from the chosen team, else from the keywords, else the fallback team. Priority from the
     * sheet / form (or from words like urgent, outage when empty). Files attached, then the ticket goes to that team and is
     * auto assigned to a present member. No team found: nothing is created (needTeam) unless allowUnrouted, then the ticket is
     * created without a team and waits in the Ticket tracker for a "Move to" by the admin.
     */
    public Outcome createTicket(Employee admin, int row, String title, String description, Priority priority,
                                String forcedDepartment, String fallbackDepartment, boolean allowUnrouted,
                                List<TicketFile> files, String source) {
        String t = title == null ? "" : title.trim();
        if (t.isEmpty()) return new Outcome(row, "", null, "Title is empty", false);
        String desc = description == null ? "" : description.trim();

        KeywordRouter router = router();
        String dept = null;
        if (forcedDepartment != null && !forcedDepartment.trim().isEmpty()) {
            for (String d : departments()) if (d.equalsIgnoreCase(forcedDepartment.trim())) dept = d;
        } else {
            dept = router.route(t, desc);
            if (dept == null && fallbackDepartment != null && !fallbackDepartment.trim().isEmpty()) {
                for (String d : departments()) if (d.equalsIgnoreCase(fallbackDepartment.trim())) dept = d;
            }
        }
        Set<String> hit = router.matched(dept, t, desc);
        Employee lead = leadOfDepartment(dept);
        if (dept == null && !allowUnrouted) return new Outcome(row, t, null, "No keyword matched, choose a team", false, true);
        if (dept != null && lead == null) return new Outcome(row, t, null, "Team " + dept + " has no team lead", false);

        Task same = service.findOpenDuplicate(t.length() > 250 ? t.substring(0, 250) : t, desc.length() > 3900 ? desc.substring(0, 3900) : desc);
        if (same != null) {
            return new Outcome(row, t, same, "Skipped: the same ticket is already open (" + same.getTicketNo() + "), not created again", false);
        }

        Priority p = priority != null ? priority : KeywordRouter.detectPriority(t + " " + desc);
        Task task = new Task();
        task.setTitle(t.length() > 250 ? t.substring(0, 250) : t);
        task.setDescription(desc.length() > 3900 ? desc.substring(0, 3900) : desc);
        task.setPriority(p);
        task.setSkill("GENERAL");
        int days = p == Priority.CRITICAL ? 0 : p == Priority.HIGH ? 1 : p == Priority.MEDIUM ? 3 : 7;
        task.setDueDate(LocalDate.now().plusDays(days));
        task.setTeamLeadId(lead == null ? null : lead.getId());

        Task saved = service.create(task, admin, null, lead != null, null); // goes to the team and is auto assigned to a present member

        List<String> fileNotes = new ArrayList<String>();
        if (files != null) {
            for (TicketFile f : files) {
                try {
                    service.attachBytes(saved, admin.getName(), f.getName(), f.getData());
                } catch (RuntimeException ex) {
                    fileNotes.add("file " + f.getName() + " could not be saved");
                }
            }
        }

        String msg;
        if (lead == null) {
            service.log(saved.getId(), admin.getName(), "Created from " + source + ": no keyword matched, admin must move it to a team.");
            msg = saved.getTicketNo() + " - no keyword matched, use Move to in the Ticket tracker, priority " + p;
        } else {
            String why = hit.isEmpty() ? "team chosen by the admin" : "keywords: " + String.join(", ", hit);
            service.log(saved.getId(), admin.getName(), "Created from " + source + ": department " + dept + " (" + why
                    + "), sent to team lead " + lead.getName() + ".");
            String who = saved.getAssigneeId() == null ? null : service.names().get(saved.getAssigneeId());
            msg = saved.getTicketNo() + " - " + dept + " team (" + why + "), "
                    + (who != null ? "assigned to " + who : "everybody in this team is on leave, it is given automatically when one is back")
                    + ", priority " + p;
        }
        if (!fileNotes.isEmpty()) msg += ". " + String.join(", ", fileNotes);
        return new Outcome(row, t, saved, msg, true);
    }

    /** A file picked in the form, read into memory. */
    public static class TicketFile {
        private final String name;
        private final byte[] data;

        public TicketFile(String name, byte[] data) {
            this.name = name;
            this.data = data;
        }

        public String getName() { return name; }
        public byte[] getData() { return data; }
    }

    public static List<TicketFile> readFiles(List<MultipartFile> files) {
        List<TicketFile> out = new ArrayList<TicketFile>();
        if (files == null) return out;
        for (MultipartFile f : files) {
            if (f == null || f.isEmpty()) continue;
            try {
                out.add(new TicketFile(f.getOriginalFilename(), f.getBytes()));
            } catch (IOException ex) {
                // unreadable file is skipped
            }
        }
        return out;
    }

    // ------------------------------------------------------------------ Excel upload

    private static String clean(String name) {
        return name == null ? "" : name.trim().toLowerCase().replaceAll("[^a-z0-9]+", "");
    }

    private static int find(List<String> header, String... names) {
        for (int i = 0; i < header.size(); i++) {
            String h = clean(header.get(i));
            for (String n : names) if (h.equals(n)) return i;
        }
        return -1;
    }

    private static String cell(List<String> row, int col) {
        return col < 0 || col >= row.size() || row.get(col) == null ? "" : row.get(col).trim();
    }

    private static String baseName(String name) {
        if (name == null) return "";
        return name.substring(Math.max(name.lastIndexOf('/'), name.lastIndexOf('\\')) + 1).trim();
    }

    /**
     * Reads the sheet (header row: Title, Description, Priority, File) and creates one ticket per filled row.
     * The File column holds the name of a file picked in the "Files" box of the upload form (several names: separate with a comma).
     */
    public List<Outcome> importExcel(Employee admin, byte[] xlsx, List<TicketFile> attachments, String fallbackDepartment) {
        List<Outcome> out = new ArrayList<Outcome>();
        List<List<String>> rows;
        try {
            rows = XlsxIO.read(xlsx);
        } catch (IllegalArgumentException ex) {
            out.add(new Outcome(0, "", null, ex.getMessage(), false));
            return out;
        }
        int headerAt = -1;
        for (int i = 0; i < rows.size(); i++) { // header = first row that has a Title column
            if (find(rows.get(i), "title", "ticketname", "subject") >= 0) { headerAt = i; break; }
        }
        if (headerAt < 0) {
            out.add(new Outcome(0, "", null, "Header row not found. The first row must have the columns: Title, Description, Priority, File "
                    + "(download the template)", false));
            return out;
        }
        List<String> header = rows.get(headerAt);
        int cTitle = find(header, "title", "ticketname", "subject");
        int cDesc = find(header, "description", "details", "desc");
        int cPri = find(header, "priority");
        int cFile = find(header, "file", "files", "filename", "attachment");

        Map<String, TicketFile> byName = new HashMap<String, TicketFile>();
        if (attachments != null) {
            for (TicketFile f : attachments) byName.put(baseName(f.getName()).toLowerCase(), f);
        }

        int count = 0;
        for (int i = headerAt + 1; i < rows.size(); i++) {
            List<String> r = rows.get(i);
            int excelRow = i + 1;
            String title = cell(r, cTitle), desc = cell(r, cDesc), pri = cell(r, cPri), file = cell(r, cFile);
            if (title.isEmpty() && desc.isEmpty() && pri.isEmpty() && file.isEmpty()) continue; // blank row
            if (++count > MAX_ROWS) {
                out.add(new Outcome(excelRow, "", null, "Stopped: only " + MAX_ROWS + " rows are read in one upload", false));
                break;
            }
            if (title.isEmpty()) {
                out.add(new Outcome(excelRow, "", null, "Skipped: Title is empty", false));
                continue;
            }
            Priority p = parsePriority(pri);
            String priNote = "";
            if (!pri.isEmpty() && p == null) priNote = " (priority \"" + pri + "\" not understood, taken from the words instead)";

            List<TicketFile> files = new ArrayList<TicketFile>();
            List<String> missing = new ArrayList<String>();
            if (!file.isEmpty()) {
                for (String name : file.split("[,;\\n]")) {
                    String n = baseName(name);
                    if (n.isEmpty()) continue;
                    TicketFile f = byName.get(n.toLowerCase());
                    if (f == null) missing.add(n);
                    else files.add(f);
                }
            }
            try {
                Outcome o = createTicket(admin, excelRow, title, desc, p, null, fallbackDepartment, true, files, "Excel upload (row " + excelRow + ")");
                if (!o.isOk()) { out.add(new Outcome(excelRow, title, o.getTask(), o.getMessage() + (o.isNeedTeam() ? " (pick a team in \"If no keyword matches a row, send it to\")" : ""), false)); continue; }
                String msg = o.getMessage() + priNote;
                if (!missing.isEmpty()) msg += ". File not picked in the upload form: " + String.join(", ", missing);
                out.add(new Outcome(o.getRow(), o.getTitle(), o.getTask(), msg, true));
            } catch (RuntimeException ex) {
                out.add(new Outcome(excelRow, title, null, "Could not create: " + ex.getMessage(), false));
            }
        }
        if (count == 0) out.add(new Outcome(0, "", null, "The sheet has no ticket rows below the header", false));
        return out;
    }

    /** The template the admin downloads: header + two example rows. */
    public byte[] template() {
        List<List<String>> rows = new ArrayList<List<String>>();
        rows.add(Arrays.asList("Office wifi not working", "The 3rd floor wifi keeps dropping, please check the router.", "HIGH", "wifi-photo.png"));
        rows.add(Arrays.asList("Login page gives error 500", "Customers see an error after clicking login. Looks like an api bug.", "CRITICAL", ""));
        return XlsxIO.write("Tickets", Arrays.asList(HEADER), rows, new int[]{34, 60, 12, 28}, 2);
    }

    // ------------------------------------------------------------------ ticket tracker (history)

    /** One line of the tracker page: the saved record + the live state of its ticket. */
    public static class TrackerRow {
        private final IntakeRecord record;
        private final Task task;
        private final String teamName;      // "Hedy (Development)" or null
        private final String assigneeName;  // null when nobody has it yet

        public TrackerRow(IntakeRecord record, Task task, String teamName, String assigneeName) {
            this.record = record;
            this.task = task;
            this.teamName = teamName;
            this.assigneeName = assigneeName;
        }

        public IntakeRecord getRecord() { return record; }
        public Task getTask() { return task; }
        public String getTeamName() { return teamName; }
        public String getAssigneeName() { return assigneeName; }
        /** Created without a team (no keyword matched): shows the Move to box. */
        public boolean isNeedsMove() { return record.isCreated() && task != null && task.getTeamLeadId() == null; }
    }

    /** Save the outcomes of one create / upload as history. */
    public void saveRecords(String source, List<Outcome> outcomes) {
        for (Outcome o : outcomes) {
            IntakeRecord r = new IntakeRecord();
            r.setCreatedAt(java.time.LocalDateTime.now());
            r.setSource(source.length() > 250 ? source.substring(0, 250) : source);
            r.setRowNo(o.getRow());
            String t = o.getTitle() == null ? "" : o.getTitle();
            r.setTitle(t.length() > 250 ? t.substring(0, 250) : t);
            String m = o.getMessage() == null ? "" : o.getMessage();
            r.setMessage(m.length() > 990 ? m.substring(0, 990) : m);
            r.setCreated(o.isOk());
            r.setTaskId(o.getTask() == null ? null : o.getTask().getId());
            records.save(r);
        }
    }

    /** Newest first, last 500 lines. */
    public List<TrackerRow> tracker() {
        List<IntakeRecord> list = new ArrayList<IntakeRecord>(records.findAll());
        Collections.sort(list, new Comparator<IntakeRecord>() {
            @Override
            public int compare(IntakeRecord a, IntakeRecord b) {
                return b.getId().compareTo(a.getId());
            }
        });
        if (list.size() > 500) list = list.subList(0, 500);
        Map<Long, String> names = service.names();
        Map<Long, Employee> byId = new HashMap<Long, Employee>();
        for (Employee e : employees.findAll()) byId.put(e.getId(), e);
        List<TrackerRow> out = new ArrayList<TrackerRow>();
        for (IntakeRecord r : list) {
            Task t = service.findOrNull(r.getTaskId());
            String team = null;
            if (t != null && t.getTeamLeadId() != null) {
                Employee tl = byId.get(t.getTeamLeadId());
                team = tl == null ? null : tl.getName() + (tl.getDepartment() == null ? "" : " (" + tl.getDepartment() + ")");
            }
            out.add(new TrackerRow(r, t, team, t == null || t.getAssigneeId() == null ? null : names.get(t.getAssigneeId())));
        }
        return out;
    }

    /** How many created tickets still wait for a team (the badge of the tracker tab). */
    public int needMoveCount() {
        int n = 0;
        for (TrackerRow r : tracker()) if (r.isNeedsMove()) n++;
        return n;
    }

    /** Admin: Move to <team lead>. The ticket goes to that team and a present member takes it at once. */
    public String move(Employee admin, Long taskId, Long teamLeadId) {
        String r = service.route(admin, taskId, teamLeadId);
        Task t = service.findOrNull(taskId);
        if (t == null || t.getTeamLeadId() == null) return r;
        Employee tl = employees.findById(t.getTeamLeadId()).orElse(null);
        String who = t.getAssigneeId() == null ? null : service.names().get(t.getAssigneeId());
        return t.getTicketNo() + " moved to " + (tl == null ? "the team" : tl.getName())
                + (who != null ? ", assigned to " + who : ", it is given automatically when a team member is present");
    }

    // ------------------------------------------------------------------ keywords

    public List<RoutingRule> allRules() {
        List<RoutingRule> list = new ArrayList<RoutingRule>(rules.findAll());
        Collections.sort(list, new Comparator<RoutingRule>() {
            @Override
            public int compare(RoutingRule a, RoutingRule b) {
                int d = a.getDepartment().compareToIgnoreCase(b.getDepartment());
                return d != 0 ? d : a.getKeyword().compareToIgnoreCase(b.getKeyword());
            }
        });
        return list;
    }

    public int addRules(String department, String keywords) {
        String dept = department == null ? "" : department.trim();
        if (dept.isEmpty() || keywords == null) return 0;
        List<RoutingRule> existing = new ArrayList<RoutingRule>(rules.findAll());
        int n = 0;
        for (String k : keywords.split("[,\\n]")) {
            String kw = k.trim().toLowerCase();
            if (kw.isEmpty()) continue;
            boolean exists = false;
            for (RoutingRule r : existing) {
                if (r.getKeyword().equalsIgnoreCase(kw) && r.getDepartment().equalsIgnoreCase(dept)) exists = true;
            }
            if (exists) continue;
            RoutingRule r = new RoutingRule();
            r.setDepartment(dept);
            r.setKeyword(kw);
            rules.save(r);
            existing.add(r);
            n++;
        }
        return n;
    }

    public void deleteRule(Long id) {
        rules.deleteById(id);
    }
}
