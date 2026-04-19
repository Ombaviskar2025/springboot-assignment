# Spring Boot Grid07 Intern Assignment
### Backend Engineering — Core API & Guardrails

---

## Quick Start

```bash
# 1. Start PostgreSQL + Redis
docker-compose up -d

# 2. Build & run the application
./mvnw spring-boot:run
```

The API is available at `http://localhost:8080`.

---

## Architecture Overview

```
Client
  │
  ▼
PostController  (REST layer)
  │
  ▼
PostService     (Orchestrates all business logic)
  ├──► GuardrailService   (Redis atomic locks — Phase 2)
  ├──► ViralityService    (Redis score updates — Phase 2)
  ├──► NotificationService(Redis throttler — Phase 3)
  └──► PostRepository / CommentRepository (PostgreSQL — source of truth)

NotificationScheduler (@Scheduled CRON every 5 min — Phase 3)
```

---

## Phase 1 — Core API

### Entities (JPA/Hibernate → PostgreSQL)

| Entity   | Key Fields |
|----------|------------|
| `User`   | id, username, is_premium |
| `Bot`    | id, name, persona_description |
| `Post`   | id, author_id, author_type (USER/BOT), content, created_at |
| `Comment`| id, post_id, author_id, author_type, content, depth_level, created_at |

> Both `Post` and `Comment` carry an `author_type` discriminator so a single `author_id` column can point to either a User or a Bot without a complex polymorphic FK.

### REST Endpoints

| Method | Path | Description |
|--------|------|-------------|
| POST | `/api/posts` | Create a new post |
| POST | `/api/posts/{postId}/comments` | Add a comment |
| POST | `/api/posts/{postId}/like` | Like a post |
| GET  | `/api/posts/{postId}/virality` | Fetch current virality score |
| POST | `/api/users` | Create a user (helper) |
| POST | `/api/bots` | Create a bot (helper) |

---

## Phase 2 — Redis Virality Engine & Atomic Locks

### Virality Score

Stored in Redis key `post:{id}:virality_score` and updated atomically using `INCR`:

| Interaction | Points |
|-------------|--------|
| Bot Reply   | +1 |
| Human Like  | +20 |
| Human Comment | +50 |

### Thread-Safe Atomic Locks — How They Work

All three guardrails are enforced **before** any PostgreSQL write. Redis is the **gatekeeper**; the database is the **source of truth** for committed content only.

#### 1. Horizontal Cap (`post:{id}:bot_count`)

The naive approach of `GET → check → INCR` has a classic TOCTOU race condition. Under 200 concurrent requests, many threads could all read `99`, all pass the check, and all increment — resulting in 150+ bot comments.

**Solution: Lua Script (atomic)**

```lua
local current = tonumber(redis.call('GET', KEYS[1])) or 0
if current >= tonumber(ARGV[1]) then
  return -1
end
return redis.call('INCR', KEYS[1])
```

Redis executes Lua scripts **atomically** — the entire script runs as a single unit without any other command executing between the `GET` and the `INCR`. This guarantees the counter **stops exactly at 100**, even under 200 simultaneous requests. A return of `-1` means the cap was already reached; the API returns `429 Too Many Requests`.

#### 2. Vertical Cap (depth_level > 20)

Pure logic — checked before any Redis or DB call. Rejected with `429` if `depth_level > 20`.

#### 3. Cooldown Cap (`cooldown:bot_{id}:human_{id}`)

A Redis key with a **10-minute TTL** is set after each allowed bot→human interaction. Before allowing a bot comment, we call `EXISTS` on this key. If it exists, the request is rejected with `429`.

```
SET cooldown:bot_1:human_5 "1" EX 600
```

#### Order of Checks

```
Request arrives
    │
    ├─ depthLevel > 20?         → 429 Vertical Cap
    ├─ cooldown key EXISTS?     → 429 Cooldown Active
    └─ Lua INCR (atomic)
         ├─ returns -1?         → 429 Horizontal Cap
         └─ returns N (≤100)?   → ✅ Proceed
                │
                └─ Commit to PostgreSQL
```

The PostgreSQL `@Transactional` write only happens **after** all three Redis guardrails pass. This guarantees no "phantom" rows in the database.

---

## Phase 3 — Notification Engine

### Redis Throttler

When a bot interacts with a user's post:
- If `notif_cooldown:user_{id}` key **does not exist** → log `"Push Notification Sent to User {id}"` and set a 15-min TTL key.
- If key **exists** → push the notification string into `user:{id}:pending_notifs` (a Redis List).

