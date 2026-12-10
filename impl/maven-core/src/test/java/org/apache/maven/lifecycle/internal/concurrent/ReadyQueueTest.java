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

import java.util.LinkedList;
import java.util.Queue;

import org.apache.maven.project.MavenProject;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ReadyQueueTest {

    private MavenProject project;
    private Queue<BuildStep> readyQueue;

    @BeforeEach
    void setUp() {
        project = new MavenProject();
        readyQueue = new LinkedList<>();
    }

    private BuildStep step(String name) {
        return new BuildStep(name, project, null);
    }

    @Test
    void initReadyQueueSeedsStepsWithNoPendingPredecessors() {
        BuildStep a = step("a");
        BuildStep b = step("b");
        a.executeAfterUnchecked(b);

        BuildPlan plan = new BuildPlan();
        plan.addProject(project, new java.util.LinkedHashMap<>());
        plan.addStep(project, "a", a);
        plan.addStep(project, "b", b);

        plan.initReadyQueue(readyQueue);

        assertEquals(1, readyQueue.size());
        assertEquals(b, readyQueue.poll());
    }

    @Test
    void notifySuccessorsEnqueuesReadyStep() {
        BuildStep a = step("a");
        BuildStep b = step("b");
        b.executeAfterUnchecked(a);

        BuildPlan plan = new BuildPlan();
        plan.addProject(project, new java.util.LinkedHashMap<>());
        plan.addStep(project, "a", a);
        plan.addStep(project, "b", b);
        plan.initReadyQueue(readyQueue);

        readyQueue.clear();
        a.status.set(BuildStep.EXECUTED);
        a.notifySuccessors(readyQueue);

        assertEquals(1, readyQueue.size());
        assertEquals(b, readyQueue.poll());
    }

    @Test
    void notifySuccessorsDoesNotEnqueueStepWithRemainingPredecessors() {
        BuildStep a = step("a");
        BuildStep b = step("b");
        BuildStep c = step("c");
        c.executeAfterUnchecked(a);
        c.executeAfterUnchecked(b);

        BuildPlan plan = new BuildPlan();
        plan.addProject(project, new java.util.LinkedHashMap<>());
        plan.addStep(project, "a", a);
        plan.addStep(project, "b", b);
        plan.addStep(project, "c", c);
        plan.initReadyQueue(readyQueue);

        readyQueue.clear();
        a.status.set(BuildStep.EXECUTED);
        a.notifySuccessors(readyQueue);

        assertTrue(readyQueue.isEmpty());

        b.status.set(BuildStep.EXECUTED);
        b.notifySuccessors(readyQueue);

        assertEquals(1, readyQueue.size());
        assertEquals(c, readyQueue.poll());
    }

    @Test
    void sentinelArithmeticHandlesEarlyNotifyBeforeInit() {
        BuildStep a = step("a");
        BuildStep b = step("b");
        b.executeAfterUnchecked(a);

        a.status.set(BuildStep.EXECUTED);
        a.notifySuccessors(readyQueue);

        assertTrue(readyQueue.isEmpty(), "should not enqueue before initReadyQueue");

        BuildPlan plan = new BuildPlan();
        plan.addProject(project, new java.util.LinkedHashMap<>());
        plan.addStep(project, "a", a);
        plan.addStep(project, "b", b);
        plan.initReadyQueue(readyQueue);

        assertEquals(1, readyQueue.size());
        assertEquals(b, readyQueue.poll());
    }

    @Test
    void initReadyQueueIsIdempotent() {
        BuildStep a = step("a");
        BuildStep b = step("b");
        b.executeAfterUnchecked(a);

        BuildPlan plan = new BuildPlan();
        plan.addProject(project, new java.util.LinkedHashMap<>());
        plan.addStep(project, "a", a);
        plan.addStep(project, "b", b);
        plan.initReadyQueue(readyQueue);

        readyQueue.clear();
        plan.initReadyQueue(readyQueue);

        assertTrue(readyQueue.isEmpty(), "second initReadyQueue should not re-enqueue already-initialized steps");
        assertEquals(1, b.pendingPredecessors.get(), "counter should be unchanged");
    }

    @Test
    void predecessorFailedPropagatedOnFailure() {
        BuildStep a = step("a");
        BuildStep b = step("b");
        b.executeAfterUnchecked(a);

        BuildPlan plan = new BuildPlan();
        plan.addProject(project, new java.util.LinkedHashMap<>());
        plan.addStep(project, "a", a);
        plan.addStep(project, "b", b);
        plan.initReadyQueue(readyQueue);

        readyQueue.clear();
        a.status.set(BuildStep.FAILED);
        a.notifySuccessors(readyQueue);

        assertTrue(b.predecessorFailed.get());
    }

    @Test
    void predecessorFailedNotSetOnSuccess() {
        BuildStep a = step("a");
        BuildStep b = step("b");
        b.executeAfterUnchecked(a);

        BuildPlan plan = new BuildPlan();
        plan.addProject(project, new java.util.LinkedHashMap<>());
        plan.addStep(project, "a", a);
        plan.addStep(project, "b", b);
        plan.initReadyQueue(readyQueue);

        readyQueue.clear();
        a.status.set(BuildStep.EXECUTED);
        a.notifySuccessors(readyQueue);

        assertFalse(b.predecessorFailed.get());
    }

    @Test
    void predecessorFailedPropagatedOnSkip() {
        BuildStep a = step("a");
        BuildStep b = step("b");
        b.executeAfterUnchecked(a);

        BuildPlan plan = new BuildPlan();
        plan.addProject(project, new java.util.LinkedHashMap<>());
        plan.addStep(project, "a", a);
        plan.addStep(project, "b", b);
        plan.initReadyQueue(readyQueue);

        readyQueue.clear();
        a.status.set(BuildStep.SKIPPED);
        a.notifySuccessors(readyQueue);

        assertTrue(b.predecessorFailed.get());
    }

    /**
     * Reproduces a race between {@code initReadyQueue} and {@code notifySuccessors}.
     *
     * <p>When a predecessor transitions to a terminal state, there is a window
     * between setting its status ({@code isDone()} returns {@code true}) and
     * calling {@code notifySuccessors} (which decrements the successor's counter).
     * If {@code initReadyQueue} runs in that window, it sees the predecessor as
     * done and excludes it from {@code pending}. The late {@code notifySuccessors}
     * then decrements the counter again, making it too low. The successor gets
     * enqueued before all predecessors are actually done.
     *
     * <p>This race causes modules to compile before their dependencies are built,
     * producing "Unresolved reference" errors and spurious downloads of reactor
     * artifacts from remote repositories.
     */
    @Test
    void initReadyQueueRaceWithLateNotifySuccessors() {
        BuildStep p1 = step("p1");
        BuildStep p2 = step("p2");
        BuildStep s = step("s");
        s.executeAfterUnchecked(p1);
        s.executeAfterUnchecked(p2);

        // P1 is done but notifySuccessors hasn't been called yet.
        // This simulates the window between status.compareAndSet(SCHEDULED, EXECUTED)
        // and the subsequent notifySuccessors call in executeStep.
        p1.status.set(BuildStep.EXECUTED);

        BuildPlan plan = new BuildPlan();
        plan.addProject(project, new java.util.LinkedHashMap<>());
        plan.addStep(project, "p1", p1);
        plan.addStep(project, "p2", p2);
        plan.addStep(project, "s", s);
        plan.initReadyQueue(readyQueue);

        // S must NOT be in the queue — P2 is not done
        assertFalse(readyQueue.contains(s), "S must not be enqueued when P2 is not done");

        // P1's late notifySuccessors fires
        p1.notifySuccessors(readyQueue);

        // S must STILL not be in the queue — P2 is not done
        assertFalse(readyQueue.contains(s), "S must not be enqueued after P1 notifies — P2 is still not done");

        // Only when P2 also completes should S be enqueued
        p2.status.set(BuildStep.EXECUTED);
        p2.notifySuccessors(readyQueue);
        assertTrue(readyQueue.contains(s), "S must be enqueued after both predecessors complete");
    }

    @Test
    void notifySuccessorsSkipsAlreadyScheduledStep() {
        BuildStep a = step("a");
        BuildStep b = step("b");
        b.executeAfterUnchecked(a);

        BuildPlan plan = new BuildPlan();
        plan.addProject(project, new java.util.LinkedHashMap<>());
        plan.addStep(project, "a", a);
        plan.addStep(project, "b", b);
        plan.initReadyQueue(readyQueue);

        readyQueue.clear();
        b.status.set(BuildStep.SCHEDULED);
        a.status.set(BuildStep.EXECUTED);
        a.notifySuccessors(readyQueue);

        assertNull(readyQueue.poll(), "already-scheduled step should not be re-enqueued");
    }
}
