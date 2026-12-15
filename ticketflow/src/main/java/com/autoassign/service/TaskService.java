package com.autoassign.service;

import com.autoassign.algorithm.DueDateHeap;
import com.autoassign.algorithm.EmployeeBalancer;
import com.autoassign.algorithm.TaskHeap;
import com.autoassign.model.*;
import com.autoassign.repository.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.*;

/**
 * Core logic. DSA used here:
 *  TaskHeap (min-heap)        - most urgent unassigned task first
 *  EmployeeBalancer           - HashMap + min-heap per skill, least load first, round robin on tie
 *  HashMap / HashSet          - load per employee, absent employees, id -> name
 *  Deque (waiting queue)      - tasks nobody can take right now
 *  Stack (Deque)              - undo of assignments
 *  DueDateHeap (min-heap)     - overdue detection by peeking the top
 */
@Service
public class TaskService {

    private final TaskRepository tasks;
    private final EmployeeRepository employees;
    private final AttendanceRepository attendance;
    private final ActivityRepository activities;
    private final AttachmentRepository attachments;
    private final PunchRepository punches;

    private final Deque<Long> undoStack = new ArrayDeque<>();

    @Value("${app.upload-dir:uploads}")
    private String uploadDir;

    public TaskService(TaskRepository tasks, EmployeeRepository employees, AttendanceRepository attendance,
                       ActivityRepository activities, AttachmentRepository attachments, PunchRepository punches) {
        this.tasks = tasks;
        this.employees = employees;
        this.attendance = attendance;
        this.activities = activities;
        this.attachments = attachments;
        this.punches = punches;
    }

    // ------------------------------------------------------------------ scope / permissions

    public List<Employee> teamLeads(Employee me) {
        if (me.getRole() == Role.ADMIN) return employees.findByRole(Role.TEAM_LEAD);
        List<Employee> l = new ArrayList<>();
        if (me.getRole() == Role.TEAM_LEAD) l.add(me);
        return l;
    }

    /** Employees this manager is responsible for (admin: everybody, team lead: own team). */
    public List<Employee> members(Employee me) {
        List<Employee> out = new ArrayList<>();
        if (me.getRole() == Role.ADMIN) {
            out.addAll(employees.findByRole(Role.EMPLOYEE));
        } else if (me.getRole() == Role.TEAM_LEAD) {
            for (Employee e : employees.findByTeamLeadId(me.getId())) {
                if (e.getRole() == Role.EMPLOYEE) out.add(e);
            }
        }
        sortByName(out);
        return out;
    }

    /** Other members of the same team as this employee. */
    public List<Employee> teammates(Employee me) {
        List<Employee> out = new ArrayList<>();
        if (me.getTeamLeadId() != null) {
            for (Employee e : employees.findByTeamLeadId(me.getTeamLeadId())) {
                if (e.getRole() == Role.EMPLOYEE && !e.getId().equals(me.getId())) out.add(e);
            }
        }
        sortByName(out);
        return out;
    }

    private void sortByName(List<Employee> list) {
        Collections.sort(list, new Comparator<Employee>() {
            @Override
            public int compare(Employee a, Employee b) {
                return a.getName().compareToIgnoreCase(b.getName());
            }
        });
    }

    public boolean canManage(Employee me, Task t) {
        if (me.getRole() == Role.ADMIN) return true;
        return me.getRole() == Role.TEAM_LEAD && me.getId().equals(t.getTeamLeadId());
    }

    public boolean canUpdate(Employee me, Task t) {
        return canManage(me, t) || me.getId().equals(t.getAssigneeId());
    }

    /** Can this user CHANGE the ticket? Managers: always. Employee: only own ticket and only while it is To Do / Open / In Progress. */
    public boolean canEdit(Employee me, Task t) {
        if (me.getRole() == Role.ADMIN) return false; // admin is read-only for status / due date / start date
        if (canManage(me, t)) return true;
        return me.getId().equals(t.getAssigneeId()) && t.getStatus() != null && t.getStatus().isEmployeeAllowed();
    }

