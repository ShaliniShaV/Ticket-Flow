# TicketFlow - automatic ticket routing and assigning

Spring Boot + DSA + Core Java + Thymeleaf + PostgreSQL, with the important logic written in plain core Java (heaps, hash maps, a keyword scorer
and an Excel reader). A ticket is created (form or Excel), the **keywords** decide the team (Development / Support), and the
system **auto assigns** it to the best team member who is present today.

---

## 1. Run it

1. PostgreSQL: `CREATE DATABASE autoassign;`
2. `src/main/resources/application.properties`: set your postgres user and password.
3. First admin (no password is written in the code). Set two environment variables before the first start:
   `APP_ADMIN_EMAIL` and `APP_ADMIN_PASSWORD` (Eclipse: Run > Run Configurations > Environment). The admin is created once,
   only when the `employee` table is empty.
4. Team leads and employees are rows of the `employee` table: `sql/add-employee.sql` (one user) and
   `sql/example-employees.sql` (10 example users, you type the password in the script, it is never stored in the repo).
5. Eclipse: Import > Existing Maven Projects, Maven > Update Project, then run `AutoAssignApplication`
   (or `mvn spring-boot:run`). Java 17+. No Lombok. Open `http://localhost:8087` (the port is `server.port`).

Tables are created automatically (`spring.jpa.hibernate.ddl-auto=update`). Uploaded ticket files go to the `uploads/` folder.

---

## 2. System design

### 2.1 Why one Spring Boot application and not microservices

TicketFlow is a **modular monolith**: one deployable, one database, layers inside one JVM.

| Question | Answer |
|---|---|
| Why not microservices? | Tickets, attendance, assignment and routing all read and write the same few tables in one step (create ticket -> check who is present -> pick a member -> write the assignment). In microservices that one step becomes network calls and a distributed transaction. Here it is a method call. |
| Team and scale | One small team, a few hundred tickets a day. A single service handles that. Microservices would add API gateways, service discovery, retries and deployment work with no benefit. |
| Consistency | Auto assign needs the current load of every member. One database gives one truth. `autoAssign` is `synchronized`, so two requests cannot give the same slot twice. |
| Can it be split later? | Yes. The code is already separated by responsibility (see 2.3). The natural cut lines are: Routing (keywords), Assignment (heaps + balancer) and Intake (Excel). They only talk through `TaskService`, so each can become its own service later. |

### 2.2 Architecture

```
 Browser (Thymeleaf pages, plain HTML forms, a little JS for drag and drop)
        |  HTTP, session cookie
        v
 +--------------------------------------------------------------+
 |  WebConfig interceptor : no session -> redirect /login       |
 |  GlobalModel           : adds "me", "punch", "today" to pages|
 +--------------------------------------------------------------+
        v
 Controllers  (HTTP only: read params, check role, call a service, redirect)
   AuthController  ManagerController  TaskController
   EmployeeController  PunchController  TicketIntakeController
        v
 Services  (all business rules)
   AuthService          login, current user, password hash
   TaskService          create, assign, board, attendance, punch, undo, overdue
   TicketIntakeService  Tickets page: create, Excel import, tracker, keywords
        v                                   v
algorithm/ (core Java, no Spring imports)   util/XlsxIO (core Java xlsx reader/writer)
   KeywordRouter  TaskHeap
   EmployeeBalancer  DueDateHeap
        v
 Repositories (Spring Data JPA)  ->  PostgreSQL
        ^
 OverdueScheduler (@Scheduled every 60 s): escalate overdue, give tickets back from people on leave, retry waiting tickets
```

### 2.3 Packages

| Package | Job |
|---|---|
| `model` | JPA entities and enums: `Task`, `Employee`, `Attendance`, `Punch`, `Activity`, `Attachment`, `RoutingRule`, `IntakeRecord`, `Priority`, `TaskStatus`, `Role`, `AttendanceStatus` |
| `repository` | One Spring Data interface per entity (`findByDate`, `findByRole`, `findByTeamLeadId` ...) |
| `algorithm` | The data-structure code. No Spring imports, only core Java and the `Task` / `Priority` model classes |
| `service` | Business rules. Controllers never touch repositories for logic |
| `controller` | Routes, role checks, redirects with flash messages |
| `config` | Login interceptor, global model values, scheduler, first-start setup (`DataSeeder`) |
| `util` | `XlsxIO`: read and write `.xlsx` with `java.util.zip` and the JDK XML parser, no Apache POI |

