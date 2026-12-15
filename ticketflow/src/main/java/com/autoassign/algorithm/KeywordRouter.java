package com.autoassign.algorithm;

import com.autoassign.model.Priority;

import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

/**
 * Routes a ticket to a department by keywords (core Java, no framework).
 * LinkedHashMap keyword -> department. Every keyword found as a whole word scores points for its
 * department (title match = 3, description match = 1). The department with the highest score wins.
 * Tie -> the department whose keyword matched first. No match -> null (admin routes it by hand).
 */
public class KeywordRouter {

    private final Map<String, String> keywordToDepartment = new LinkedHashMap<String, String>();

    static String normalize(String text) {
        if (text == null) return "";
        return text.toLowerCase().replaceAll("[^a-z0-9]+", " ").trim();
    }

    public void add(String department, String keyword) {
        String k = normalize(keyword);
        if (k.isEmpty() || department == null || department.trim().isEmpty()) return;
        keywordToDepartment.put(k, department.trim());
    }

    public String route(String subject, String body) {
        String s = " " + normalize(subject) + " ";
        String b = " " + normalize(body) + " ";
        Map<String, Integer> score = new LinkedHashMap<String, Integer>();
        for (Map.Entry<String, String> e : keywordToDepartment.entrySet()) {
            String k = " " + e.getKey() + " ";
            int points = 0;
            if (s.contains(k)) points += 3;
            if (b.contains(k)) points += 1;
            if (points > 0) {
                Integer old = score.get(e.getValue());
                score.put(e.getValue(), (old == null ? 0 : old) + points);
            }
        }
        String best = null;
        int bestScore = 0;
        for (Map.Entry<String, Integer> e : score.entrySet()) {
            if (e.getValue() > bestScore) {
                best = e.getKey();
                bestScore = e.getValue();
            }
        }
        return best;
    }

    /** Keywords of that department found in the ticket (title or description), in rule order. */
    public Set<String> matched(String department, String subject, String body) {
        String s = " " + normalize(subject) + " ";
        String b = " " + normalize(body) + " ";
        Set<String> out = new LinkedHashSet<String>();
        if (department == null) return out;
        for (Map.Entry<String, String> e : keywordToDepartment.entrySet()) {
            if (!department.equalsIgnoreCase(e.getValue())) continue;
            String k = " " + e.getKey() + " ";
            if (s.contains(k) || b.contains(k)) out.add(e.getKey());
        }
        return out;
    }

    private static boolean hasAny(String padded, String... words) {
        for (String w : words) {
            if (padded.contains(" " + w + " ")) return true;
        }
        return false;
    }

    /** Priority from words in the ticket text. */
    public static Priority detectPriority(String text) {
        String t = " " + normalize(text) + " ";
        if (hasAny(t, "critical", "outage", "down", "production", "emergency")) return Priority.CRITICAL;
        if (hasAny(t, "urgent", "asap", "immediately")) return Priority.HIGH;
        if (hasAny(t, "low", "minor", "whenever")) return Priority.LOW;
        return Priority.MEDIUM;
    }
}