    public static List<TaskStatus> employeeStatuses() {
        List<TaskStatus> l = new ArrayList<>();
        for (TaskStatus s : TaskStatus.values()) {
            if (s.isEmployeeAllowed()) l.add(s);
        }
        return l;
    }

    /** All tickets (open and closed) a manager can see, for the status board. */
    public List<Task> scopeTasks(Employee me, Long teamFilter) {
        List<Task> out = new ArrayList<>();
        for (Task t : tasks.findAll()) {
            if (inScope(me, teamFilter, t)) out.add(t);
        }
        return sortByUrgency(out);
    }

    private static String norm(String s) {
        return s == null ? "" : s.trim().toLowerCase().replaceAll("\\s+", " ");
    }

    /** An open (not Complete / Duplicate / Not Required) ticket with the same title and description, or null. */
    public Task findOpenDuplicate(String title, String description) {
        String t = norm(title), d = norm(description);
        for (Task x : tasks.findAll()) {
            if (x.getStatus() == null || x.getStatus().isClosed()) continue;
            if (norm(x.getTitle()).equals(t) && norm(x.getDescription()).equals(d)) return x;
        }
        return null;
    }

    /** The ticket, or null when it was deleted. */
    public Task findOrNull(Long id) {
        return id == null ? null : tasks.findById(id).orElse(null);
    }

    public Task get(Long id) {
        return tasks.findById(id).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Ticket not found"));
    }

    private ResponseStatusException forbidden() {
        return new ResponseStatusException(HttpStatus.FORBIDDEN, "You are not allowed to do this");
    }

    // ------------------------------------------------------------------ lookups

    public Map<Long, String> names() {
        Map<Long, String> m = new HashMap<>();
        for (Employee e : employees.findAll()) m.put(e.getId(), e.getName());
        return m;
    }

    /** Employees a manager marked LEAVE on that date. */
    public Set<Long> markedAway(LocalDate date) {
        Set<Long> s = new HashSet<>();
        for (Attendance a : attendance.findByDate(date)) {
            if (a.getStatus() != AttendanceStatus.PRESENT) s.add(a.getEmployeeId());
        }
        return s;
    }

    /** Employees who punched in and then punched out on that date. */
    private Set<Long> punchedOut(LocalDate date) {
        Set<Long> s = new HashSet<>();
        for (Punch p : punches.findByDate(date)) {
            if (p.getPunchIn() != null && p.getPunchOut() != null) s.add(p.getEmployeeId());
        }
        return s;
    }

    /**
     * NOT present on that date. Present = punched in, or marked PRESENT by a manager (punch in did not work).
     * Marked LEAVE always wins. Everybody else (no punch in) is not present.
     */
    public Set<Long> unavailable(LocalDate date) {
        Set<Long> in = new HashSet<>();
        for (Punch p : punches.findByDate(date)) {
            if (p.getPunchIn() != null) in.add(p.getEmployeeId());
        }
        Set<Long> leave = new HashSet<>();
        for (Attendance a : attendance.findByDate(date)) {
            if (a.getStatus() == AttendanceStatus.PRESENT) in.add(a.getEmployeeId());
            else leave.add(a.getEmployeeId());
        }
        Set<Long> away = new HashSet<>();
        for (Employee e : employees.findByRole(Role.EMPLOYEE)) {
            if (!in.contains(e.getId())) away.add(e.getId());
        }
        away.addAll(leave);
        return away;
    }

    /** Who must not get NEW tickets: not present, or already punched out for the day. */
    public Set<Long> cannotTakeWork(LocalDate date) {
        Set<Long> s = unavailable(date);
        s.addAll(punchedOut(date));
        return s;
    }

    /** employeeId -> number of open (not closed) tickets. */
    public Map<Long, Integer> loads() {
        Map<Long, Integer> m = new HashMap<>();
        for (Task t : tasks.findAll()) {
            if (t.getAssigneeId() != null && t.getStatus() != null && !t.getStatus().isClosed()) {
                m.merge(t.getAssigneeId(), 1, Integer::sum);
            }
        }
        return m;
    }