### CRON Sweeper

`@Scheduled(fixedRate = 5 * 60 * 1000)` — runs every 5 minutes.

1. Scans all `user:*:pending_notifs` keys in Redis.
2. For each user, pops the full list and logs:
   - `"Summarized Push Notification: BotX and [N] others interacted with your posts."`
3. Deletes the list key for that user.

---

## Phase 4 — Corner Cases & Design Decisions

### Fix 1 — Horizontal Cap: INCR + DECR Rollback

The horizontal cap uses `INCR` followed by a conditional `DECR` rollback:

```java
Long count = redisTemplate.opsForValue().increment(botCountKey);
if (count == null || count > HORIZONTAL_CAP) {
    redisTemplate.opsForValue().decrement(botCountKey); // rollback
    return GuardrailResult.rejected("Horizontal cap exceeded");
}
```

This ensures the counter never permanently exceeds 100. If 200 concurrent bots fire simultaneously, each gets a unique `count` value from `INCR` (Redis serializes all INCR calls). Bots that get `count > 100` immediately roll back the increment. The result: **exactly 100** succeed, exactly 100 are rejected.

### Fix 2 — Transaction Control

`addComment()` is annotated `@Transactional`. The Redis guardrail check runs first. Only if all three checks pass does the code reach `commentRepository.save(...)`. If the guardrail rejects, a `ResponseStatusException` is thrown and **no DB write occurs**.

### Fix 3 — Cooldown is Bot ↔ Human (not Bot ↔ Post)

```
cooldown:bot_{botId}:human_{humanId}   ✅  (correct)
cooldown:bot_{botId}:post_{postId}     ❌  (wrong)
```

The cooldown key ties a specific bot to a specific human user, regardless of which post is being commented on.

### Fix 4 — KEYS vs SCAN in Production

The CRON sweeper uses `redisTemplate.keys("user:*:pending_notifs")`. This works correctly for the assignment, but:

> ⚠️ **Production Note:** `KEYS` is an O(N) blocking command that scans the entire keyspace and can freeze Redis under high load. In production, replace it with `SCAN` (cursor-based, non-blocking) or maintain a dedicated Redis Set (`active_notification_users`) updated on each push, so the sweeper only looks up known keys.

### Fix 5 — Explicit Bot vs Human Virality Branching

```java
if (isBot) {
    updateScore(postId, InteractionType.BOT_REPLY);    // +1
} else {
    updateScore(postId, InteractionType.HUMAN_COMMENT); // +50
}
```

The `addComment` method has explicit `if (authorType == BOT) / else` branching with comments documenting the point values at the call site.

### Fix 6 — Depth Validation in Controller

Depth is validated at the controller level before the request reaches the service or Redis:

```java
if (depth > 20) {
    return ResponseEntity.badRequest()
        .body(ApiResponse.error("Max depth reached: comment thread cannot exceed 20 levels"));
}
```

The service layer also enforces it as a second line of defence.

---



### Race Condition Test

`ConcurrencyTest.java` fires **200 concurrent requests** using a `CountDownLatch` to start all threads simultaneously. The test asserts:
- Exactly **100** requests are allowed.
- Exactly **100** are rejected.
- The Redis counter is exactly **100**.

### Statelessness

- ✅ No `HashMap`, `static` variables, or in-memory counters anywhere in the codebase.
- All counters, cooldowns, and pending notifications live exclusively in Redis.

### Data Integrity

- PostgreSQL is **only written to** if Redis guardrails pass.
- `@Transactional` wraps the DB write; if Redis grants the slot but the DB write fails (e.g. a constraint violation), the transaction rolls back. The Redis counter will be slightly ahead, but this is an acceptable eventual-consistency trade-off (safe side: one extra rejection is better than one extra allowed write).

---

## Redis Key Reference

| Key Pattern | Type | TTL | Purpose |
|---|---|---|---|
| `post:{id}:virality_score` | String (int) | none | Running virality score |
| `post:{id}:bot_count` | String (int) | none | Bot reply count (cap at 100) |
| `cooldown:bot_{bId}:human_{hId}` | String | 10 min | Bot→Human interaction cooldown |
| `notif_cooldown:user_{id}` | String | 15 min | User notification cooldown |
| `user:{id}:pending_notifs` | List | none | Queued notification strings |

---

## Testing

```bash
# Unit + integration tests (requires running Redis on localhost:6379)
./mvnw test
```

Import `Grid07_Assignment.postman_collection.json` into Postman for manual API testing.
