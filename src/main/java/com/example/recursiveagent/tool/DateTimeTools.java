package com.example.recursiveagent.tool;

import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;

@Component
public class DateTimeTools {

    /**
     * Returns the current ISO-8601 timestamp, zone ID, and day of week for the requested IANA zone (defaulting to UTC).
     * Used so the agent gets grounded real-world date/time values instead of guessing from training data.
     */
    @Tool(name = "getCurrentDateTime",
            description = "Get the current date and time in ISO-8601 format for a given IANA time zone (defaults to UTC).")
    public String getCurrentDateTime(
            @ToolParam(description = "IANA timezone ID, e.g. 'UTC', 'Asia/Kolkata', 'America/New_York'", required = false)
            String zoneId) {
        try {
            ZoneId zone = (zoneId == null || zoneId.isBlank()) ? ZoneId.of("UTC") : ZoneId.of(zoneId.trim());
            ZonedDateTime now = ZonedDateTime.ofInstant(Instant.now(), zone);
            return now.format(DateTimeFormatter.ISO_OFFSET_DATE_TIME) + " (" + zone.getId() + ", " + now.getDayOfWeek() + ")";
        } catch (Exception e) {
            return "Error: invalid timezone '" + zoneId + "'. Use an IANA ID like 'UTC' or 'Asia/Kolkata'.";
        }
    }
}