    /** Sort tasks most-urgent-first by draining the heap. */
    public List<Task> sortByUrgency(List<Task> list) {
        TaskHeap heap = new TaskHeap();
        for (Task t : list) heap.add(t);
        List<Task> out = new ArrayList<>();
        while (!heap.isEmpty()) out.add(heap.poll());
        return out;
    }

    public List<BoardColumn> board(Employee me, Long teamFilter) {
        List<Task> all = tasks.findAll();
        Set<Long> away = unavailable(LocalDate.now());
        Map<Long, Integer> load = loads();
        List<BoardColumn> cols = new ArrayList<>();

        BoardColumn unassigned = new BoardColumn(null, true, 0);
        List<Task> pool = new ArrayList<>();
        for (Task t : all) {
            if (inScope(me, teamFilter, t) && t.getAssigneeId() == null && !t.getStatus().isClosed()) pool.add(t);
        }
        unassigned.getTasks().addAll(sortByUrgency(pool));
        cols.add(unassigned);

        for (Employee e : members(me)) {
            if (teamFilter != null && !teamFilter.equals(e.getTeamLeadId())) continue;
            Integer l = load.get(e.getId());
            BoardColumn c = new BoardColumn(e, !away.contains(e.getId()), l == null ? 0 : l);
            List<Task> mine = new ArrayList<>();
            for (Task t : all) {
                if (e.getId().equals(t.getAssigneeId()) && !t.getStatus().isClosed()) mine.add(t);
            }
            c.getTasks().addAll(sortByUrgency(mine));
            cols.add(c);
        }
        return cols;
    }

    private boolean inScope(Employee me, Long teamFilter, Task t) {
        if (me.getRole() == Role.ADMIN) return teamFilter == null || teamFilter.equals(t.getTeamLeadId());
        return me.getRole() == Role.TEAM_LEAD && me.getId().equals(t.getTeamLeadId());
    }

    public List<Task> myTasks(Employee me) {
        return sortByUrgency(tasks.findByAssigneeId(me.getId()));
    }

    /** status -> tasks, every status present (so empty columns still show), in enum order. */
    public Map<TaskStatus, List<Task>> groupByStatus(List<Task> list) {
        Map<TaskStatus, List<Task>> m = new LinkedHashMap<>();
        for (TaskStatus s : TaskStatus.values()) m.put(s, new ArrayList<>());
        for (Task t : list) m.get(t.getStatus()).add(t);
        return m;
    }

    // ------------------------------------------------------------------ dashboard views

    private TaskRow toRow(Task t) {
        TaskRow r = new TaskRow(t);
        for (Activity a : activities.findByTaskIdOrderByCreatedAtDesc(t.getId())) {
            if ("System".equals(a.getActorName())) continue;
            if (r.getLastAt() == null) {
                r.setLastActor(a.getActorName());
                r.setLastMessage(a.getMessage());
                r.setLastAt(a.getCreatedAt());
            }
            if (r.getUpdates().size() < 10) r.getUpdates().add(a);
        }
        return r;
    }

    /** Every member in scope with all his tickets, status, dates and latest update. */
    public List<MemberView> teamView(Employee me, Long teamFilter) {
        Set<Long> away = unavailable(LocalDate.now());
        Map<Long, Punch> pm = punchMap(LocalDate.now());
        List<Task> all = tasks.findAll();
        List<MemberView> out = new ArrayList<>();
        for (Employee e : members(me)) {
            if (teamFilter != null && !teamFilter.equals(e.getTeamLeadId())) continue;
            MemberView v = new MemberView(e, !away.contains(e.getId()));
            fill(v, pm.get(e.getId()));
            List<Task> mine = new ArrayList<>();
            for (Task t : all) {
                if (e.getId().equals(t.getAssigneeId())) mine.add(t);
            }
            int open = 0;
            for (Task t : sortByUrgency(mine)) {
                v.getRows().add(toRow(t));
                if (!t.getStatus().isClosed()) open++;
            }
            v.setOpen(open);
            out.add(v);
        }
        return out;
    }

