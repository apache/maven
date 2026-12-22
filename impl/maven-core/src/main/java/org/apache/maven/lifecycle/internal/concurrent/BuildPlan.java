/*
 * Licensed to the Apache Software Foundation (ASF) under one
 * or more contributor license agreements.  See the NOTICE file
 * distributed with this work for additional information
 * regarding copyright ownership.  The ASF licenses this file
 * to you under the Apache License, Version 2.0 (the
 * "License"); you may not use this file except in compliance
 * with the License.  You may obtain a copy of the License at
 *
 *   http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing,
 * software distributed under the License is distributed on an
 * "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY
 * KIND, either express or implied.  See the License for the
 * specific language governing permissions and limitations
 * under the License.
 */
package org.apache.maven.lifecycle.internal.concurrent;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Optional;
import java.util.Queue;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.apache.maven.plugin.MojoExecution;
import org.apache.maven.project.MavenProject;

public class BuildPlan {

    private final Map<MavenProject, Map<String, List<BuildStep>>> plan = new LinkedHashMap<>();
    private final Map<MavenProject, List<MavenProject>> projects;
    private final Map<String, String> aliases = new HashMap<>();
    private volatile Set<String> duplicateIds;
    private volatile List<BuildStep> sortedNodes;

    BuildPlan() {
        this.projects = null;
    }

    public BuildPlan(Map<MavenProject, List<MavenProject>> projects) {
        this.projects = projects;
    }

    public Map<MavenProject, List<MavenProject>> getAllProjects() {
        return projects;
    }

    public Map<String, String> aliases() {
        return aliases;
    }

    public Stream<MavenProject> projects() {
        return plan.keySet().stream();
    }

    public void addProject(MavenProject project, Map<String, BuildStep> steps) {
        Map<String, List<BuildStep>> occurrences = new LinkedHashMap<>();
        steps.forEach((name, step) -> occurrences.put(name, new ArrayList<>(List.of(step))));
        plan.put(project, occurrences);
    }

    public void addStep(MavenProject project, String name, BuildStep step) {
        // an aggregating segment only plans the top-level project; create the entry lazily for other projects
        Map<String, List<BuildStep>> steps = plan.computeIfAbsent(project, p -> new LinkedHashMap<>());
        List<BuildStep> occurrences = steps.computeIfAbsent(name, k -> new ArrayList<>());
        for (int i = 0; i < occurrences.size(); i++) {
            if (occurrences.get(i).equals(step)) {
                occurrences.set(i, step);
                invalidateOrdering();
                return;
            }
        }
        occurrences.add(step);
        invalidateOrdering();
    }

    void invalidateOrdering() {
        sortedNodes = null;
    }

    public Stream<BuildStep> allSteps() {
        return plan.values().stream().flatMap(m -> m.values().stream()).flatMap(List::stream);
    }

    public Stream<BuildStep> steps(MavenProject project) {
        return Optional.ofNullable(plan.get(project))
                .map(m -> m.values().stream().flatMap(List::stream))
                .orElse(Stream.empty());
    }

    List<BuildStep> steps(MavenProject project, String name) {
        Map<String, List<BuildStep>> steps = plan.get(project);
        if (steps == null) {
            return List.of();
        }
        return steps.getOrDefault(name, List.of());
    }

    public Optional<BuildStep> step(MavenProject project, String name) {
        return steps(project, name).stream().findFirst();
    }

    Optional<BuildStep> step(MavenProject project, String name, int generation) {
        return steps(project, name).stream()
                .filter(step -> step.generation == generation)
                .findFirst();
    }

    public BuildStep requiredStep(MavenProject project, String name) {
        return step(project, name).orElseThrow(() -> new NoSuchElementException("Step " + name + " not found"));
    }

    BuildStep requiredStep(MavenProject project, String name, int generation) {
        return step(project, name, generation)
                .orElseThrow(
                        () -> new NoSuchElementException("Step " + name + " not found for generation " + generation));
    }