### 2.4 Data model

```
employee ----< employee            (team_lead_id: an employee points to his team lead)
employee ----< task                (assignee_id, team_lead_id, created_by_id)
task ---------< activity           (history of every change: who, when, what)
task ---------< attachment         (file name, stored name, size, uploader)
employee ----< punch               (one row per person per day: punch_in, punch_out)
employee ----< attendance          (manual Present / Leave marks by a manager)
routing_rule                       (department + keyword, one row per keyword)
intake_record                      (history of the Tickets page, one row per created or skipped ticket)
```

Key columns of `task`: `ticket_no` (TKT-0001...), `title`, `description` (4000), `priority`, `status`, `skill`,
`team_lead_id`, `assignee_id`, `created_at`, `assigned_at`, `start_date`, `due_date`, `escalated`, `auto_pending`.
`assignee_id = null` means the ticket is in the team lead's **Unassigned** list. `team_lead_id = null` means no team yet.

---

## 3. How a ticket moves (flows)

### 3.1 Create ticket (Tickets page, Create ticket tab)
1. `TicketIntakeController.create` -> `TicketIntakeService.createTicket`.
2. Team: chosen team, else `KeywordRouter.route(title, description)`. No match: nothing is created, the form comes back with the text kept and asks for the team.
3. **Duplicate check** (section 5).
4. Priority from the form, else detected from words (`critical, outage, down, production, emergency` = CRITICAL, `urgent, asap, immediately` = HIGH, `low, minor, whenever` = LOW, else MEDIUM). Due date: CRITICAL today, HIGH +1, MEDIUM +3, LOW +7 days.
5. `TaskService.create` saves the ticket (TKT-number), writes an activity line, stores files, then calls `autoAssign` for that team.
6. A line is written to `intake_record` (the Ticket tracker).

### 3.2 Excel upload
`XlsxIO.read` -> header row found by the Title column (aliases: title / ticket name / subject; description / details; priority; file / attachment) ->
each row goes through the same `createTicket` as the form. Rows with no keyword match are still created without a team and wait in the
Ticket tracker for **Move to**, or go to the "if no keyword matches" team you picked. Max 1000 rows per upload. Every row (created, skipped, failed) is saved in the tracker.

### 3.3 Auto assign (`TaskService.autoAssign`)
```
1. away      = HashSet of people who cannot take work (no punch in, marked Leave, or already punched out)
2. onLeave   = HashSet of people marked Leave
3. load      = HashMap employeeId -> number of open tickets
4. for each team lead:
      balancer = people who are present        (EmployeeBalancer)
      fallback = people who are not on leave   (also those who did not punch in yet)
      heap     = all Unassigned open tickets of this team (TaskHeap: most urgent first)
      while heap not empty:
          t = heap.poll()
          slot = balancer.pick(t.skill)  ->  none present?  ->  fallback.pick(t.skill)
          none at all (everybody on leave)? ticket stays Unassigned
          else assign(t, slot), record the new load in that balancer
```
A ticket therefore never sits in Unassigned just because nobody punched in. Present people are always preferred.

### 3.4 When auto assign runs
New ticket (form, Excel, team lead "+ New ticket"), Auto Assign button, a team lead or admin opening Dashboard / Board, a member punching in or being marked Present,
Move to, and the scheduler every minute. Tickets a manager put back to Unassigned by hand (`auto_pending = false`) are not retried by the automatic runs; the Auto Assign button still gives them out.

### 3.5 Undo
Every assignment pushes the ticket id on an in-memory stack (`Deque` used as a stack). Undo pops it and puts the ticket back to Unassigned. Tickets the user cannot manage are skipped and pushed back.

### 3.6 Overdue and leave (scheduler, every 60 s)
* `escalateOverdue`: all open tickets go into a `DueDateHeap`; while the top is overdue, poll it and raise the priority by one step, once per ticket (`escalated` flag).
* `syncAbsence`: tickets that are not started (To Do / Open / Re-work) are taken back from people marked Leave, then waiting tickets are retried.

---

## 4. Data structures and algorithms

