package com.autoassign.service;

import com.autoassign.model.Employee;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

/** One team member with all his tickets (dashboard / employees page). */
public class MemberView {

    private final Employee employee;
    private final boolean present;
    private int open;
    private LocalDateTime punchIn;
    private LocalDateTime punchOut;
    private String mark;
    private final List<TaskRow> rows = new ArrayList<>();

    public MemberView(Employee employee, boolean present) {
        this.employee = employee;
        this.present = present;
    }

    public Employee getEmployee() { return employee; }
    public boolean isPresent() { return present; }
    public int getOpen() { return open; }
    public void setOpen(int open) { this.open = open; }
    public List<TaskRow> getRows() { return rows; }
    public LocalDateTime getPunchIn() { return punchIn; }
    public void setPunchIn(LocalDateTime punchIn) { this.punchIn = punchIn; }
    public LocalDateTime getPunchOut() { return punchOut; }
    public void setPunchOut(LocalDateTime punchOut) { this.punchOut = punchOut; }
    /** LEAVE / PRESENT when a manager marked it, else null. */
    public String getMark() { return mark; }
    public void setMark(String mark) { this.mark = mark; }
}
