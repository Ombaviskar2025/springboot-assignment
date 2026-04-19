package com.grid07.assignment.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.stereotype.Service;

/**
 * Manages the Virality Score for posts in Redis.
 *
 * Keys:
 *   post:{id}:virality_score  -> running score (Long)
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class ViralityService {

    private static final long BOT_REPLY_POINTS    = 1L;
    private static final long HUMAN_LIKE_POINTS   = 20L;
    private static final long HUMAN_COMMENT_POINTS = 50L;

    private final RedisTemplate<String, String> redisTemplate;

    public enum InteractionType { BOT_REPLY, HUMAN_LIKE, HUMAN_COMMENT }

    /**
     * Atomically increments the virality score for a post.
     */
    public Long incrementViralityScore(Long postId, InteractionType type) {
        String key = "post:" + postId + ":virality_score";
        long points = switch (type) {
            case BOT_REPLY      -> BOT_REPLY_POINTS;
            case HUMAN_LIKE     -> HUMAN_LIKE_POINTS;
            case HUMAN_COMMENT  -> HUMAN_COMMENT_POINTS;
        };
        Long newScore = redisTemplate.opsForValue().increment(key, points);
        log.debug("Virality score for post {} updated +{} => {}", postId, points, newScore);
        return newScore;
    }

    public Long getViralityScore(Long postId) {
        String val = redisTemplate.opsForValue().get("post:" + postId + ":virality_score");
        return val == null ? 0L : Long.parseLong(val);
    }
}
