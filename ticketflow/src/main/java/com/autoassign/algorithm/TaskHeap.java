package com.autoassign.algorithm;

import com.autoassign.model.Task;

import java.time.LocalDateTime;
import java.util.Comparator;
import java.util.PriorityQueue;

/**
 * Min-heap of unassigned tasks. Order: higher priority first, then earlier due date,
 * then earlier created time, then lower id.  add/poll = O(log n), peek = O(1).
 */
public class TaskHeap {

    private static final Comparator<Task> URGENCY = new Comparator<Task>() {
        @Override
        public int compare(Task a, Task b) {
            int p = Integer.compare(b.getPriority().getWeight(), a.getPriority().getWeight());
            if (p != 0) return p;
            if (a.getDueDate() != null && b.getDueDate() != null) {
                int d = a.getDueDate().compareTo(b.getDueDate());
                if (d != 0) return d;
            } else if (a.getDueDate() != null) {
                return -1;
            } else if (b.getDueDate() != null) {
                return 1;
            }
            LocalDateTime ca = a.getCreatedAt();
            LocalDateTime cb = b.getCreatedAt();
            if (ca != null && cb != null) {
                int c = ca.compareTo(cb);
                if (c != 0) return c;
            }
            return Long.compare(a.getId() == null ? 0L : a.getId(), b.getId() == null ? 0L : b.getId());
        }
    };

    private final PriorityQueue<Task> heap = new PriorityQueue<Task>(11, URGENCY);

    public void add(Task t) { heap.add(t); }

    public Task poll() { return heap.poll(); }

    public Task peek() { return heap.peek(); }

    public boolean isEmpty() { return heap.isEmpty(); }

    public int size() { return heap.size(); }
}
