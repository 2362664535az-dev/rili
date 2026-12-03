package cn.agentflow.core.service;

import cn.agentflow.core.config.AgentFlowProperties;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Service;

import java.util.Collections;
import java.util.List;
import java.util.UUID;

/**
 * Redis + Lua atomic rate limiter and distributed concurrency quota controller:
 * 1) True ZSET Sliding-Window RPM limiter per project (rejected hits never pollute the window);
 * 2) ZSET-based distributed concurrency semaphore with generation-bound member ownership
 *    (run:<runId>:t<leaseToken>) and heartbeat TTL renewal to prevent stale release & premature expiry.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class RedisRateLimiter {

    private final StringRedisTemplate redisTemplate;
    private final AgentFlowProperties properties;

    /**
     * True Sliding-Window RPM limiter (Redis ZSET):
     * 1) Evict timestamps older than [nowMs - windowMs];
     * 2) Check ZCARD < limit BEFORE inserting so rejected calls do not inflate the counter;
     * 3) Insert unique member at score=nowMs and set PEXPIRE.
     */
    private static final DefaultRedisScript<Long> SLIDING_WINDOW_RPM_SCRIPT = new DefaultRedisScript<>(
        "local key = KEYS[1]\n" +
        "local nowMs = tonumber(ARGV[1])\n" +
        "local windowMs = tonumber(ARGV[2])\n" +
        "local limit = tonumber(ARGV[3])\n" +
        "local member = ARGV[4]\n" +
        "redis.call('ZREMRANGEBYSCORE', key, '-inf', nowMs - windowMs)\n" +
        "if redis.call('ZCARD', key) >= limit then\n" +
        "  return 0\n" +
        "end\n" +
        "redis.call('ZADD', key, nowMs, member)\n" +
        "redis.call('PEXPIRE', key, windowMs + 5000)\n" +
        "return 1\n",
        Long.class
    );

    /**
     * Atomic ZSET concurrency slot acquisition with generation-bound member ownership.
     * Evicts expired slots (score < nowMs), rejects if this exact generation member already exists
     * or ZCARD >= maxSlots, otherwise adds member with expireAtMs score.
     */
    private static final DefaultRedisScript<Long> ACQUIRE_SLOT_SCRIPT = new DefaultRedisScript<>(
        "local key = KEYS[1]\n" +
        "local nowMs = tonumber(ARGV[1])\n" +
        "local expireAtMs = tonumber(ARGV[2])\n" +
        "local maxSlots = tonumber(ARGV[3])\n" +
        "local member = ARGV[4]\n" +
        "redis.call('ZREMRANGEBYSCORE', key, '-inf', nowMs)\n" +
        "if redis.call('ZSCORE', key, member) then\n" +
        "  return 0\n" +
        "end\n" +
        "if redis.call('ZCARD', key) >= maxSlots then\n" +
        "  return 0\n" +
        "end\n" +
        "redis.call('ZADD', key, expireAtMs, member)\n" +
        "redis.call('PEXPIRE', key, expireAtMs - nowMs + 60000)\n" +
        "return 1\n",
        Long.class
    );

    /**
     * Renews an existing generation-bound concurrency slot TTL during heartbeat.
     * Only renews if the exact member still exists in the ZSET.
     */
    private static final DefaultRedisScript<Long> RENEW_SLOT_SCRIPT = new DefaultRedisScript<>(
        "local key = KEYS[1]\n" +
        "local nowMs = tonumber(ARGV[1])\n" +
        "local expireAtMs = tonumber(ARGV[2])\n" +
        "local member = ARGV[3]\n" +
        "if not redis.call('ZSCORE', key, member) then\n" +
        "  return 0\n" +
        "end\n" +
        "redis.call('ZADD', key, expireAtMs, member)\n" +
        "redis.call('PEXPIRE', key, expireAtMs - nowMs + 60000)\n" +
        "return 1\n",
        Long.class
    );

    public static String slotMember(Long runId, long leaseToken) {
        return "run:" + runId + ":t" + leaseToken;
    }

    public boolean tryAcquireRpm(Long projectId) {
        String key = "agentflow:ratelimit:rpm:" + projectId;
        int limit = properties.getRateLimit().getRpmPerProject();
        long nowMs = System.currentTimeMillis();
        String uniqueReq = nowMs + "-" + UUID.randomUUID().toString().substring(0, 8);
        Long result = redisTemplate.execute(
            SLIDING_WINDOW_RPM_SCRIPT,
            Collections.singletonList(key),
            String.valueOf(nowMs),
            "60000",
            String.valueOf(limit),
            uniqueReq
        );
        boolean allowed = Long.valueOf(1L).equals(result);
        if (!allowed) {
            log.warn("[RedisRateLimiter] Sliding-window RPM limit exceeded for projectId={} (limit={}/min)", projectId, limit);
        }
        return allowed;
    }

    public boolean tryAcquireConcurrencySlot(Long projectId, Long runId, long leaseToken, int maxConcurrentRuns) {
        String key = "agentflow:quota:concurrent:" + projectId;
        long nowMs = System.currentTimeMillis();
        long ttlMs = properties.getRateLimit().getConcurrencySlotTtlSeconds() * 1000L;
        Long result = redisTemplate.execute(
            ACQUIRE_SLOT_SCRIPT,
            List.of(key),
            String.valueOf(nowMs),
            String.valueOf(nowMs + ttlMs),
            String.valueOf(maxConcurrentRuns),
            slotMember(runId, leaseToken)
        );
        boolean acquired = Long.valueOf(1L).equals(result);
        if (!acquired) {
            log.info("[RedisRateLimiter] Concurrency quota full or generation occupied for projectId={} runId={} token={} (max={})",
                projectId, runId, leaseToken, maxConcurrentRuns);
        }
        return acquired;
    }

    public boolean renewConcurrencySlot(Long projectId, Long runId, long leaseToken) {
        String key = "agentflow:quota:concurrent:" + projectId;
        long nowMs = System.currentTimeMillis();
        long ttlMs = properties.getRateLimit().getConcurrencySlotTtlSeconds() * 1000L;
        Long result = redisTemplate.execute(
            RENEW_SLOT_SCRIPT,
            List.of(key),
            String.valueOf(nowMs),
            String.valueOf(nowMs + ttlMs),
            slotMember(runId, leaseToken)
        );
        return Long.valueOf(1L).equals(result);
    }

    public void releaseConcurrencySlot(Long projectId, Long runId, long leaseToken) {
        String key = "agentflow:quota:concurrent:" + projectId;
        redisTemplate.opsForZSet().remove(key, slotMember(runId, leaseToken));
    }
}