    private Map<Long, Punch> punchMap(LocalDate date) {
        Map<Long, Punch> m = new HashMap<>();
        for (Punch p : punches.findByDate(date)) m.put(p.getEmployeeId(), p);
        return m;
    }

    private void fill(MemberView v, Punch p) {
        if (p != null) {
            v.setPunchIn(p.getPunchIn());
            v.setPunchOut(p.getPunchOut());
        }
    }

    private List<MemberView> viewsOf(List<Employee> list, LocalDate date) {
        Set<Long> away = unavailable(date);
        Map<Long, Punch> pm = punchMap(date);
        Map<Long, Attendance> marks = new HashMap<>();
        for (Attendance a : attendance.findByDate(date)) {
            marks.put(a.getEmployeeId(), a);
        }
        List<MemberView> out = new ArrayList<>();
        for (Employee e : list) {
            MemberView v = new MemberView(e, !away.contains(e.getId()));
            fill(v, pm.get(e.getId()));
            Attendance m = marks.get(e.getId());
            if (m != null) v.setMark(m.getStatus().name());
            out.add(v);
        }
        return out;
    }

    /** Members with punch in / out time and present flag for a date (attendance page). */
    public List<MemberView> attendanceView(Employee me, LocalDate date) {
        return viewsOf(members(me), date);
    }

    /** Other members of the employee's team with today's punch info (employee page). */
    public List<MemberView> teammateViews(Employee target) {
        return viewsOf(teammates(target), LocalDate.now());
    }

    /** My tickets with the list of updates (status notes) under each. */
    public List<TaskRow> myRows(Employee target) {
        List<TaskRow> out = new ArrayList<>();
        for (Task t : myTasks(target)) out.add(toRow(t));
        return out;
    }

    // ------------------------------------------------------------------ punch in / out

    public Punch todayPunch(Long employeeId) {
        return punches.findByEmployeeIdAndDate(employeeId, LocalDate.now()).orElse(null);
    }

    public String punchIn(Employee me) {
        Punch p = todayPunch(me.getId());
        if (p == null) {
            p = new Punch();
            p.setEmployeeId(me.getId());
            p.setDate(LocalDate.now());
        }
        if (p.getPunchIn() == null) p.setPunchIn(LocalDateTime.now());
        p.setPunchOut(null);
        punches.save(p);
        if (me.getTeamLeadId() != null) retryWaiting(me.getTeamLeadId()); // tickets that were waiting for a present member go to him / his team now
        return "Punched in, you are present today";
    }

    public String punchOut(Employee me) {
        Punch p = todayPunch(me.getId());
        if (p == null || p.getPunchIn() == null) return "Punch in first";
        p.setPunchOut(LocalDateTime.now());
        punches.save(p);
        return "Punched out";
    }

    // ------------------------------------------------------------------ tickets page: routing

    /** Open tickets that no team has yet (no keyword matched their title / description). */
    public List<Task> unroutedTasks() {
        List<Task> out = new ArrayList<>();
        for (Task t : tasks.findAll()) {
            if (t.getTeamLeadId() == null && t.getStatus() != null && !t.getStatus().isClosed()) out.add(t);
        }
        return sortByUrgency(out);
    }

    /** Admin sends an unrouted ticket to a team. */
    public String route(Employee me, Long taskId, Long teamLeadId) {
        return route(me, taskId, teamLeadId, true);
    }

    /** assignNow=false: the ticket only goes to the team lead's Unassigned list, Auto Assign gives it to a member later. */
    public String route(Employee me, Long taskId, Long teamLeadId, boolean assignNow) {
        if (me.getRole() != Role.ADMIN) throw forbidden();
        Task t = get(taskId);
        Employee tl = teamLeadId == null ? null : employees.findById(teamLeadId).orElse(null);
        if (tl == null || tl.getRole() != Role.TEAM_LEAD) return "Choose a team";
        t.setTeamLeadId(tl.getId());
        t.setAssigneeId(null);
        t.setAssignedAt(null);
        if (assignNow) t.setAutoPending(true);
        tasks.save(t);
        log(taskId, me.getName(), "Routed to " + tl.getName() + " team (" + tl.getDepartment() + ")");
        if (assignNow) autoAssign(tl.getId()); // a present member of that team takes it now
        return "Ticket routed to " + tl.getName() + " team";
    }

