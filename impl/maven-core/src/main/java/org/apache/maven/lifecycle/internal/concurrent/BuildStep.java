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

import java.time.Instant;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Queue;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArraySet;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Stream;

import org.apache.maven.api.Lifecycle;
import org.apache.maven.api.annotations.Nonnull;
import org.apache.maven.api.annotations.Nullable;
import org.apache.maven.plugin.MojoExecution;
import org.apache.maven.project.MavenProject;

public class BuildStep {
    public static final int CREATED = 0;
    public static final int PLANNING = 1;
    public static final int SCHEDULED = 2;
    public static final int EXECUTED = 3;
    public static final int FAILED = 4;
    public static final int SKIPPED = 5;

    public static final String PLAN = "$plan$";
    public static final String SETUP = "$setup$";
    public static final String TEARDOWN = "$teardown$";

    @Nonnull
    final MavenProject project;

    @Nonnull
    final String name;

    @Nullable
    final Lifecycle.Phase phase;

    /**
     * Logical execution segment this step belongs to. Tasks separated by a
     * state-invalidating boundary (clean) must not share steps, while tasks in
     * the same segment preserve existing merge and deduplication behavior.
     */
    final int generation;

    final Map<Integer, Map<String, MojoExecution>> mojos = new TreeMap<>();
    final Collection<BuildStep> predecessors = new HashSet<>();
    final Collection<BuildStep> successors = new CopyOnWriteArraySet<>();
    final AtomicInteger status = new AtomicInteger();
    final AtomicBoolean skip = new AtomicBoolean();
    volatile Throwable exception;

    volatile long weight;
    volatile Instant startTime;
    volatile Instant endTime;
    /**
     * Count of predecessors not yet in a terminal state (EXECUTED/FAILED/SKIPPED).
     * <p>
     * Starts at {@code NOT_INITIALIZED} as a sentinel. {@link BuildPlan#initReadyQueue}
     * atomically adds {@code (realPendingCount - NOT_INITIALIZED)} so that any
     * {@code notifySuccessors} decrements that raced before initialization are not lost.
     * After initialization the counter holds the true pending count; zero means ready.
     */
    static final int NOT_INITIALIZED = Integer.MIN_VALUE / 2;

    final AtomicInteger pendingPredecessors = new AtomicInteger(NOT_INITIALIZED);

    /**
     * Set to {@code true} by {@link #notifySuccessors} when a predecessor finishes
     * in a non-EXECUTED state (FAILED or SKIPPED).  Allows {@code processStep} to
     * check predecessor outcome in O(1) instead of scanning all predecessors.
     */
    final AtomicBoolean predecessorFailed = new AtomicBoolean();

    /**
     * Projects that have a failed or skipped non-structural step in this step's
     * predecessor closure. A cross-generation ordering edge only propagates a
     * skip to a successor whose own project is affected; an unrelated project's
     * failure must not suppress post-boundary work (for example under fail-at-end).
     */
    final Set<MavenProject> failedProjects = ConcurrentHashMap.newKeySet();

    /**
     * Predecessors that only order a previous generation before a next-generation
     * source. These edges still wait for the predecessor to finish, but propagate
     * failure only when the successor's own project is in {@link #failedProjects}.
     */
    final Set<BuildStep> generationPredecessors = ConcurrentHashMap.newKeySet();

    /**
     * Cross-project clean-boundary barrier predecessors that may be elided only
     * when a required reactor-plugin readiness dependency would otherwise close
     * a cycle through the clean boundary. Every elision is recorded on the plan.
     */
    final Set<BuildStep> cleanBarrierPredecessors = ConcurrentHashMap.newKeySet();

    public BuildStep(String name, MavenProject project, Lifecycle.Phase phase) {
        this(name, project, phase, 0);
    }

    BuildStep(String name, MavenProject project, Lifecycle.Phase phase, int generation) {
        this.name = Objects.requireNonNull(name, "name cannot be null");
        this.project = Objects.requireNonNull(project, "project cannot be null");
        this.phase = phase;
        this.generation = generation;
    }

    public boolean isCreated() {
        return status.get() == CREATED;
    }

    public boolean isDone() {
        int state = status.get();
        return state == EXECUTED || state == FAILED || state == SKIPPED;
    }

    public Stream<BuildStep> allPredecessors() {
        return preds(new HashSet<>()).stream();
    }

    private Set<BuildStep> preds(Set<BuildStep> preds) {
        if (preds.add(this)) {
            this.predecessors.forEach(n -> n.preds(preds));
        }
        return preds;
    }

    public boolean isSuccessorOf(BuildStep step) {
        return isSuccessorOf(new HashSet<>(), step);
    }

    private boolean isSuccessorOf(Set<BuildStep> visited, BuildStep step) {
        if (this == step) {
            return true;
        } else if (visited.add(this)) {
            return this.predecessors.stream().anyMatch(n -> n.isSuccessorOf(visited, step));
        } else {
            return false;
        }
    }

