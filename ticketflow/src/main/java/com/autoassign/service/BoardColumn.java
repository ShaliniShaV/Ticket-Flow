package com.autoassign.service;

import com.autoassign.model.Employee;
import com.autoassign.model.Task;

import java.util.ArrayList;
import java.util.List;

/** One column of the board: either the "Unassigned" column (employee == null) or one employee. */
public class BoardColumn {

    private final Employee employee;
    private final boolean present;
    private final int load;
    private final List<Task> tasks = new ArrayList<>();

    public BoardColumn(Employee employee, boolean present, int load) {
        this.employee = employee;
        this.present = present;
        this.load = load;
    }

    public Employee getEmployee() { return employee; }
    public boolean isPresent() { return present; }
    public int getLoad() { return load; }
    public List<Task> getTasks() { return tasks; }
}
