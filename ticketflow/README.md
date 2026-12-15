# TicketFlow - Auto ticket assigning (Spring Boot + Core Java DSA + PostgreSQL + Thymeleaf)

## Run
1. PostgreSQL: `CREATE DATABASE autoassign;`
2. `src/main/resources/application.properties` -> put YOUR postgres password
3. Eclipse: File > Import > Existing Maven Projects, Maven > Update Project (Force Update), Project > Clean
   (or terminal: `mvn spring-boot:run`). Needs Java 17+. No Lombok.
4. Open http://localhost:8080  (tables + demo data are created on first run)

## Demo logins
| Role | Email | Password |
|---|---|---|
| Admin | admin@demo.com | admin123 |
| Team lead | hedy@demo.com (Development), benjamin@demo.com (Support) | pass123 |
| Employee | priya@demo.com, ravi@demo.com (absent today), angela, karthik, herman, meena, arun @demo.com | pass123 |

## What is new in this version
* **Punch in / punch out** (top bar, every role). Present = punched in that day. No punch in = not present = no new tickets.
  Punched out = no new tickets either. Punch times show on Attendance, Employees, Dashboard and the employee page.
  Attendance has only **Present** and **Leave**. If punch in did not work, the manager/TL marks the person Present by hand (note optional).
  Leave takes back not-started tickets and gives no new ones. Old "Absent" rows become Leave automatically.
* **Employees page is read only** (no add employee for admin or team lead). Login uses `email` + `password_hash` of the `employee` table.
* **Team lead dashboard**: status dropdown on every ticket row + drag a row onto a status chip. Status board tab: drag to any status.
* **Employee page**: after saving a status note, the update shows as a point under that ticket.
* **Tickets page (admin menu, replaces "Email tickets")**. All email reading is removed (no inbox, no mail tables, no duplicates, no calls, no test box).
  Tabs:
  * **Create ticket**: Title, Description, Priority (or Auto from words like urgent / outage), Team (or Auto by keywords) and files.
  * **Upload Excel**: one row = one ticket. Columns: **Title, Description, Priority, File**. Download the template on the page.
    The **File** column holds the name of a file to attach (several names separated by comma); pick those files in the "Files" box of the upload form.
    Priority empty or not understood = taken from the words. A result table shows every row (ticket number, team, problems).
  * **Ticket tracker**: history of every ticket created on this page or from Excel (also skipped / duplicate rows). A ticket where no keyword matched
    has a **Move to** box (choose the team lead): a present member takes it at once and the line shows "Moved to <team lead>".
  * **Keywords**: add / remove keywords per team.
  * Routing: the team with the most keyword points wins (keyword in title = 3, in description = 1). The ticket goes straight to that team
    and is auto assigned to a present member (Developer / Support). No keyword matched: the form asks you to choose the team; in the Excel
    upload, pick "If no keyword matches a row, send it to" (otherwise those rows are reported and not created).
  * Same title + description already open = skipped ("same ticket already open"), so uploading the same Excel twice does not create copies.
  * Every waiting ticket in a team lead's Unassigned list is given **automatically** to present members, however many there are: when the team lead or admin
    opens Dashboard / Board, every minute, and at once when a member punches in or is marked Present. Tickets you put back to Unassigned by hand are not retried.
  * A **team lead** creating a ticket (+ New ticket) gets it auto assigned to a present member of his team at once.
  * Excel support is built in (core Java), no extra library. Only `.xlsx` files are read.
  Old tables `email_message` and `email_file` from earlier versions are no longer used and can be dropped: `DROP TABLE email_file, email_message;`

## Who sees what
* ADMIN: all teams (read only for status / dates), create ticket for any team, attendance for everyone, routing keywords.
* TEAM_LEAD: only his team members (dashboard, board, status board, attendance, auto assign, manual create).
* EMPLOYEE: /my page - his team members, ClickUp style status board (drag and drop), update status,
  change due date, write status note, see ticket files.

## Statuses
To Do, Open, In Progress, Re-work, Hold, BA UAT, User UAT, Ready for Live, Complete, Duplicate, Not Required.
Add / rename in `model/TaskStatus.java`, the UI follows automatically.

## DSA used
| Class | DSA | Job |
|---|---|---|
| algorithm/TaskHeap | Min-heap | most urgent ticket first (priority, due date, created time) |
| algorithm/EmployeeBalancer | HashMap + min-heap per skill | least loaded present employee, tie -> round robin |
| algorithm/DueDateHeap | Min-heap | overdue check by peeking the top |
| TaskService | HashMap/HashSet, Deque queue, Deque stack | loads, absent set, waiting tickets, undo |

## Auto assign flow
1. Ticket created (TKT-0001...) -> status To Do, unassigned.
2. autoAssign(team): load absent/leave employees (HashSet), open ticket count per employee (HashMap).
3. Only PRESENT team members with free capacity go into EmployeeBalancer.
4. Unassigned tickets of that team go into TaskHeap; poll most urgent first.
5. Pick least loaded member with the ticket's skill; none -> least loaded of the team; nobody free -> stays Unassigned (waiting).
6. Employee marked absent today -> his not-started tickets (To Do / Open / Re-work) are taken back and re-assigned.
7. Ticket Complete/Duplicate/Not Required -> a slot is free -> auto assign runs again.
8. Scheduler (every minute): overdue ticket gets priority +1 once, absent people's tickets re-assigned, waiting tickets retried.

Uploaded files are saved in the `uploads/` folder next to where the app runs.