    /** Close a ticket from outside the board. */
    public void closeTicket(Long taskId, String actor, String note) {
        Task t = get(taskId);
        if (t.getStatus() != null && t.getStatus().isClosed()) return;
        t.setStatus(TaskStatus.COMPLETE);
        tasks.save(t);
        log(taskId, actor, note);
    }

    /** Re-open a ticket that was closed from outside the board. */
    public void reopenTicket(Long taskId, String actor, String note) {
        Task t = get(taskId);
        if (t.getStatus() == null || !t.getStatus().isClosed()) return;
        t.setStatus(TaskStatus.TO_DO);
        t.setAssigneeId(null);
        t.setAssignedAt(null);
        tasks.save(t);
        log(taskId, actor, note);
    }

    public void attachBytes(Task t, String uploader, String originalName, byte[] data) {
        String original = (originalName == null || originalName.isEmpty()) ? "file" : originalName;
        original = original.substring(Math.max(original.lastIndexOf('/'), original.lastIndexOf('\\')) + 1);
        String stored = UUID.randomUUID() + "_" + original.replaceAll("[^a-zA-Z0-9._-]", "_");
        Path dir = Paths.get(uploadDir, String.valueOf(t.getId()));
        try {
            Files.createDirectories(dir);
            Files.write(dir.resolve(stored), data);
        } catch (IOException ex) {
            throw new IllegalStateException("Could not save file " + original, ex);
        }
        Attachment a = new Attachment();
        a.setTaskId(t.getId());
        a.setFileName(original);
        a.setStoredName(stored);
        a.setSize(data.length);
        a.setUploadedBy(uploader);
        a.setUploadedAt(LocalDateTime.now());
        attachments.save(a);
        log(t.getId(), uploader, "File attached: " + original);
    }

    public List<TaskRow> unassignedRows(Employee me, Long teamFilter) {
        List<TaskRow> out = new ArrayList<>();
        for (Task t : scopeTasks(me, teamFilter)) {
            if (t.getAssigneeId() == null && !t.getStatus().isClosed()) out.add(toRow(t));
        }
        return out;
    }

    public Map<TaskStatus, Integer> statusCounts(Employee me, Long teamFilter) {
        Map<TaskStatus, Integer> m = new LinkedHashMap<>();
        for (TaskStatus s : TaskStatus.values()) m.put(s, 0);
        for (Task t : scopeTasks(me, teamFilter)) m.put(t.getStatus(), m.get(t.getStatus()) + 1);
        return m;
    }

    // ------------------------------------------------------------------ create / assign

    public Task create(Task t, Employee creator, Long chosenAssignee, boolean autoAssignNow, List<MultipartFile> files) {
        t.setCreatedAt(LocalDateTime.now());
        t.setStatus(TaskStatus.TO_DO);
        t.setCreatedById(creator.getId());
        t.setStartDate(LocalDate.now()); // start date is always automatic (creation day)
        t.setAutoPending(autoAssignNow || chosenAssignee != null); // true = keeps trying until a present member is free
        if (creator.getRole() == Role.TEAM_LEAD) t.setTeamLeadId(creator.getId());
        Task saved = tasks.save(t);
        saved.setTicketNo(String.format("TKT-%04d", saved.getId()));
        saved = tasks.save(saved);
        log(saved.getId(), creator.getName(), "Ticket " + saved.getTicketNo() + " created (" + saved.getPriority() + ")");
        saveFiles(saved, creator.getName(), files);

        boolean needAuto = autoAssignNow;
        if (chosenAssignee != null) {
            if (!cannotTakeWork(LocalDate.now()).contains(chosenAssignee)) {
                assign(saved, chosenAssignee, "manual by " + creator.getName());
                needAuto = false;
            } else {
                log(saved.getId(), "System", "Selected employee is not present (no punch in / absent), system will pick another member");
                needAuto = true;
            }
        }
        if (needAuto) autoAssign(saved.getTeamLeadId());
        return get(saved.getId());
    }

