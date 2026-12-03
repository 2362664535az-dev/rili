package cn.agentflow.core.service;

import cn.agentflow.core.entity.AfScheduleTask;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.*;

/**
 * Validates schedule task dependencies with Kahn's topological sort algorithm
 * to strictly prevent cyclic dependencies (deadlocks) in the shared calendar.
 */
@Component
@RequiredArgsConstructor
public class DagValidator {

    private final ObjectMapper objectMapper;

    public List<Long> parseDependsOn(String dependsOnJson) {
        if (dependsOnJson == null || dependsOnJson.isBlank()) {
            return Collections.emptyList();
        }
        try {
            List<Long> ids = objectMapper.readValue(dependsOnJson, new TypeReference<>() {});
            return ids == null ? Collections.emptyList() : ids;
        } catch (Exception e) {
            return Collections.emptyList();
        }
    }

    public String toJson(List<Long> dependsOnTaskIds) {
        if (dependsOnTaskIds == null || dependsOnTaskIds.isEmpty()) {
            return "[]";
        }
        try {
            return objectMapper.writeValueAsString(dependsOnTaskIds.stream().distinct().toList());
        } catch (Exception e) {
            throw new IllegalArgumentException("Invalid dependsOnTaskIds", e);
        }
    }

    /**
     * Validates that adding/updating {@code targetTaskId -> newDependsOn} creates no cycle
     * and that every dependency exists in the same project.
     */
    public void validateNoCycle(List<AfScheduleTask> projectTasks, Long targetTaskId, List<Long> newDependsOn) {
        if (newDependsOn == null || newDependsOn.isEmpty()) {
            return;
        }

        Map<Long, List<Long>> depsMap = new HashMap<>();
        for (AfScheduleTask t : projectTasks) {
            depsMap.put(t.getId(), new ArrayList<>(parseDependsOn(t.getDependsOnJson())));
        }

        for (Long depId : newDependsOn) {
            if (Objects.equals(depId, targetTaskId)) {
                throw new IllegalArgumentException("任务不能依赖自身 (taskId=" + targetTaskId + ")");
            }
            if (!depsMap.containsKey(depId)) {
                throw new IllegalArgumentException("前置依赖任务不存在或不属于当前项目: taskId=" + depId);
            }
        }

        long virtualId = targetTaskId != null ? targetTaskId : -1L;
        depsMap.put(virtualId, new ArrayList<>(newDependsOn));

        // Kahn's algorithm: edge depId -> taskId (dep must finish before task)
        Map<Long, Integer> inDegree = new HashMap<>();
        Map<Long, List<Long>> adj = new HashMap<>();
        for (Long node : depsMap.keySet()) {
            inDegree.put(node, 0);
            adj.put(node, new ArrayList<>());
        }
        for (Map.Entry<Long, List<Long>> entry : depsMap.entrySet()) {
            Long taskNode = entry.getKey();
            for (Long dep : entry.getValue()) {
                if (adj.containsKey(dep)) {
                    adj.get(dep).add(taskNode);
                    inDegree.merge(taskNode, 1, Integer::sum);
                }
            }
        }

        Deque<Long> queue = new ArrayDeque<>();
        for (Map.Entry<Long, Integer> entry : inDegree.entrySet()) {
            if (entry.getValue() == 0) {
                queue.add(entry.getKey());
            }
        }

        int visited = 0;
        while (!queue.isEmpty()) {
            Long cur = queue.poll();
            visited++;
            for (Long next : adj.getOrDefault(cur, Collections.emptyList())) {
                int remaining = inDegree.merge(next, -1, Integer::sum);
                if (remaining == 0) {
                    queue.add(next);
                }
            }
        }

        if (visited < depsMap.size()) {
            throw new IllegalArgumentException("检测到循环依赖（DAG 环检测失败），请检查前置任务配置");
        }
    }
}