| Where | Structure / algorithm | Why it is used | Cost |
|---|---|---|---|
| `KeywordRouter` | `LinkedHashMap<keyword, department>` + score map + text normalisation | Fast, explainable routing. Insertion order makes ties predictable | O(K x L): K keywords, L characters of the ticket |
| `TaskHeap` | Min-heap (`PriorityQueue`) with a 4-level comparator | Always hand out the most urgent ticket first | add / poll O(log n), peek O(1) |
| `EmployeeBalancer` | `HashMap<skill, min-heap<Slot>>` plus one heap holding everybody | Least loaded person with the right skill, round robin on ties | pick O(1), update O(k) remove + O(log k) add |
| `DueDateHeap` | Min-heap by due date | Overdue check only looks at the top | build O(n log n), each check O(1) |
| `TaskService` | `HashSet`, `HashMap` | Present / away lookup, load per employee, id -> name, all O(1) | O(1) per lookup |
| `TaskService` | `Deque` as stack | Undo last assignment | push / pop O(1) |
| `XlsxIO` | `ZipInputStream` + DOM XML parser | An .xlsx is a zip of XML files. Read sharedStrings + first sheet, rebuild rows | O(file size) |
| `findOpenDuplicate` | Normalise + compare | Skip the same open ticket | O(n) tickets |

### 4.1 KeywordRouter in detail
1. `normalize`: lower case, every character that is not `a-z` or `0-9` becomes a space. `"Login Page: ERROR 500!"` becomes `"login page error 500"`.
2. The text is padded with a space on both sides and each keyword is searched as `" keyword "`, so it is a **whole word** match. `"api"` does not match inside `"rapid"`.
3. A keyword found in the **title** gives its team 3 points, found in the **description** gives 1 point. Points of all keywords of a team are added.
4. The team with the highest total wins. A tie goes to the team whose keyword comes first in the rule order. No keyword found: `null`, the admin chooses the team.
5. `matched()` returns the keywords that fired, so the result message explains *why* ("keywords: login, error").

Example: title `Login page gives error 500`, description `Customers see an error`. Development keywords `login` (3), `error` (3 title + 1 description), `500` (3) = 10. Support has no hit. Development wins.

### 4.2 EmployeeBalancer in detail
* Each present person is a `Slot(id, name, skill, load, capacity)`. Slots live in the heap of their skill and in the "everybody" heap.
* Heap order: lowest `load` first, then the one assigned longest ago (`lastTick`, a counter that grows on every assignment, so it is round robin), then lowest id.
* `pick(skill)`: best of that skill. If that person is already at capacity and somebody else still has room, use the free person. Capacity is a **soft** limit: when everybody is full the least loaded person still gets the ticket, so work is never left waiting because of capacity.
* `recordAssignment`: remove the slot, `load++`, new `lastTick`, add it back. The heap is rebuilt for that slot only.

### 4.3 TaskHeap order
Higher priority weight first (CRITICAL 4 ... LOW 1), then earlier due date (a ticket with a date beats one without), then earlier created time, then lower id. Because the id is the last tie-breaker the order is always the same for the same data.

---

## 5. Duplicates: what is handled and how

| Duplicate | How it is handled |
|---|---|
| **Same ticket created twice** (form pressed twice, same Excel uploaded again) | `TaskService.findOpenDuplicate(title, description)` compares the **normalised** title and description (trim, lower case, repeated spaces collapsed). Title and description are cut to the same length that is stored (250 / 3900) before comparing, so long texts still match. If an **open** ticket matches, no new ticket is created: the row is reported as `Skipped: the same ticket is already open (TKT-xxxx)` and saved in the Ticket tracker as PROBLEM. |
| **Only open tickets count** | If the old ticket is Complete, Duplicate or Not Required (`TaskStatus.isClosed()`), the same text creates a new ticket. A real repeat problem is not blocked forever. |
| **Duplicates that already exist** | A manager sets the status to **Duplicate** (a closed status). It leaves the board columns of open work and stops counting as load. |
| **Employee email** | `employee.email` has a unique constraint. The SQL scripts use `ON CONFLICT (email) DO NOTHING`, so running them twice does not create double users. Login lower-cases and trims the email. |
| **Keywords** | `addRules` skips a keyword that already exists for that team (case-insensitive). `KeywordRouter` stores keywords in a map, so the same keyword twice cannot score twice. |
| **Uploaded files with the same name** | The stored name is `UUID_originalname` inside `uploads/<ticketId>/`, so two files named `photo.png` never overwrite each other. Path parts of the name and unsafe characters are removed. |
| **Same assignment twice** | `autoAssign` is `synchronized` and only picks tickets with `assignee_id = null`, so a ticket cannot get two owners. |

