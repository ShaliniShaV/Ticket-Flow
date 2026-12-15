package com.autoassign.service;

import com.autoassign.model.Activity;
import com.autoassign.model.Task;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

/** A ticket plus the latest update written by a person (not the system). Used by the dashboard. */
public class TaskRow {

    private final Task task;
    private String lastActor;
    private String lastMessage;
    private LocalDateTime lastAt;
    private final List<Activity> updates = new ArrayList<>();

    public TaskRow(Task task) { this.task = task; }

    public Task getTask() { return task; }
    /** Latest updates written by people (status changes and notes), newest first. */
    public List<Activity> getUpdates() { return updates; }
    public String getLastActor() { return lastActor; }
    public void setLastActor(String lastActor) { this.lastActor = lastActor; }
    public String getLastMessage() { return lastMessage; }
    public void setLastMessage(String lastMessage) { this.lastMessage = lastMessage; }
    public LocalDateTime getLastAt() { return lastAt; }
    public void setLastAt(LocalDateTime lastAt) { this.lastAt = lastAt; }
}
