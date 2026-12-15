package com.autoassign.model;

public enum Priority {
    LOW(1), MEDIUM(2), HIGH(3), CRITICAL(4);

    private final int weight;

    Priority(int weight) { this.weight = weight; }

    public int getWeight() { return weight; }

    public Priority higher() {
        switch (this) {
            case LOW: return MEDIUM;
            case MEDIUM: return HIGH;
            default: return CRITICAL;
        }
    }
}