    // add a follow-up plan to this one
    public void then(BuildPlan step) {
        step.plan.forEach((project, addSteps) -> {
            Map<String, List<BuildStep>> org = plan.computeIfAbsent(project, p -> new LinkedHashMap<>());
            if (addSteps.containsKey(BuildStep.PLAN)) {
                mergeForkPlan(org, addSteps);
            } else {
                Map<Integer, Map<String, List<BuildStep>>> byGeneration = new TreeMap<>();
                addSteps.forEach((name, occurrences) -> occurrences.forEach(node -> byGeneration
                        .computeIfAbsent(node.generation, g -> new LinkedHashMap<>())
                        .computeIfAbsent(name, k -> new ArrayList<>())
                        .add(node)));
                byGeneration.forEach((generation, steps) -> mergeGeneration(org, steps, generation));
            }
        });
        aliases.putAll(step.aliases);
        invalidateOrdering();
    }

    private void mergeGeneration(Map<String, List<BuildStep>> org, Map<String, List<BuildStep>> add, int generation) {
        boolean hasGeneration =
                org.values().stream().flatMap(List::stream).anyMatch(step -> step.generation == generation);
        if (hasGeneration) {
            mergeSameGeneration(org, add, generation);
        } else {
            mergeNewGeneration(org, add, generation);
        }
    }

    private void mergeNewGeneration(
            Map<String, List<BuildStep>> org, Map<String, List<BuildStep>> add, int generation) {
        List<BuildStep> priorSinks = plan.values().stream()
                .flatMap(m -> m.values().stream())
                .flatMap(List::stream)
                .filter(step -> step.generation < generation && !step.skip.get())
                .filter(step -> step.successors.stream()
                        .noneMatch(successor -> successor.project == step.project
                                && successor.generation < generation
                                && !successor.skip.get()))
                .toList();
        List<BuildStep> newSources = add.values().stream()
                .flatMap(List::stream)
                .filter(step -> !step.skip.get())
                .filter(step -> step.predecessors.stream()
                        .noneMatch(predecessor -> predecessor.project == step.project
                                && predecessor.generation == generation
                                && !predecessor.skip.get()))
                .toList();

        for (BuildStep source : newSources) {
            Set<MavenProject> affectedProjects = affectedProjects(source.project);
            priorSinks.stream()
                    .filter(sink -> affectedProjects.contains(sink.project))
                    .forEach(source::executeAfterGenerationBoundary);
        }

        add.forEach((name, occurrences) ->
                org.computeIfAbsent(name, k -> new ArrayList<>()).addAll(occurrences));
    }

    /**
     * Returns the project itself plus all reactor projects that transitively depend on it.
     * A boundary such as clean deletes this project's outputs, so downstream projects must
     * finish consuming the previous generation before the boundary starts.
     */
    private Set<MavenProject> affectedProjects(MavenProject project) {
        Set<MavenProject> affected = new HashSet<>();
        affected.add(project);
        if (projects == null) {
            return affected;
        }
        Map<MavenProject, Set<MavenProject>> dependents = new HashMap<>();
        projects.forEach((dependent, upstreams) -> {
            if (upstreams == null) {
                return;
            }
            for (MavenProject upstream : upstreams) {
                dependents.computeIfAbsent(upstream, key -> new HashSet<>()).add(dependent);
            }
        });
        ArrayDeque<MavenProject> queue = new ArrayDeque<>();
        queue.add(project);
        while (!queue.isEmpty()) {
            MavenProject current = queue.removeFirst();
            for (MavenProject dependent : dependents.getOrDefault(current, Set.of())) {
                if (affected.add(dependent)) {
                    queue.add(dependent);
                }
            }
        }
        return affected;
    }

