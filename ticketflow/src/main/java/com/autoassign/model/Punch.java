package com.autoassign.model;

import jakarta.persistence.*;
import java.time.LocalDate;
import java.time.LocalDateTime;

/** One row per employee per day: punch in / punch out time. Punch in = present for that day. */
@Entity
@Table(name = "punch")
public class Punch {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    private Long employeeId;

    @Column(name = "punch_date")
    private LocalDate date;

    private LocalDateTime punchIn;

    private LocalDateTime punchOut;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public Long getEmployeeId() { return employeeId; }
    public void setEmployeeId(Long employeeId) { this.employeeId = employeeId; }
    public LocalDate getDate() { return date; }
    public void setDate(LocalDate date) { this.date = date; }
    public LocalDateTime getPunchIn() { return punchIn; }
    public void setPunchIn(LocalDateTime punchIn) { this.punchIn = punchIn; }
    public LocalDateTime getPunchOut() { return punchOut; }
    public void setPunchOut(LocalDateTime punchOut) { this.punchOut = punchOut; }
}