    public void skip() {
        skip.set(true);
        mojos.clear();
    }

    public void addMojo(MojoExecution mojo, int priority) {
        if (!skip.get()) {
            mojos.computeIfAbsent(priority, k -> new LinkedHashMap<>())
                    .put(mojo.getGoal() + ":" + mojo.getExecutionId(), mojo);
        }
    }

    public void executeAfter(BuildStep stepToExecuteBefore) {
        if (!isSuccessorOf(stepToExecuteBefore) && !stepToExecuteBefore.isSuccessorOf(this)) {
            executeAfterUnchecked(stepToExecuteBefore);
        }
    }

    /**
     * Links this step to execute after {@code stepToExecuteBefore} without the
     * O(graph-size) cycle/redundancy check.  Safe to use during plan construction
     * where the graph structure guarantees acyclicity (lifecycle phase ordering,
     * validated reactor dependency order).
     */
    void executeAfterUnchecked(BuildStep stepToExecuteBefore) {
        boolean isNew = predecessors.add(stepToExecuteBefore);
        stepToExecuteBefore.successors.add(this);
        if (isNew && pendingPredecessors.get() > NOT_INITIALIZED && !stepToExecuteBefore.isDone()) {
            pendingPredecessors.incrementAndGet();
        }
    }

    /**
     * Link a cross-generation ordering edge. Unlike ordinary lifecycle edges, a
     * failure in an unrelated project does not skip the successor.
     */
    void executeAfterGenerationBoundary(BuildStep stepToExecuteBefore) {
        executeAfterUnchecked(stepToExecuteBefore);
        generationPredecessors.add(stepToExecuteBefore);
    }

    /**
     * Removes a previously added predecessor edge from this step to
     * {@code predecessor}, including any generation-boundary and clean-barrier
     * classification. The caller is responsible for ready-queue accounting.
     */
    boolean removePredecessorEdge(BuildStep predecessor) {
        boolean removed = predecessors.remove(predecessor);
        predecessor.successors.remove(this);
        generationPredecessors.remove(predecessor);
        cleanBarrierPredecessors.remove(predecessor);
        return removed;
    }

    public void executeBefore(BuildStep stepToExecuteAfter) {
        stepToExecuteAfter.executeAfter(this);
    }

    void executeBeforeUnchecked(BuildStep stepToExecuteAfter) {
        stepToExecuteAfter.executeAfterUnchecked(this);
    }

    /**
     * Notifies successors that this step is done. For each successor whose
     * {@code pendingPredecessors} counter drops to zero, it is enqueued in
     * {@code readyQueue} for immediate processing.
     * <p>
     * Call this method exactly once, immediately after this step transitions to a
     * terminal state (EXECUTED, FAILED or SKIPPED).
     * <p>
     * Thread-safety: safe to call from any thread; {@code pendingPredecessors} is
     * decremented atomically and {@code successors} is a {@link CopyOnWriteArraySet}
     * that tolerates concurrent iteration.
     */
    void notifySuccessors(Queue<BuildStep> readyQueue) {
        int stepStatus = status.get();
        boolean failed = stepStatus != EXECUTED;
        if (failed) {
            if (stepStatus == FAILED || hasExecutions()) {
                failedProjects.add(project);
            }
            for (BuildStep predecessor : predecessors) {
                failedProjects.addAll(predecessor.failedProjects);
            }
        }
        for (BuildStep successor : successors) {
            if (failed
                    && (!successor.generationPredecessors.contains(this)
                            || failedProjects.contains(successor.project))) {
                successor.predecessorFailed.set(true);
            }
            if (successor.pendingPredecessors.decrementAndGet() == 0 && successor.isCreated()) {
                readyQueue.add(successor);
            }
        }
    }

    public Stream<MojoExecution> executions() {
        return mojos.values().stream().flatMap(m -> m.values().stream());
    }

    /**
     * Indicates whether executing this step performs any actual work.
     * Steps without mojo executions are pure ordering nodes: this is the case for the
     * {@code before:} and {@code after:} steps of a phase, and for every phase that lies
     * outside the scope of the tasks the user requested.
     */
    public boolean hasExecutions() {
        return !mojos.isEmpty();
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (o == null || getClass() != o.getClass()) {
            return false;
        }
        BuildStep that = (BuildStep) o;
        return generation == that.generation
                && Objects.equals(project, that.project)
                && Objects.equals(name, that.name);
    }

    @Override
    public int hashCode() {
        return Objects.hash(project, name, generation);
    }

    String stepId() {
        String id = project.getGroupId() + ":" + project.getArtifactId() + "/" + name;
        return generation == 0 ? id : id + "#" + generation;
    }

    @Override
    public String toString() {
        return "BuildStep[" + "project="
                + project.getGroupId() + ":" + project.getArtifactId() + ", phase="
                + name + ']';
    }
}
