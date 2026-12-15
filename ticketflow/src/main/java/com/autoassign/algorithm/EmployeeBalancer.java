package com.autoassign.algorithm;

import java.util.Comparator;
import java.util.HashMap;
import java.util.Map;
import java.util.PriorityQueue;

/**
 * Picks the best employee for a task.
 *
 * Structure: HashMap&lt;skill, min-heap of Slot&gt; (+ one "*" heap holding everybody).
 * Heap order: least current load first, tie -> the one who was assigned longest ago (round robin).
 * Capacity is a soft limit: people under capacity are always preferred, but when everybody is full
 * the ticket still goes to the least loaded person, so no ticket stays unassigned.
 *
 * pick = O(1), recordAssignment = O(k) remove + O(log k) add  (k = people in the skill bucket).
 */
public class EmployeeBalancer {

    public static class Slot {
        private final long employeeId;
        private final String name;
        private final String skill;
        private final int capacity;
        private int load;
        private long lastTick;

        public Slot(long employeeId, String name, String skill, int load, int capacity) {
            this.employeeId = employeeId;
            this.name = name;
            this.skill = norm(skill);
            this.load = load;
            this.capacity = capacity;
        }

        public long getEmployeeId() { return employeeId; }
        public String getName() { return name; }
        public String getSkill() { return skill; }
        public int getLoad() { return load; }
        public int getCapacity() { return capacity; }
    }

    private static final String ALL = "*";

    private static final Comparator<Slot> ORDER = new Comparator<Slot>() {
        @Override
        public int compare(Slot a, Slot b) {
            if (a.load != b.load) return Integer.compare(a.load, b.load);
            if (a.lastTick != b.lastTick) return Long.compare(a.lastTick, b.lastTick);
            return Long.compare(a.employeeId, b.employeeId);
        }
    };

    private final Map<String, PriorityQueue<Slot>> buckets = new HashMap<String, PriorityQueue<Slot>>();
    private long tick = 0;

    static String norm(String s) {
        return s == null || s.trim().isEmpty() ? "GENERAL" : s.trim().toUpperCase();
    }

    private PriorityQueue<Slot> bucket(String key) {
        PriorityQueue<Slot> q = buckets.get(key);
        if (q == null) {
            q = new PriorityQueue<Slot>(11, ORDER);
            buckets.put(key, q);
        }
        return q;
    }

    public void add(Slot s) {
        bucket(s.skill).add(s);
        bucket(ALL).add(s);
    }

    /** Best employee for this skill, or the best overall if nobody with the skill is free. null = nobody free. */
    public Slot pick(String skill) {
        PriorityQueue<Slot> q = buckets.get(norm(skill));
        PriorityQueue<Slot> all = buckets.get(ALL);
        Slot best = (q == null || q.isEmpty()) ? null : q.peek();
        Slot any = (all == null || all.isEmpty()) ? null : all.peek();
        if (best == null) return any;
        // skill match is full but somebody else still has room -> use the free person
        if (best.load >= best.capacity && any != null && any.load < any.capacity) return any;
        return best;
    }

    public void recordAssignment(Slot s) {
        bucket(s.skill).remove(s);
        bucket(ALL).remove(s);
        s.load++;
        s.lastTick = ++tick;
        bucket(s.skill).add(s);
        bucket(ALL).add(s);
    }
}
