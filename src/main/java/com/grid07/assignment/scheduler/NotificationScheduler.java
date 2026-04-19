package com.grid07.assignment.scheduler;

import com.grid07.assignment.service.NotificationService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.Set;

/**
 * CRON Sweeper — runs every 5 minutes (simulating a 15-minute production sweep).
 *
 * Scans all user:{id}:pending_notifs keys in Redis,
 * pops their contents, and logs summarized notifications.
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class NotificationScheduler {

    private final RedisTemplate<String, String> redisTemplate;
    private final NotificationService           notificationService;

    /**
     * Runs every 5 minutes.
     * fixedRate = 5 * 60 * 1000 ms
     */
    @Scheduled(fixedRate = 5 * 60 * 1000)
    public void sweepPendingNotifications() {
        log.info("=== CRON Sweeper: scanning for pending notifications ===");

        // Scan Redis for all pending notification list keys
        Set<String> keys = redisTemplate.keys("user:*:pending_notifs");

        if (keys == null || keys.isEmpty()) {
            log.info("CRON Sweeper: no pending notifications found.");
            return;
        }

        int usersProcessed = 0;
        for (String key : keys) {
            // Extract userId from key pattern  "user:{id}:pending_notifs"
            try {
                String[] parts = key.split(":");
                Long userId = Long.parseLong(parts[1]);
                notificationService.flushPendingNotifications(userId);
                usersProcessed++;
            } catch (NumberFormatException e) {
                log.warn("Could not parse userId from key: {}", key);
            }
        }

        log.info("=== CRON Sweeper: processed {} user(s) ===", usersProcessed);
    }
}
