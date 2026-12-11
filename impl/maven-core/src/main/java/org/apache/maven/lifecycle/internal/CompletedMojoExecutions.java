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
package org.apache.maven.lifecycle.internal;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.apache.maven.api.xml.XmlNode;
import org.apache.maven.execution.MavenSession;
import org.apache.maven.plugin.MojoExecution;
import org.apache.maven.project.MavenProject;

/** Successful executions for one project instance within a build session. */
final class CompletedMojoExecutions {
    private record ProjectKey(MavenProject project) {
        @Override
        public boolean equals(Object other) {
            return other instanceof ProjectKey key && project == key.project;
        }

        @Override
        public int hashCode() {
            return System.identityHashCode(project);
        }
    }

    private record ExecutionKey(String descriptorId, String executionId, String phase) {
        static ExecutionKey of(MojoExecution execution) {
            return new ExecutionKey(
                    execution.getMojoDescriptor().getId(), execution.getExecutionId(), execution.getLifecyclePhase());
        }
    }

    private record Completion(long order, XmlNode configuration) {}

    private final Map<ExecutionKey, Completion> completed = new HashMap<>();
    private long sequence;

    static CompletedMojoExecutions forProject(MavenSession session, MavenProject project) {
        return (CompletedMojoExecutions) session.getRepositorySession()
                .getData()
                .computeIfAbsent(new ProjectKey(project), CompletedMojoExecutions::new);
    }

    static void discard(MavenSession session, MavenProject project) {
        session.getRepositorySession().getData().set(new ProjectKey(project), null);
    }

    synchronized void started(MojoExecution execution) {
        if (isClean(execution)) {
            completed.clear();
        } else {
            completed.remove(ExecutionKey.of(execution));
        }
    }

    synchronized void record(MojoExecution execution) {
        if (!isClean(execution) && !execution.getMojoDescriptor().isForking() && execution.getConfiguration() != null) {
            completed.put(
                    ExecutionKey.of(execution),
                    new Completion(++sequence, execution.getConfiguration().getDom()));
        }
    }

    private static boolean isClean(MojoExecution execution) {
        return "clean".equals(execution.getLifecyclePhase())
                || ("org.apache.maven.plugins".equals(execution.getGroupId())
                        && "maven-clean-plugin".equals(execution.getArtifactId())
                        && "clean".equals(execution.getGoal()));
    }

    synchronized List<MojoExecution> remaining(List<MojoExecution> executions) {
        int first = 0;
        long previous = 0;
        for (MojoExecution execution : executions) {
            Completion match = completed.get(ExecutionKey.of(execution));
            if (match == null
                    || match.order <= previous
                    || execution.getConfiguration() == null
                    || !match.configuration.equals(execution.getConfiguration().getDom())) {
                break;
            }
            previous = match.order;
            first++;
        }
        // An overlay can instrument classes before running an otherwise identical test goal.
        // Once a prerequisite differs, keep the entire remaining fork in order.
        return first == 0 ? executions : new ArrayList<>(executions.subList(first, executions.size()));
    }
}
