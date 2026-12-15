package com.autoassign.algorithm;

import com.autoassign.model.Task;

import java.time.LocalDate;
import java.util.Comparator;
import java.util.PriorityQueue;

/** Min-heap by due date. To find overdue tasks we only look at the top: peek = O(1). */
public class DueDateHeap {

    private static final Comparator<Task> BY_DUE = new Comparator<Task>() {
        @Override
        public int compare(Task a, Task b) {
            return a.getDueDate().compareTo(b.getDueDate());
        }
    };

    private final PriorityQueue<Task> heap = new PriorityQueue<Task>(11, BY_DUE);

    /** Tasks without a due date are ignored. */
    public void add(Task t) {
        if (t.getDueDate() != null) heap.add(t);
    }

    public Task poll() { return heap.poll(); }

    public Task peek() { return heap.peek(); }

    public boolean isEmpty() { return heap.isEmpty(); }

    public boolean topIsOverdue(LocalDate today) {
        Task top = heap.peek();
        return top != null && top.getDueDate().isBefore(today);
    }
}