Known limit: the duplicate check scans all tickets (O(n)) and two requests at exactly the same millisecond could both pass it.
For a large system add a column `dedupe_key = hash(normalised title + description)` with a partial unique index on open tickets.

---

## 6. Pages and who can open them

Roles: **ADMIN**, **TEAM_LEAD**, **EMPLOYEE**. Every page except `/login` needs a session (interceptor). Role checks are in the controllers.

| Page / route | Who | What it does |
|---|---|---|
| `/login`, `/logout` | everybody | Login with email and password. `/` sends managers to `/dashboard` and employees to `/my` |
| top bar punch buttons `POST /punch/in`, `/punch/out` | all roles | Punch in = present today. Punch in also triggers a retry of waiting tickets |
| `/dashboard` | admin, team lead | Members with load and punch times, Unassigned list, status counts. Team lead status drop-down and drag a row onto a status chip |
| `/board` | admin, team lead | Team board: one column per member plus Unassigned. Buttons **Auto Assign** and **Undo** |
| `/status-board` | admin (read only), team lead | One column per status. Team lead drags a card to change status |
| `/attendance` (GET, POST) | admin, team lead | Mark Present (when punch in did not work) or Leave. Leave takes back not-started tickets |
| `/employees` | admin, team lead | Read only list from the `employee` table |
| `/tasks/new`, `POST /tasks` | team lead | Create a ticket for his team, auto assigned at once to a present member or to the member he picks |
| `/tasks/{id}` | involved users | Ticket detail: status, due date, notes, files, full activity log |
| `POST /tasks/{id}/status, /update, /assign, /route, /files`, `GET /files/{id}` | by role | Change status, reassign, route (admin), upload and download files |
| `/my` | employee (managers open a member's page with `?employeeId=`) | My tickets, drag between To Do / Open / In Progress, status notes, due date, files, team mates view |
| `/tickets` | admin | The Tickets page (below) |

### Tickets page (admin) - tabs
* **Create ticket**: title, description, priority (or Auto), team (or Auto by keywords), files.
* **Upload Excel**: one row = one ticket. Columns **Title, Description, Priority, File**. A template can be downloaded (`/tickets/template`).
* **Ticket tracker**: history of every row ever created or skipped, with the live state of its ticket (team, assignee). A ticket without a team shows **Move to**.
* **Keywords**: add and remove keywords per team.

### Permissions in code
* `canManage`: admin, or the team lead who owns the ticket's team.
* `canEdit`: admin is read only for status and dates. A team lead can edit his team's tickets. An employee can edit only his own ticket and only while it is To Do / Open / In Progress.
* An employee works from `/my`: his own tickets plus a read view of his team mates. A team lead sees only his team (and can open a member's `/my` page); admin sees all teams, read only.

---

## 7. Security

* Login is session based. `WebConfig` redirects every request without a session to `/login`.
* Passwords are stored only as a hash (`AuthService.hash`: SHA-256 of `"autoassign::" + password`). No user name or password is written in the source code.
  The first admin comes from environment variables, other users from SQL.
* File uploads: the name is reduced to its last path part, unsafe characters are replaced, and the file is stored under a random UUID name.
* Excel upload: only `.xlsx`, max 1000 rows, the unzipped size is capped at 50 MB (protects against a zip bomb).

Known limits (honest list): the hash uses one fixed salt, **BCrypt** (per-user salt, slow by design) is the better choice for production.
There is no CSRF token (Spring Security is not used). The undo stack is in memory and is cleared when the app restarts.

---

## 8. Statuses
To Do, Open, In Progress, Re-work, Hold, BA UAT, User UAT, Ready for Live, Complete, Duplicate, Not Required (the last three are closed).
Add or rename a status in `model/TaskStatus.java`; the boards and drop-downs follow automatically.

---

## 9. Limits and what I would improve

* `tracker()` and `findOpenDuplicate` load all rows; add pagination and an indexed `dedupe_key`.
* Replace the fixed-salt SHA-256 with BCrypt and add Spring Security with CSRF.
* Persist the undo history (table) so it survives a restart.
* Add an "Add employee" page for admin (today employees are inserted with SQL).
* Unit tests for `KeywordRouter`, `EmployeeBalancer` and `TaskHeap` (they have no Spring dependency, so they are easy to test).


## 10. Open the app

Login page: http://localhost:8087/login

(The port comes from server.port in application.properties. If you keep the default there, use http://localhost:8080/login.)