    private void assign(Task t, Long employeeId, String reason) {
        Employee e = employees.findById(employeeId).orElse(null);
        t.setAssigneeId(employeeId);
        t.setAssignedAt(LocalDateTime.now());
        tasks.save(t);
        synchronized (undoStack) {
            undoStack.push(t.getId());
        }
        log(t.getId(), "System", "Assigned to " + (e == null ? String.valueOf(employeeId) : e.getName()) + " (" + reason + ")");
    }

    private void unassign(Task t, String actor, String reason) {
        t.setAssigneeId(null);
        t.setAssignedAt(null);
        if (!"System".equals(actor)) t.setAutoPending(false); // a manager put it back on purpose: no automatic retry
        tasks.save(t);
        log(t.getId(), actor, reason);
    }

    /**
     * Auto assign all waiting (unassigned) tickets of one team, or of every team when teamLeadId is null.
     * Present members are preferred; when nobody is present, a member who is not on leave still gets it (never left in Unassigned). Capacity is only a preference: when everybody is full, the least loaded present member still gets the ticket.
     */
    public synchronized int autoAssign(Long teamLeadId) {
        return autoAssign(teamLeadId, false);
    }

    /**
     * Give every waiting (Unassigned) ticket to a present member, however many there are. Used by the scheduler, punch in,
     * attendance and when a manager opens the board. Tickets a manager put back to Unassigned by hand are left alone.
     */
    public int retryWaiting(Long teamLeadId) {
        return autoAssign(teamLeadId, true);
    }

    private synchronized int autoAssign(Long teamLeadId, boolean onlyAutoPending) {
        Set<Long> away = cannotTakeWork(LocalDate.now());
        Set<Long> onLeave = markedAway(LocalDate.now()); // only people marked Leave are skipped in the fallback
        Map<Long, Integer> load = loads();
        List<Task> all = tasks.findAll();

        List<Employee> leads = new ArrayList<>();
        if (teamLeadId == null) {
            leads.addAll(employees.findByRole(Role.TEAM_LEAD));
        } else {
            Employee tl = employees.findById(teamLeadId).orElse(null);
            if (tl != null) leads.add(tl);
        }

        int count = 0;
        for (Employee tl : leads) {
            EmployeeBalancer balancer = new EmployeeBalancer();      // present members: always preferred
            EmployeeBalancer fallback = new EmployeeBalancer();      // everybody not on leave (also not punched in yet)
            for (Employee m : employees.findByTeamLeadId(tl.getId())) {
                if (m.getRole() != Role.EMPLOYEE) continue;
                int cap = m.getMaxCapacity() > 0 ? m.getMaxCapacity() : 5;
                Integer l = load.get(m.getId());
                if (!onLeave.contains(m.getId())) {
                    fallback.add(new EmployeeBalancer.Slot(m.getId(), m.getName(), m.getSkill(), l == null ? 0 : l, cap));
                }
                if (away.contains(m.getId())) continue;
                balancer.add(new EmployeeBalancer.Slot(m.getId(), m.getName(), m.getSkill(), l == null ? 0 : l, cap));
            }

            TaskHeap heap = new TaskHeap();
            for (Task t : all) {
                if (t.getAssigneeId() == null && tl.getId().equals(t.getTeamLeadId())
                        && t.getStatus() != null && !t.getStatus().isClosed()
                        && (!onlyAutoPending || !Boolean.FALSE.equals(t.getAutoPending()))) {
                    heap.add(t);
                }
            }

            Deque<Task> waiting = new ArrayDeque<>();
            while (!heap.isEmpty()) {
                Task t = heap.poll();
                EmployeeBalancer.Slot slot = balancer.pick(t.getSkill());
                boolean fromFallback = false;
                if (slot == null) { // nobody present: still give it to a team member who is not on leave
                    slot = fallback.pick(t.getSkill());
                    fromFallback = true;
                }
                if (slot == null) {
                    waiting.add(t); // everybody of the team is on leave (or the team has no members)
                    continue;
                }
                assign(t, slot.getEmployeeId(),
                        (fromFallback ? "auto (not punched in yet): skill " : "auto: skill ") + t.getSkill() + ", load " + slot.getLoad() + "/" + slot.getCapacity());
                if (fromFallback) fallback.recordAssignment(slot);
                else balancer.recordAssignment(slot);
                count++;
            }
        }
        return count;
    }

