package com.grid07.assignment.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.util.Collections;

/**
 * Enforces Redis-based atomic guardrails for bot interactions.
 *
 * Redis Keys:
 *   post:{id}:bot_count              -> total bot replies on a post (capped at 100)
 *   cooldown:bot_{bId}:human_{hId}   -> TTL key (10 min); exists = cooldown active
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class GuardrailService {

    private static final int  HORIZONTAL_CAP   = 100;
    private static final int  VERTICAL_CAP     = 20;
    private static final long COOLDOWN_MINUTES = 10L;

    private final RedisTemplate<String, String> redisTemplate;

    /**
     * Checks ALL three guardrails before allowing a bot to comment.
     * Uses INCR + conditional DECR (rollback) for the Horizontal Cap so the
     * counter never permanently exceeds 100 even under concurrent load.
     *
     * Order of checks:
     *   1. Vertical Cap  (depth > 20)         — pure logic, no Redis
     *   2. Cooldown Cap  (bot ↔ human, 10 min) — Redis EXISTS
     *   3. Horizontal Cap (post bot count ≤ 100) — Redis INCR + DECR rollback
     *
     * @param postId     the post being commented on
     * @param botId      the bot attempting to comment
     * @param humanId    the human owner of the post (for cooldown key)
     * @param depthLevel depth of the comment thread
     * @return GuardrailResult — allowed or rejected with reason
     */
    public GuardrailResult checkAndAcquireBotSlot(Long postId, Long botId, Long humanId, int depthLevel) {

        // ── 1. Vertical Cap ─────────────────────────────────────────
        if (depthLevel > VERTICAL_CAP) {
            log.warn("Vertical cap exceeded for post {}: depth {}", postId, depthLevel);
            return GuardrailResult.rejected(
                    "Vertical cap exceeded: max depth is " + VERTICAL_CAP);
        }

        // ── 2. Cooldown Cap (bot ↔ human, NOT bot ↔ post) ──────────
        // Key pattern: cooldown:bot_{botId}:human_{humanId}
        String cooldownKey = "cooldown:bot_" + botId + ":human_" + humanId;
        Boolean hasCooldown = redisTemplate.hasKey(cooldownKey);
        if (Boolean.TRUE.equals(hasCooldown)) {
            log.warn("Cooldown active for bot {} -> human {}", botId, humanId);
            return GuardrailResult.rejected(
                    "Cooldown: bot " + botId + " must wait 10 minutes before interacting with user " + humanId + " again");
        }

        // ── 3. Horizontal Cap — INCR then DECR rollback if over cap ─
        // INCR first, then check. If count > 100, decrement to roll back
        // so the counter never permanently exceeds 100.
        String botCountKey = "post:" + postId + ":bot_count";
        Long count = redisTemplate.opsForValue().increment(botCountKey);

        if (count == null || count > HORIZONTAL_CAP) {
            // Rollback the increment so counter stays accurate
            redisTemplate.opsForValue().decrement(botCountKey);
            log.warn("Horizontal cap ({}) reached for post {} — rolled back increment", HORIZONTAL_CAP, postId);
            return GuardrailResult.rejected(
                    "Horizontal cap exceeded: post " + postId + " already has " + HORIZONTAL_CAP + " bot replies");
        }

        // ── All guardrails passed — set cooldown TTL ────────────────
        redisTemplate.opsForValue().set(cooldownKey, "1", Duration.ofMinutes(COOLDOWN_MINUTES));
        log.debug("Bot {} acquired slot #{} on post {}; cooldown set for human {}", botId, count, postId, humanId);

        return GuardrailResult.allowed(count);
    }

    public record GuardrailResult(boolean allowed, String reason, Long slotNumber) {
        static GuardrailResult allowed(Long slot)      { return new GuardrailResult(true,  null,   slot); }
        static GuardrailResult rejected(String reason) { return new GuardrailResult(false, reason, null); }
    }
}
