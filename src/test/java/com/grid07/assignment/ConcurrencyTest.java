package com.grid07.assignment;

import com.grid07.assignment.service.GuardrailService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.redis.core.RedisTemplate;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Race-condition test: fires 200 concurrent bot-slot requests against a single post.
 * Exactly 100 should succeed; the remaining 100 should be rejected.
 */
@SpringBootTest
class ConcurrencyTest {

    @Autowired
    private GuardrailService guardrailService;

    @Autowired
    private RedisTemplate<String, String> redisTemplate;

    private static final Long POST_ID = 9999L;

    @BeforeEach
    void cleanRedis() {
        // Clear state before each test run
        redisTemplate.delete("post:" + POST_ID + ":bot_count");
        // Remove any existing cooldown keys for this test
        for (int i = 1; i <= 200; i++) {
            redisTemplate.delete("cooldown:bot_" + i + ":human_1");
        }
    }

    @Test
    void horizontalCap_shouldAllowExactly100BotReplies() throws InterruptedException {
        int totalRequests = 200;
        ExecutorService executor = Executors.newFixedThreadPool(50);
        CountDownLatch startLatch = new CountDownLatch(1);
        CountDownLatch doneLatch  = new CountDownLatch(totalRequests);

        AtomicInteger allowed  = new AtomicInteger(0);
        AtomicInteger rejected = new AtomicInteger(0);

        List<Future<?>> futures = new ArrayList<>();

        for (int i = 1; i <= totalRequests; i++) {
            final long botId   = i;       // unique bot per request (no cooldown clash)
            final long humanId = 1L;

            futures.add(executor.submit(() -> {
                try {
                    startLatch.await(); // All goroutines wait here, then fire simultaneously
                    GuardrailService.GuardrailResult result =
                            guardrailService.checkAndAcquireBotSlot(POST_ID, botId, humanId, 0);
                    if (result.allowed()) allowed.incrementAndGet();
                    else                  rejected.incrementAndGet();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                } finally {
                    doneLatch.countDown();
                }
            }));
        }

        startLatch.countDown(); // Fire all 200 at once
        doneLatch.await(30, TimeUnit.SECONDS);
        executor.shutdown();

        System.out.println("Allowed:  " + allowed.get());
        System.out.println("Rejected: " + rejected.get());

        assertThat(allowed.get()).isEqualTo(100);
        assertThat(rejected.get()).isEqualTo(100);

        // Verify Redis counter is exactly 100
        String counterVal = redisTemplate.opsForValue().get("post:" + POST_ID + ":bot_count");
        assertThat(Long.parseLong(counterVal)).isEqualTo(100L);
    }
}