    public String undoLast(Employee me) {
        List<Long> skipped = new ArrayList<>();
        String result = "Nothing to undo";
        while (true) {
            Long id;
            synchronized (undoStack) {
                if (undoStack.isEmpty()) break;
                id = undoStack.pop();
            }
            Task t = tasks.findById(id).orElse(null);
            if (t == null || t.getAssigneeId() == null || !t.getStatus().isNotStarted()) continue;
            if (!canManage(me, t)) {
                skipped.add(id);
                continue;
            }
            unassign(t, me.getName(), "Assignment undone");
            result = "Undone: " + t.getTicketNo() + " is back in Unassigned";
            break;
        }
        synchronized (undoStack) {
            for (int i = skipped.size() - 1; i >= 0; i--) undoStack.push(skipped.get(i));
        }
        return result;
    }

    public String reassign(Employee me, Long taskId, Long employeeId) {
        Task t = get(taskId);
        if (!canManage(me, t)) throw forbidden();
        if (employeeId == null) {
            unassign(t, me.getName(), "Moved back to Unassigned");
            return "Ticket moved to Unassigned";
        }
        if (cannotTakeWork(LocalDate.now()).contains(employeeId)) {
            return "That employee is not present today (no punch in, or absent), please choose another one";
        }
        assign(t, employeeId, "manual by " + me.getName());
        return "Ticket assigned";
    }

    // ------------------------------------------------------------------ update

    public void update(Employee me, Long taskId, TaskStatus status, LocalDate due, String note) {
        Task t = get(taskId);
        if (!canEdit(me, t)) throw forbidden();
        if (!canManage(me, t) && status != null && !status.isEmployeeAllowed()) throw forbidden();
        StringBuilder sb = new StringBuilder();
        if (status != null && status != t.getStatus()) {
            sb.append("Status: ").append(t.getStatus().getLabel()).append(" -> ").append(status.getLabel()).append(". ");
            t.setStatus(status);
        }
        if (due != null && !due.equals(t.getDueDate())) {
            sb.append("Due date: ").append(t.getDueDate() == null ? "none" : t.getDueDate().toString())
              .append(" -> ").append(due).append(". ");
            t.setDueDate(due);
        }
        if (note != null && !note.trim().isEmpty()) sb.append("Note: ").append(note.trim());
        if (sb.length() == 0) return;
        tasks.save(t);
        log(t.getId(), me.getName(), sb.toString().trim());
    }

    // ------------------------------------------------------------------ attendance

