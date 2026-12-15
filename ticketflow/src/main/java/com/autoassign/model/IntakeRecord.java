package com.autoassign.model;

import jakarta.persistence.*;

import java.time.LocalDateTime;

/** One line of the Ticket tracker (history of the Tickets page): every created / skipped row of the form and of each Excel upload. */
@Entity
@Table(name = "intake_record")
public class IntakeRecord {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    private LocalDateTime createdAt;

    private String source;

    private int rowNo;

    private String title;

    @Column(length = 1000)
    private String message;

    private boolean created;

    private Long taskId;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public LocalDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(LocalDateTime createdAt) { this.createdAt = createdAt; }
    public String getSource() { return source; }
    public void setSource(String source) { this.source = source; }
    public int getRowNo() { return rowNo; }
    public void setRowNo(int rowNo) { this.rowNo = rowNo; }
    public String getTitle() { return title; }
    public void setTitle(String title) { this.title = title; }
    public String getMessage() { return message; }
    public void setMessage(String message) { this.message = message; }
    public boolean isCreated() { return created; }
    public void setCreated(boolean created) { this.created = created; }
    public Long getTaskId() { return taskId; }
    public void setTaskId(Long taskId) { this.taskId = taskId; }
}
