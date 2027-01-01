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

import java.util.LinkedHashMap;
import java.util.Map;

import org.apache.maven.project.MavenProject;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Unit tests for {@link BuildPlan#computeWeights(boolean, Map)}.
 */
class BuildPlanWeightsTest {

    // -------------------------------------------------------------------------
    // Depth-based weights (empty timings)
    // -------------------------------------------------------------------------

    @Test
    void singleStepGetsWeightOne() {
        BuildStep a = step("compile");
        BuildPlan plan = planOf(a);

        plan.computeWeights(true, Map.of());

        assertEquals(1L, a.weight);
    }

    @Test
    void linearChainPropagatesWeightsCorrectly() {
        // a → b → c   (c is last, a is first)
        BuildStep a = step("compile");
        BuildStep b = step("test");
        BuildStep c = step("package");
        link(a, b);
        link(b, c);
        BuildPlan plan = planOf(a, b, c);

        plan.computeWeights(true, Map.of());

        // c has no successors → weight = 1
        // b depends on c → weight = 1 (self) + 1 (c) = 2
        // a depends on b → weight = 1 (self) + 2 (b) = 3
        assertEquals(1L, c.weight);
        assertEquals(2L, b.weight);
        assertEquals(3L, a.weight);
    }

    @Test
    void heavierPathWinsAtBranchPoint() {
        // root → left → leaf
        //      → right  (shorter path)
        BuildStep root = step("root");
        BuildStep left = step("left");
        BuildStep leaf = step("leaf");
        BuildStep right = step("right");
        link(root, left);
        link(left, leaf);
        link(root, right);
        BuildPlan plan = planOf(root, left, leaf, right);

        plan.computeWeights(true, Map.of());

        // leaf: 1, left: 2, right: 1, root: max(2,1)+1 = 3
        assertEquals(1L, leaf.weight);
        assertEquals(2L, left.weight);
        assertEquals(1L, right.weight);
        assertEquals(3L, root.weight);
    }

    @Test
    void disconnectedStepsEachGetWeightOne() {
        BuildStep a = step("compile");
        BuildStep b = step("test");
        BuildPlan plan = planOf(a, b);

        plan.computeWeights(true, Map.of());

        assertEquals(1L, a.weight);
        assertEquals(1L, b.weight);
    }

    // -------------------------------------------------------------------------
    // Timing-based weights (non-empty timings)
    // -------------------------------------------------------------------------

    @Test
    void timingDataIsUsedAsStepWeight() {
        // a → b, with timing: a=50ms, b=200ms
        BuildStep a = step("com.example", "a", "compile");
        BuildStep b = step("com.example", "b", "compile");
        link(a, b);
        BuildPlan plan = planOf(a, b);

        Map<String, Long> timings = Map.of(
                a.stepId(), 50L,
                b.stepId(), 200L);
        plan.computeWeights(true, timings);

        // b: weight = 200 (self, no successor)
        // a: weight = 50 (self) + 200 (b) = 250
        assertEquals(200L, b.weight);
        assertEquals(250L, a.weight);
    }

    @Test
    void missingTimingEntryFallsBackToOne() {
        BuildStep known = step("com.example", "a", "compile");
        BuildStep unknown = step("com.example", "b", "test");
        BuildPlan plan = planOf(known, unknown);

        Map<String, Long> timings = Map.of(known.stepId(), 100L);
        plan.computeWeights(true, timings);

        assertEquals(100L, known.weight);
        assertEquals(1L, unknown.weight); // fallback
    }

    @Test
    void zeroMillisTimingClampedToOne() {
        // A step with 0ms recorded duration should not get weight 0 (would break ordering).
        BuildStep a = step("com.example", "a", "compile");
        BuildPlan plan = planOf(a);

        plan.computeWeights(true, Map.of(a.stepId(), 0L));

        // Math.max(1L, 0L) = 1
        assertEquals(1L, a.weight);
    }

    // -------------------------------------------------------------------------
    // sortedNodes() is weight-ordered after computeWeights()
    // -------------------------------------------------------------------------

    @Test
    void sortedNodesAreOrderedByDescendingWeightAfterComputeWeights() {
        // a(weight=3) → b(weight=2) → c(weight=1)
        BuildStep a = step("compile");
        BuildStep b = step("test");
        BuildStep c = step("package");
        link(a, b);
        link(b, c);
        BuildPlan plan = planOf(a, b, c);

        plan.computeWeights(true, Map.of());

        // After computeWeights(), sortedNodes() must be ordered heaviest-first.
        java.util.List<BuildStep> sorted = plan.sortedNodes();
        assertTrue(sorted.get(0).weight >= sorted.get(1).weight, "First step should have weight >= second");
        assertTrue(sorted.get(1).weight >= sorted.get(2).weight, "Second step should have weight >= third");
        assertEquals(a, sorted.get(0), "Heaviest step (root) must come first");
    }

    // -------------------------------------------------------------------------
    // Single-thread (non-parallel) mode groups steps by project
    // -------------------------------------------------------------------------

    @Test
    void singleThreadGroupsStepsByProjectOrder() {
        // Two independent projects, each with compile → test
        MavenProject projectA = project("com.example", "a");
        MavenProject projectB = project("com.example", "b");
        BuildStep a1 = new BuildStep("compile", projectA, null);
        BuildStep a2 = new BuildStep("test", projectA, null);
        BuildStep b1 = new BuildStep("compile", projectB, null);
        BuildStep b2 = new BuildStep("test", projectB, null);
        link(a1, a2);
        link(b1, b2);
        BuildPlan plan = planOfMulti(
                Map.entry(projectA, java.util.List.of(a1, a2)), Map.entry(projectB, java.util.List.of(b1, b2)));

        plan.computeWeights(false, Map.of());

        java.util.List<BuildStep> sorted = plan.sortedNodes();
        // All steps for project A should come before all steps for project B
        int lastA = -1, firstB = sorted.size();
        for (int i = 0; i < sorted.size(); i++) {
            if (sorted.get(i).project == projectA) {
                lastA = i;
            }
            if (sorted.get(i).project == projectB && i < firstB) {
                firstB = i;
            }
        }
        assertTrue(lastA < firstB, "All steps for project A should precede all steps for project B");
    }

    @Test
    void parallelModeWithEqualWeightsStillGroupsByProject() {
        // Same setup, but parallel mode — equal weights should still group by project
        MavenProject projectA = project("com.example", "a2");
        MavenProject projectB = project("com.example", "b2");
        BuildStep a1 = new BuildStep("compile", projectA, null);
        BuildStep a2 = new BuildStep("test", projectA, null);
        BuildStep b1 = new BuildStep("compile", projectB, null);
        BuildStep b2 = new BuildStep("test", projectB, null);
        link(a1, a2);
        link(b1, b2);
        BuildPlan plan = planOfMulti(
                Map.entry(projectA, java.util.List.of(a1, a2)), Map.entry(projectB, java.util.List.of(b1, b2)));

        plan.computeWeights(true, Map.of());

        // a1 and b1 both have weight 2, a2 and b2 both have weight 1
        // With the project-order tiebreaker, same-weight steps from A come before B
        java.util.List<BuildStep> sorted = plan.sortedNodes();
        int a1Pos = sorted.indexOf(a1);
        int b1Pos = sorted.indexOf(b1);
        assertTrue(a1Pos < b1Pos, "Equal-weight steps from project A should come before project B");
    }

    @Test
    void singleThreadWithCrossProjectDependenciesRespectsTopology() {
        // Project A and B in reactor order [A, B], where B's compile depends on A's test
        // Topology: a1 → a2 → b1 → b2
        MavenProject projectA = project("com.example", "a3");
        MavenProject projectB = project("com.example", "b3");
        BuildStep a1 = new BuildStep("compile", projectA, null);
        BuildStep a2 = new BuildStep("test", projectA, null);
        BuildStep b1 = new BuildStep("compile", projectB, null);
        BuildStep b2 = new BuildStep("test", projectB, null);
        link(a1, a2);
        link(a2, b1); // Cross-project dependency: B's compile depends on A's test
        link(b1, b2);
        BuildPlan plan = planOfMulti(
                Map.entry(projectA, java.util.List.of(a1, a2)), Map.entry(projectB, java.util.List.of(b1, b2)));

        plan.computeWeights(false, Map.of());

        // Verify that topological order is maintained despite grouping by project
        java.util.List<BuildStep> sorted = plan.sortedNodes();
        int a1Pos = sorted.indexOf(a1);
        int a2Pos = sorted.indexOf(a2);
        int b1Pos = sorted.indexOf(b1);
        int b2Pos = sorted.indexOf(b2);
        assertTrue(a1Pos < a2Pos, "a1 must precede a2 (intra-project dependency)");
        assertTrue(a2Pos < b1Pos, "a2 must precede b1 (cross-project dependency)");
        assertTrue(b1Pos < b2Pos, "b1 must precede b2 (intra-project dependency)");
        // All A steps should come before all B steps due to the cross-project dependency
        assertTrue(a2Pos < b1Pos && a1Pos < b1Pos, "All A steps must precede B steps");
    }

    // -------------------------------------------------------------------------
    // stepId() does not include version
    // -------------------------------------------------------------------------

    @Test
    void stepIdExcludesVersion() {
        MavenProject project = new MavenProject();
        project.setGroupId("com.example");
        project.setArtifactId("my-module");
        project.setVersion("2.3.4-SNAPSHOT");
        BuildStep step = new BuildStep("compile", project, null);

        String id = step.stepId();

        assertEquals("com.example:my-module/compile", id);
        assertTrue(!id.contains("2.3.4"), "stepId must not contain the version");
    }

    // -------------------------------------------------------------------------
    // Helpers
    // -------------------------------------------------------------------------

    private static MavenProject project(String groupId, String artifactId) {
        MavenProject p = new MavenProject();
        p.setGroupId(groupId);
        p.setArtifactId(artifactId);
        p.setVersion("1.0-SNAPSHOT");
        return p;
    }

    private static int stepCounter = 0;

    private static BuildStep step(String phaseName) {
        // Each call gets a unique artifactId so that distinct steps get distinct MavenProject keys.
        return step("com.example", "module-" + (stepCounter++), phaseName);
    }

    private static BuildStep step(String groupId, String artifactId, String phaseName) {
        return new BuildStep(phaseName, project(groupId, artifactId), null);
    }

    /** Makes {@code predecessor} a predecessor of {@code successor}. */
    private static void link(BuildStep predecessor, BuildStep successor) {
        predecessor.successors.add(successor);
        successor.predecessors.add(predecessor);
    }

    /**
     * Creates a minimal BuildPlan containing the given steps, all associated with
     * independent MavenProject instances.
     */
    private static BuildPlan planOf(BuildStep... steps) {
        BuildPlan plan = new BuildPlan();
        for (BuildStep step : steps) {
            Map<String, BuildStep> stepMap = new LinkedHashMap<>();
            stepMap.put(step.name, step);
            plan.addProject(step.project, stepMap);
        }
        return plan;
    }

    @SafeVarargs
    private static BuildPlan planOfMulti(Map.Entry<MavenProject, java.util.List<BuildStep>>... entries) {
        BuildPlan plan = new BuildPlan();
        for (Map.Entry<MavenProject, java.util.List<BuildStep>> entry : entries) {
            Map<String, BuildStep> stepMap = new LinkedHashMap<>();
            for (BuildStep step : entry.getValue()) {
                stepMap.put(step.name, step);
            }
            plan.addProject(entry.getKey(), stepMap);
        }
        return plan;
    }
}