    private void mergeSameGeneration(
            Map<String, List<BuildStep>> org, Map<String, List<BuildStep>> add, int generation) {
        // Track which steps of the current generation are skipped before the merge
        Set<String> skippedInOrg = org.values().stream()
                .flatMap(List::stream)
                .filter(step -> step.generation == generation && step.skip.get())
                .map(step -> step.name)
                .collect(Collectors.toSet());

        List<BuildStep> generationSteps = org.values().stream()
                .flatMap(List::stream)
                .filter(step -> step.generation == generation)
                .toList();

        // The "active frontier" consists of non-skipped steps that have at least one
        // skipped same-project successor. This is the boundary between the active and
        // skipped regions — the right insertion point for new non-lifecycle steps
        // (e.g., aggregator goals). Using the frontier avoids creating transitive
        // dependencies on all lifecycle phases through wrapper steps like after:ALL.
        List<BuildStep> activeFrontier = generationSteps.stream()
                .filter(b -> !b.skip.get())
                .filter(b -> b.successors.stream()
                        .anyMatch(s -> s.project == b.project && s.generation == generation && s.skip.get()))
                .toList();
        if (activeFrontier.isEmpty()) {
            activeFrontier = generationSteps.stream()
                    .filter(b -> !b.skip.get())
                    .filter(b -> b.successors.isEmpty())
                    .toList();
        }

        // Chain truly new steps (not in org at all) after the active frontier
        List<BuildStep> insertionPoints = activeFrontier;
        List<BuildStep> firsts = add.values().stream()
                .flatMap(List::stream)
                .filter(b -> b.predecessors.isEmpty())
                .toList();
        firsts.stream()
                .filter(addNode -> !hasStep(org, addNode.name, generation))
                .forEach(addNode -> insertionPoints.forEach(addNode::executeAfter));

        // Merge all steps by name within this generation
        add.forEach((name, occurrences) -> {
            List<BuildStep> orgOccurrences = org.computeIfAbsent(name, k -> new ArrayList<>());
            for (BuildStep node : occurrences) {
                BuildStep existing = orgOccurrences.stream()
                        .filter(step -> step.generation == generation)
                        .findFirst()
                        .orElse(null);
                if (existing != null) {
                    merge(existing, node);
                } else {
                    orgOccurrences.add(node);
                }
            }
        });

        // Chain newly-activated entry points after non-lifecycle goal steps.
        // When a follow-up plan un-skips phases beyond the existing plan, those
        // newly-active phases must wait for any non-lifecycle steps (e.g., aggregator
        // goals) that were inserted at the frontier.
        List<BuildStep> goalLasts = stepsOfGeneration(org, generation).stream()
                .filter(b -> b.successors.stream().noneMatch(s -> s.project == b.project))
                .filter(b -> !b.skip.get())
                .filter(b -> b.phase == null)
                .toList();
        if (!goalLasts.isEmpty()) {
            stepsOfGeneration(org, generation).stream()
                    .filter(step -> skippedInOrg.contains(step.name))
                    .filter(step -> !step.skip.get())
                    .filter(step -> step.predecessors.stream()
                            .filter(p -> p.project == step.project && p.generation == generation)
                            .allMatch(p -> !skippedInOrg.contains(p.name)))
                    .forEach(step -> goalLasts.forEach(step::executeAfter));
        }
    }

    private void mergeForkPlan(Map<String, List<BuildStep>> org, Map<String, List<BuildStep>> add) {
        // Preserve the original fork-plan composition path: chain new entry points
        // after terminal steps and merge matching occurrences by generation/name.
        List<BuildStep> lasts = org.values().stream()
                .flatMap(List::stream)
                .filter(b -> b.successors.isEmpty())
                .toList();
        List<BuildStep> firsts = add.values().stream()
                .flatMap(List::stream)
                .filter(b -> b.predecessors.isEmpty())
                .toList();
        firsts.stream()
                .filter(addNode -> !hasStep(org, addNode.name, addNode.generation))
                .forEach(addNode -> lasts.forEach(addNode::executeAfter));
        add.forEach((name, occurrences) -> {
            List<BuildStep> orgOccurrences = org.computeIfAbsent(name, k -> new ArrayList<>());
            for (BuildStep node : occurrences) {
                BuildStep existing = orgOccurrences.stream()
                        .filter(step -> step.generation == node.generation)
                        .findFirst()
                        .orElse(null);
                if (existing != null) {
                    merge(existing, node);
                } else {
                    orgOccurrences.add(node);
                }
            }
        });
    }

    private static boolean hasStep(Map<String, List<BuildStep>> steps, String name, int generation) {
        return steps.getOrDefault(name, List.of()).stream().anyMatch(step -> step.generation == generation);
    }

    private static List<BuildStep> stepsOfGeneration(Map<String, List<BuildStep>> steps, int generation) {
        return steps.values().stream()
                .flatMap(List::stream)
                .filter(step -> step.generation == generation)
                .toList();
    }

    private BuildStep merge(BuildStep node1, BuildStep node2) {
        node1.predecessors.addAll(node2.predecessors);
        node1.successors.addAll(node2.successors);
        node2.mojos.forEach((k, v) -> node1.mojos.merge(k, v, this::mergeMojos));
        // Un-skip the surviving step if the merged-in step is active.
        // Without this, plan() silently drops mojos via addMojo()'s skip guard.
        if (!node2.skip.get()) {
            node1.skip.set(false);
        }
        return node1;
    }

