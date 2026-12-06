package com.auction.system.service;

import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Helper for formatting and parsing complaint-linked notification content prefixes: {@code [KN-<complaintId>] }.
 * Shared between user complaint views and the Support module.
 */
public final class ComplaintNotificationFormat {

    public static final String TYPE_SUPPORT_RESPONSE = "SUPPORT_RESPONSE";
    public static final String TYPE_EVIDENCE_REQUEST = "EVIDENCE_REQUEST";
    public static final String PREFIX_START = "[KN-";

    private static final Pattern PREFIX_PATTERN = Pattern.compile("^\\[KN-(\\d+)]\\s?");

    private ComplaintNotificationFormat() {}

    public static String prefix(Long complaintId) {
        if (complaintId == null) {
            throw new IllegalArgumentException("complaintId must not be null");
        }
        return PREFIX_START + complaintId + "] ";
    }

    public static String format(Long complaintId, String content) {
        String body = content == null ? "" : content.trim();
        return prefix(complaintId) + body;
    }

    public static Optional<Long> parseComplaintId(String content) {
        if (content == null) {
            return Optional.empty();
        }
        Matcher matcher = PREFIX_PATTERN.matcher(content);
        if (!matcher.find()) {
            return Optional.empty();
        }
        try {
            return Optional.of(Long.parseLong(matcher.group(1)));
        } catch (NumberFormatException ex) {
            return Optional.empty();
        }
    }

    public static boolean matchesComplaint(String content, Long complaintId) {
        if (complaintId == null || content == null) {
            return false;
        }
        return parseComplaintId(content).map(complaintId::equals).orElse(false);
    }

    public static String stripPrefix(String content) {
        if (content == null) {
            return null;
        }
        Matcher matcher = PREFIX_PATTERN.matcher(content);
        if (matcher.find()) {
            return content.substring(matcher.end());
        }
        return content;
    }
}
