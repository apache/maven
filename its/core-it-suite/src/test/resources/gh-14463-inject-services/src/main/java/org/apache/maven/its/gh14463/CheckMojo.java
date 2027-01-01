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
package org.apache.maven.its.gh14463;

import java.nio.file.Path;

import org.apache.maven.api.ProducedArtifact;
import org.apache.maven.api.Project;
import org.apache.maven.api.Session;
import org.apache.maven.api.di.Inject;
import org.apache.maven.api.plugin.Log;
import org.apache.maven.api.plugin.MojoException;
import org.apache.maven.api.plugin.annotations.Mojo;
import org.apache.maven.api.services.ArtifactManager;
import org.apache.maven.api.services.LifecycleExecutor;
import org.apache.maven.api.services.ProjectManager;

@Mojo(name = "check")
public class CheckMojo implements org.apache.maven.api.plugin.Mojo {

    @Inject
    private Log log;

    @Inject
    private Session session;

    @Inject
    private Project project;

    @Inject
    private ArtifactManager artifactManager;

    @Inject
    private ProjectManager projectManager;

    @Inject
    private LifecycleExecutor lifecycleExecutor;

    @Override
    public void execute() {
        Path path = project.getPomPath();
        ProducedArtifact artifact = session.createProducedArtifact(
                project.getGroupId(), project.getArtifactId(), project.getVersion(), "test", "txt", null);
        projectManager.attachArtifact(project, artifact, path);

        if (!session.getService(ProjectManager.class).getAttachedArtifacts(project).contains(artifact)) {
            throw new MojoException("Artifact attached by the injected ProjectManager is unknown to the session");
        }
        if (artifactManager.getPath(project.getPomArtifact()).isEmpty()) {
            throw new MojoException("Path of the POM is unknown to the injected ArtifactManager");
        }
        if (lifecycleExecutor != session.getService(LifecycleExecutor.class)) {
            throw new MojoException("Injected LifecycleExecutor is not the one of the session");
        }
        log.info("gh-14463: all services injected");
    }
}