    private Map<String, MojoExecution> mergeMojos(Map<String, MojoExecution> l1, Map<String, MojoExecution> l2) {
        l2.forEach(l1::putIfAbsent);
        return l1;
    }

    // gather artifactIds which are not unique so that the respective thread names can be extended with the groupId
    public Set<String> duplicateIds() {
        if (duplicateIds == null) {
            synchronized (this) {
                if (duplicateIds == null) {
                    duplicateIds = projects()
                            .map(MavenProject::getArtifactId)
                            .collect(Collectors.groupingBy(Function.identity(), Collectors.counting()))
                            .entrySet()
                            .stream()
                            .filter(p -> p.getValue() > 1)
                            .map(Map.Entry::getKey)
                            .collect(Collectors.toSet());
                }
            }
        }
        return duplicateIds;
    }

    public List<BuildStep> sortedNodes() {
        if (sortedNodes == null) {
            synchronized (this) {
                if (sortedNodes == null) {
                    List<BuildStep> sortedNodes = new ArrayList<>();
                    Set<BuildStep> visited = new HashSet<>();
                    // Visit each unvisited node
                    allSteps().forEach(node -> visitNode(node, visited, sortedNodes));
                    // Reverse the sorted nodes to get the correct order
                    Collections.reverse(sortedNodes);
                    this.sortedNodes = sortedNodes;
                }
            }
        }
        return sortedNodes;
    }

    // Helper method to visit a node
    private static void visitNode(BuildStep node, Set<BuildStep> visited, List<BuildStep> sortedNodes) {
        if (visited.add(node)) {
            // For each successor of the current node, visit unvisited successors
            node.successors.forEach(successor -> visitNode(successor, visited, sortedNodes));
            sortedNodes.add(node);
        }
    }

    /**
     * Computes critical-path weights for all steps in the plan. When {@code previousTimings}
     * is non-empty, uses actual durations (in millis) from a previous build as step weights;
     * steps not found in the map fall back to 1. When empty, uses graph depth (each step = 1).
     */
    void computeWeights(Map<String, Long> previousTimings) {
        List<BuildStep> sorted = sortedNodes();
        for (int i = sorted.size() - 1; i >= 0; i--) {
            BuildStep step = sorted.get(i);
            long maxSuccessorWeight = 0;
            for (BuildStep successor : step.successors) {
                maxSuccessorWeight = Math.max(maxSuccessorWeight, successor.weight);
            }
            long selfWeight;
            if (previousTimings.isEmpty()) {
                selfWeight = 1;
            } else {
                Long millis = previousTimings.get(step.stepId());
                selfWeight = millis != null ? Math.max(1L, millis) : 1;
            }
            step.weight = selfWeight + maxSuccessorWeight;
        }
    }

    /**
     * Initializes the pending-predecessor counters on every CREATED step in the plan and
     * seeds {@code readyQueue} with the steps that have no pending predecessors (they can
     * run immediately).
     * <p>
     * Called after the plan is fully constructed and again whenever new steps are
     * added by a {@code plan()} invocation (dynamic planning). Idempotent: steps
     * whose counters were already initialized by a prior call are skipped.
     * In-flight (SCHEDULED) steps are left untouched.
     * <p>
     * Counts <em>all</em> predecessors (not just non-done ones) so that the
     * atomic counter correctly handles the race between a predecessor setting its
     * terminal status ({@code isDone() == true}) and calling
     * {@link BuildStep#notifySuccessors}. If only non-done predecessors were
     * counted, a predecessor that is already done but hasn't notified yet would be
     * excluded from the count AND later decrement the counter, making it too low
     * and causing the step to be enqueued before all predecessors complete.
     * <p>
     * Thread-safety: call under the write lock that protects plan mutations.
     *
     * @param readyQueue queue to seed with immediately-runnable steps
     */
    void initReadyQueue(Queue<BuildStep> readyQueue) {
        allSteps().filter(BuildStep::isCreated).forEach(step -> {
            if (step.pendingPredecessors.get() > BuildStep.NOT_INITIALIZED) {
                return;
            }
            int pending = step.predecessors.size();
            int result = step.pendingPredecessors.addAndGet(pending - BuildStep.NOT_INITIALIZED);
            if (result <= 0) {
                readyQueue.add(step);
            }
        });
    }
}
