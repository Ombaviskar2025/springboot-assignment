package com.grid07.assignment.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.util.List;

/**
 * Smart notification throttler.
 *
 * Redis Keys:
 *   notif_cooldown:user_{id}          -> TTL key (15 min); exists = notif sent recently
 *   user:{id}:pending_notifs          -> Redis List of pending notification strings
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class NotificationService {

    private static final long NOTIF_COOLDOWN_MINUTES = 15L;

    private final RedisTemplate<String, String> redisTemplate;

    /**
     * Called when a bot interacts with a user's post.
     * Either sends immediately (logs) or queues into Redis list.
     */
    public void handleBotInteraction(Long userId, Long botId, String botName, Long postId) {
        String cooldownKey = "notif_cooldown:user_" + userId;
        String pendingKey  = "user:" + userId + ":pending_notifs";
        String message     = "Bot " + botName + " (id=" + botId + ") replied to your post #" + postId;

        Boolean cooldownActive = redisTemplate.hasKey(cooldownKey);

        if (Boolean.TRUE.equals(cooldownActive)) {
            // User already received a notif recently — queue it
            redisTemplate.opsForList().rightPush(pendingKey, message);
            log.debug("Notification queued for user {}: {}", userId, message);
        } else {
            // No recent notif — send immediately and set cooldown
            log.info("Push Notification Sent to User {}: {}", userId, message);
            redisTemplate.opsForValue().set(cooldownKey, "1", Duration.ofMinutes(NOTIF_COOLDOWN_MINUTES));
        }
    }

    /**
     * Called by the CRON sweeper.
     * Pops all pending notifications for a user and logs a summary.
     */
    public void flushPendingNotifications(Long userId) {
        String pendingKey = "user:" + userId + ":pending_notifs";

        List<String> pending = redisTemplate.opsForList().range(pendingKey, 0, -1);
        if (pending == null || pending.isEmpty()) return;

        int count = pending.size();
        // The first message contains the first bot name for the summary line
        String firstMessage = pending.get(0);
        String firstBotName = extractBotName(firstMessage);

        if (count == 1) {
            log.info("Summarized Push Notification for User {}: {} interacted with your posts.", userId, firstBotName);
        } else {
            log.info("Summarized Push Notification for User {}: {} and [{}] others interacted with your posts.",
                    userId, firstBotName, count - 1);
        }

        // Clear the list atomically
        redisTemplate.delete(pendingKey);
    }

    private String extractBotName(String message) {
        // message format: "Bot <name> (id=...) replied to your post #..."
        try {
            return message.split(" ")[1];
        } catch (Exception e) {
            return "Unknown Bot";
        }
    }
}
