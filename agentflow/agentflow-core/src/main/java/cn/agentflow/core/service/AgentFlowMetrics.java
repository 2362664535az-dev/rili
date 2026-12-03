package cn.agentflow.core.service;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Micrometer observability facade for AgentFlow execution, fault recovery, and circuit breakers.
 */
@Component
public class AgentFlowMetrics {

    private final Counter runsClaimed;
    private final Counter runsCompleted;
    private final Counter runsCircuitBroken;
    private final Counter leasesReclaimed;
    private final Counter deadLettered;
    private final Timer runDurationTimer;

    private final AtomicInteger activeSandboxes = new AtomicInteger(0);
    private final AtomicLong totalClaimed = new AtomicLong(0);
    private final AtomicLong totalCompleted = new AtomicLong(0);
    private final AtomicLong totalCircuitBroken = new AtomicLong(0);
    private final AtomicLong totalReclaimed = new AtomicLong(0);
    private final AtomicLong totalDeadLetter = new AtomicLong(0);

    public AgentFlowMetrics(ObjectProvider<MeterRegistry> registryProvider) {
        MeterRegistry registry = registryProvider.getIfAvailable();
        if (registry != null) {
            this.runsClaimed = registry.counter("agentflow.runs.claimed");
            this.runsCompleted = registry.counter("agentflow.runs.completed");
            this.runsCircuitBroken = registry.counter("agentflow.runs.circuit_broken");
            this.leasesReclaimed = registry.counter("agentflow.leases.reclaimed");
            this.deadLettered = registry.counter("agentflow.leases.dead_letter");
            this.runDurationTimer = registry.timer("agentflow.runs.duration");
            registry.gauge("agentflow.sandboxes.active", activeSandboxes);
        } else {
            this.runsClaimed = null;
            this.runsCompleted = null;
            this.runsCircuitBroken = null;
            this.leasesReclaimed = null;
            this.deadLettered = null;
            this.runDurationTimer = null;
        }
    }

    public void recordClaimed() {
        totalClaimed.incrementAndGet();
        activeSandboxes.incrementAndGet();
        if (runsClaimed != null) runsClaimed.increment();
    }

    public void recordFinished(long durationMs) {
        activeSandboxes.updateAndGet(v -> Math.max(0, v - 1));
        totalCompleted.incrementAndGet();
        if (runsCompleted != null) runsCompleted.increment();
        if (runDurationTimer != null) runDurationTimer.record(Duration.ofMillis(Math.max(0, durationMs)));
    }

    public void recordCircuitBroken() {
        totalCircuitBroken.incrementAndGet();
        if (runsCircuitBroken != null) runsCircuitBroken.increment();
    }

    public void recordLeaseReclaimed() {
        totalReclaimed.incrementAndGet();
        if (leasesReclaimed != null) leasesReclaimed.increment();
    }

    public void recordDeadLetter() {
        totalDeadLetter.incrementAndGet();
        if (deadLettered != null) deadLettered.increment();
    }

    public Map<String, Object> snapshot() {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("activeSandboxes", activeSandboxes.get());
        map.put("totalClaimed", totalClaimed.get());
        map.put("totalCompleted", totalCompleted.get());
        map.put("totalCircuitBroken", totalCircuitBroken.get());
        map.put("totalLeasesReclaimed", totalReclaimed.get());
        map.put("totalDeadLetter", totalDeadLetter.get());
        return map;
    }
}
