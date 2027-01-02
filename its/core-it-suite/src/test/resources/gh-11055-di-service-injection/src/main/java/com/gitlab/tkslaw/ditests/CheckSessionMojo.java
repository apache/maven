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
package com.gitlab.tkslaw.ditests;

import java.nio.file.Path;
import java.util.Optional;

import org.apache.maven.api.ProducedArtifact;
import org.apache.maven.api.di.Inject;
import org.apache.maven.api.plugin.annotations.Mojo;
import org.apache.maven.api.services.ArtifactManager;
import org.apache.maven.api.services.ProjectManager;

@Mojo(name = "check-session")
public class CheckSessionMojo extends DITestsMojoBase {
    @Inject
    ArtifactManager artifactManager;

    @Override
    public void execute() {
        ProducedArtifact artifact = session.createProducedArtifact("g", "a", "1", "txt");
        Path path = Path.of("x.txt");
        artifactManager.setPath(artifact, path);
        ArtifactManager service = session.getService(ArtifactManager.class);
        if (!service.getPath(artifact).equals(Optional.of(path))
                || !session.getArtifactPath(artifact).equals(Optional.of(path))) {
            throw new IllegalStateException("Session cannot see the path set by the injected ArtifactManager");
        }
        if (artifactManager != service) {
            throw new IllegalStateException("ArtifactManager instances differ within the session");
        }

        Path updated = Path.of("y.txt");
        session.setArtifactPath(artifact, updated);
        if (!artifactManager.getPath(artifact).equals(Optional.of(updated))) {
            throw new IllegalStateException("Injected ArtifactManager cannot see the path set by the session");
        }

        ProducedArtifact attachment = session.createProducedArtifact(
                project.getGroupId(), project.getArtifactId(), project.getVersion(), "txt");
        session.getService(ProjectManager.class).attachArtifact(project, attachment, path);
        if (!artifactManager.getPath(attachment).equals(Optional.of(path))) {
            throw new IllegalStateException("Injected ArtifactManager cannot see the attached artifact path");
        }
    }
}
