package com.tomato.aisupport.application;

import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Checks model output against verified facts. It deliberately errs towards rejecting: a rejected answer is
 * replaced by the deterministic one, which is always correct.
 */
final class AnswerGuard {

    private static final Pattern STATUS_NAME = Pattern.compile("\\b(PLACED|ACCEPTED|READY|PICKED_UP|DELIVERED|CANCELLED)\\b");
    private static final Pattern COMPLETED_CLAIM = Pattern.compile(
            "(?i)\\b(?:has|have|was|is|were|are|'s)\\s+(?:already\\s+|now\\s+|just\\s+)?(?:been\\s+)?(?:already\\s+|just\\s+)?"
                    + "(delivered|picked[ -]up|collected|cancell?ed|refunded)\\b");
    private static final Pattern MINUTES = Pattern.compile("(?i)\\b(\\d+)\\s*(?:-\\s*)?min(?:ute)?s?\\b");
    private static final Pattern HOURS = Pattern.compile("(?i)\\b\\d+\\s*(?:-\\s*)?h(?:ou)?rs?\\b");

    private AnswerGuard() {}

    /** Returns why the answer cannot be trusted, or null when it is consistent with the facts. */
    static String findContradiction(String answer, String status, Set<Long> knownMinutes) {
        Matcher names = STATUS_NAME.matcher(answer);
        while (names.find()) {
            if (!names.group(1).equals(status)) {
                return "mentions status " + names.group(1) + " but the order is " + status;
            }
        }
        Matcher claims = COMPLETED_CLAIM.matcher(answer);
        while (claims.find()) {
            String claim = claims.group(1).toLowerCase();
            boolean supported = switch (claim.charAt(0)) {
                case 'd' -> "DELIVERED".equals(status);
                case 'p' -> "PICKED_UP".equals(status) || "DELIVERED".equals(status);
                case 'c' -> claim.startsWith("col")
                        ? "PICKED_UP".equals(status) || "DELIVERED".equals(status)
                        : "CANCELLED".equals(status);
                default -> false; // Refunds are never confirmed by this service
            };
            if (!supported) {
                return "claims the order is " + claim + " but it is " + status;
            }
        }
        Matcher minutes = MINUTES.matcher(answer);
        while (minutes.find()) {
            if (minutes.group(1).length() > 9 || !knownMinutes.contains(Long.parseLong(minutes.group(1)))) {
                return "states an unverified time: " + minutes.group();
            }
        }
        return HOURS.matcher(answer).find() ? "states an unverified time in hours" : null;
    }

    static boolean mentionsStatus(String answer, String status) {
        return answer.toLowerCase().contains(status.toLowerCase())
                || answer.toLowerCase().contains(status.toLowerCase().replace('_', ' '));
    }

    static void addMinutes(Set<Long> known, Map<String, Object> source, String key) {
        if (source != null && source.get(key) instanceof Number n) {
            known.add(n.longValue());
        }
    }
}