    public String markAttendance(Employee me, Long employeeId, LocalDate date, AttendanceStatus status, String note) {
        Employee e = employees.findById(employeeId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Employee not found"));
        boolean allowed = me.getRole() == Role.ADMIN
                || (me.getRole() == Role.TEAM_LEAD && me.getId().equals(e.getTeamLeadId()));
        if (!allowed) throw forbidden();

        Attendance a = attendance.findByEmployeeIdAndDate(employeeId, date).orElse(new Attendance());
        a.setEmployeeId(employeeId);
        a.setDate(date);
        a.setStatus(status);
        a.setNote(note);
        attendance.save(a);

        String msg = e.getName() + " marked " + status + " for " + date;
        if (date.equals(LocalDate.now())) {
            if (status != AttendanceStatus.PRESENT) {
                int moved = releaseTasks(e);
                if (moved > 0) msg += ". " + moved + " not-started ticket(s) taken back to Unassigned";
            } else if (e.getTeamLeadId() != null) {
                retryWaiting(e.getTeamLeadId());
            }
        }
        return msg;
    }

    /** Take back not-started tickets from an employee on leave and give them to others. */
    private int releaseTasks(Employee e) {
        int n = 0;
        for (Task t : tasks.findByAssigneeId(e.getId())) {
            if (t.getStatus() != null && t.getStatus().isNotStarted()) {
                unassign(t, "System", e.getName() + " is on leave today, ticket taken back for re-assignment");
                n++;
            }
        }
        return n;
    }

    /** Called by the scheduler: nobody absent should keep not-started tickets, and waiting tickets get retried. */
    public void syncAbsence() {
        for (Long id : markedAway(LocalDate.now())) {
            Employee e = employees.findById(id).orElse(null);
            if (e != null) releaseTasks(e);
        }
        retryWaiting(null);
    }

    /** Called by the scheduler: overdue tickets get one priority boost. Uses a due-date min-heap. */
    public int escalateOverdue() {
        DueDateHeap heap = new DueDateHeap();
        for (Task t : tasks.findAll()) {
            if (t.getStatus() != null && !t.getStatus().isClosed()) heap.add(t);
        }
        LocalDate today = LocalDate.now();
        int n = 0;
        while (heap.topIsOverdue(today)) {
            Task t = heap.poll();
            if (t.isEscalated()) continue;
            t.setEscalated(true);
            t.setPriority(t.getPriority().higher());
            tasks.save(t);
            log(t.getId(), "System", "Ticket is overdue, priority raised to " + t.getPriority());
            n++;
        }
        return n;
    }

    // ------------------------------------------------------------------ files / log

    public List<Attachment> attachmentsOf(Long taskId) {
        return attachments.findByTaskId(taskId);
    }

    public List<Activity> activityOf(Long taskId) {
        return activities.findByTaskIdOrderByCreatedAtDesc(taskId);
    }

    public Attachment attachment(Long id) {
        return attachments.findById(id).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "File not found"));
    }

    public Path filePath(Attachment a) {
        return Paths.get(uploadDir, String.valueOf(a.getTaskId()), a.getStoredName());
    }

    public void addFiles(Employee me, Long taskId, List<MultipartFile> files) {
        Task t = get(taskId);
        if (!(canManage(me, t) || canEdit(me, t))) throw forbidden();
        saveFiles(t, me.getName(), files);
    }

    private void saveFiles(Task t, String uploader, List<MultipartFile> files) {
        if (files == null) return;
        Path dir = Paths.get(uploadDir, String.valueOf(t.getId()));
        for (MultipartFile f : files) {
            if (f == null || f.isEmpty()) continue;
            String original = f.getOriginalFilename() == null ? "file" : f.getOriginalFilename();
            original = original.substring(Math.max(original.lastIndexOf('/'), original.lastIndexOf('\\')) + 1);
            String stored = UUID.randomUUID() + "_" + original.replaceAll("[^a-zA-Z0-9._-]", "_");
            try (InputStream in = f.getInputStream()) {
                Files.createDirectories(dir);
                Files.copy(in, dir.resolve(stored));
            } catch (IOException ex) {
                throw new IllegalStateException("Could not save file " + original, ex);
            }
            Attachment a = new Attachment();
            a.setTaskId(t.getId());
            a.setFileName(original);
            a.setStoredName(stored);
            a.setSize(f.getSize());
            a.setUploadedBy(uploader);
            a.setUploadedAt(LocalDateTime.now());
            attachments.save(a);
            log(t.getId(), uploader, "File attached: " + original);
        }
    }

    public void log(Long taskId, String actor, String message) {
        Activity a = new Activity();
        a.setTaskId(taskId);
        a.setActorName(actor);
        a.setMessage(message);
        a.setCreatedAt(LocalDateTime.now());
        activities.save(a);
    }
}
