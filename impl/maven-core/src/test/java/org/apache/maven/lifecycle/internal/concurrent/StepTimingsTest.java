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

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;

import org.apache.maven.project.MavenProject;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class StepTimingsTest {

    @TempDir
    Path tempDir;

    // -------------------------------------------------------------------------
    // StepTimings.read()
    // -------------------------------------------------------------------------

    @Test
    void readReturnsEmptyMapWhenFileAbsent() {
        Map<String, Long> timings = StepTimings.read(tempDir);
        assertTrue(timings.isEmpty());
    }

    @Test
    void readParsesWellFormedFile() throws IOException {
        Path file = tempDir.resolve(StepTimings.TIMINGS_FILE);
        Files.createDirectories(file.getParent());
        Files.writeString(
                file,
                "# comment\n" + "com.example:a/compile\t120\n" + "com.example:b/test\t500\n",
                StandardCharsets.UTF_8);

        Map<String, Long> timings = StepTimings.read(tempDir);

        assertEquals(2, timings.size());
        assertEquals(120L, timings.get("com.example:a/compile"));
        assertEquals(500L, timings.get("com.example:b/test"));
    }

    @Test
    void readSkipsMalformedLines() throws IOException {
        Path file = tempDir.resolve(StepTimings.TIMINGS_FILE);
        Files.createDirectories(file.getParent());
        Files.writeString(
                file,
                "com.example:a/compile\t120\n"
                        + "this-line-has-no-tab\n"
                        + "com.example:b/test\tnot-a-number\n"
                        + "com.example:c/package\t300\n",
                StandardCharsets.UTF_8);

        Map<String, Long> timings = StepTimings.read(tempDir);

        assertEquals(2, timings.size());
        assertEquals(120L, timings.get("com.example:a/compile"));
        assertEquals(300L, timings.get("com.example:c/package"));
    }

    @Test
    void readSkipsBlankAndCommentLines() throws IOException {
        Path file = tempDir.resolve(StepTimings.TIMINGS_FILE);
        Files.createDirectories(file.getParent());
        Files.writeString(file, "\n# header\n\ncom.example:a/compile\t42\n", StandardCharsets.UTF_8);

        Map<String, Long> timings = StepTimings.read(tempDir);

        assertEquals(1, timings.size());
        assertEquals(42L, timings.get("com.example:a/compile"));
    }

    // -------------------------------------------------------------------------
    // StepTimings.write()
    // -------------------------------------------------------------------------

    @Test
    void writeRoundTrip() throws IOException {
        BuildPlan plan = singleStepPlan("com.example", "a", "compile", 250L, BuildStep.EXECUTED);

        StepTimings.write(tempDir, plan);

        Map<String, Long> read = StepTimings.read(tempDir);
        assertEquals(1, read.size());
        assertEquals(250L, read.get("com.example:a/compile"));
    }

    @Test
    void writeExcludesFailedSteps() throws IOException {
        // A FAILED step has both startTime and endTime set, but must not appear in the file.
        BuildPlan plan = singleStepPlan("com.example", "a", "compile", 100L, BuildStep.FAILED);

        StepTimings.write(tempDir, plan);

        Map<String, Long> read = StepTimings.read(tempDir);
        assertTrue(read.isEmpty(), "Failed steps must not be written to timings file");
    }

    @Test
    void writeExcludesStepsWithMissingTimes() throws IOException {
        // A step whose execution was never started has null startTime/endTime.
        BuildPlan plan = new BuildPlan();
        MavenProject project = project("com.example", "a");
        BuildStep step = new BuildStep("compile", project, null);
        // startTime and endTime remain null
        step.status.set(BuildStep.EXECUTED);
        Map<String, BuildStep> steps = new LinkedHashMap<>();
        steps.put("compile", step);
        plan.addProject(project, steps);

        StepTimings.write(tempDir, plan);

        assertTrue(StepTimings.read(tempDir).isEmpty());
    }

    @Test
    void writeDoesNothingWhenRootDirectoryIsNull() {
        // Must not throw; file should not be created.
        BuildPlan plan = singleStepPlan("com.example", "a", "compile", 100L, BuildStep.EXECUTED);
        StepTimings.write(null, plan); // no exception
        // Cannot assert file absence without root dir, but absence of exception is the contract.
    }

    @Test
    void writeIsIdempotentAcrossMultipleInvocations() throws IOException {
        BuildPlan plan = singleStepPlan("com.example", "a", "compile", 300L, BuildStep.EXECUTED);

        StepTimings.write(tempDir, plan);
        StepTimings.write(tempDir, plan);

        Map<String, Long> read = StepTimings.read(tempDir);
        assertEquals(1, read.size());
        assertEquals(300L, read.get("com.example:a/compile"));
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

    /**
     * Creates a single-step BuildPlan where the step has the given duration and status.
     * Both startTime and endTime are set to simulate a completed execution.
     */
    private static BuildPlan singleStepPlan(
            String groupId, String artifactId, String phaseName, long durationMillis, int stepStatus) {
        BuildPlan plan = new BuildPlan();
        MavenProject project = project(groupId, artifactId);
        BuildStep step = new BuildStep(phaseName, project, null);
        step.startTime = Instant.EPOCH;
        step.endTime = Instant.EPOCH.plusMillis(durationMillis);
        step.status.set(stepStatus);
        Map<String, BuildStep> steps = new LinkedHashMap<>();
        steps.put(phaseName, step);
        plan.addProject(project, steps);
        return plan;
    }
}
