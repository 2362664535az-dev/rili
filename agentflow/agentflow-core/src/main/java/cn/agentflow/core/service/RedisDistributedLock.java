package cn.agentflow.core.service;

import jakarta.annotation.PreDestroy;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.Collections;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

/**
 * Distributed lock backed by Redis SET NX PX + Lua atomic compare-and-renew watchdog
 * + Lua atomic compare-and-delete unlock.
 * Prevents lock expiry during slow Git operations while ensuring crashed holders expire cleanly.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class RedisDistributedLock {

    private final StringRedisTemplate redisTemplate;

    private final ScheduledExecutorService watchdogExecutor = Executors.newScheduledThreadPool(2, r -> {
        Thread t = new Thread(r, "af-redis-lock-watchdog");
        t.setDaemon(true);
        return t;
    });

    private static final DefaultRedisScript<Long> UNLOCK_SCRIPT = new DefaultRedisScript<>(
        "if redis.call('GET', KEYS[1]) == ARGV[1] then " +
        "  return redis.call('DEL', KEYS[1]) " +
        "else " +
        "  return 0 " +
        "end",
        Long.class
    );

    private static final DefaultRedisScript<Long> RENEW_SCRIPT = new DefaultRedisScript<>(
        "if redis.call('GET', KEYS[1]) == ARGV[1] then " +
        "  return redis.call('PEXPIRE', KEYS[1], tonumber(ARGV[2])) " +
        "else " +
        "  return 0 " +
        "end",
        Long.class
    );

    public <T> T executeWithLock(String lockKey, Duration leaseTime, Duration waitTimeout, Supplier<T> action) {
        String token = UUID.randomUUID().toString();
        long deadline = System.currentTimeMillis() + waitTimeout.toMillis();
        boolean acquired = false;

        while (System.currentTimeMillis() < deadline) {
            Boolean ok = redisTemplate.opsForValue().setIfAbsent(lockKey, token, leaseTime);
            if (Boolean.TRUE.equals(ok)) {
                acquired = true;
                break;
            }
            try {
                Thread.sleep(50);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException("等待分布式锁被中断: " + lockKey, e);
            }
        }

        if (!acquired) {
            throw new IllegalStateException("获取分布式仓库锁超时，请稍后重试: " + lockKey);
        }

        long leaseMs = Math.max(3000L, leaseTime.toMillis());
        long renewPeriodMs = Math.max(1000L, leaseMs / 3L);
        ScheduledFuture<?> watchdog = watchdogExecutor.scheduleAtFixedRate(() -> {
            try {
                Long renewed = redisTemplate.execute(
                    RENEW_SCRIPT,
                    Collections.singletonList(lockKey),
                    token,
                    String.valueOf(leaseMs)
                );
                if (!Long.valueOf(1L).equals(renewed)) {
                    log.warn("[RedisLock] Watchdog renewal stopped (lock lost or released): {}", lockKey);
                }
            } catch (Exception e) {
                log.warn("[RedisLock] Watchdog renewal error for {}: {}", lockKey, e.getMessage());
            }
        }, renewPeriodMs, renewPeriodMs, TimeUnit.MILLISECONDS);

        try {
            return action.get();
        } finally {
            watchdog.cancel(false);
            try {
                redisTemplate.execute(UNLOCK_SCRIPT, Collections.singletonList(lockKey), token);
            } catch (Exception e) {
                log.warn("[RedisLock] Failed unlocking {}: {}", lockKey, e.getMessage());
            }
        }
    }

    @PreDestroy
    public void shutdown() {
        watchdogExecutor.shutdownNow();
    }
}
