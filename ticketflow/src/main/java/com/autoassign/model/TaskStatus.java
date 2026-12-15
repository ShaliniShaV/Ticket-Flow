package com.autoassign.model;

/** Add / rename statuses here, the whole UI (board columns, dropdowns) follows automatically. */
public enum TaskStatus {
    TO_DO("To Do", false),
    OPEN("Open", false),
    IN_PROGRESS("In Progress", false),
    RE_WORK("Re-work", false),
    HOLD("Hold", false),
    BA_UAT("BA UAT", false),
    USER_UAT("User UAT", false),
    READY_FOR_LIVE("Ready for Live", false),
    COMPLETE("Complete", true),
    DUPLICATE("Duplicate", true),
    NOT_REQUIRED("Not Required", true);

    private final String label;
    private final boolean closed;

    TaskStatus(String label, boolean closed) {
        this.label = label;
        this.closed = closed;
    }

    public String getLabel() { return label; }

    public boolean isClosed() { return closed; }

    /** Statuses an EMPLOYEE may set / drag between. Everything else is controlled by the team lead. */
    public boolean isEmployeeAllowed() { return this == TO_DO || this == OPEN || this == IN_PROGRESS; }

    /** Not started yet, so it can be taken back from an absent employee. */
    public boolean isNotStarted() { return this == TO_DO || this == OPEN || this == RE_WORK; }
}
